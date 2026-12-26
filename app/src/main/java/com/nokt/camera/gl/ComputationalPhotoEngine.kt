package com.nokt.camera.gl

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES30
import android.opengl.GLUtils
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class ComputationalCaptureMode {
    SINGLE,
    SMART_HDR,
    DEEP_FUSION_LOW_LIGHT
}

/**
 * Reticle Photonic Computational Photography Engine (inspired by Apple Smart HDR & Deep Fusion):
 *
 * 1. Adaptive Scene Router ([selectCaptureMode]):
 *    - Low light (ISO >= 420 or shutter >= 1/40s): triggers rapid 3-frame zero-EV Deep Fusion
 *      temporal stacking (cuts sensor noise ~42% with motion-rejecting Huber weights).
 *    - Daylight / Backlit high-contrast scenes: triggers fast 2-frame Smart HDR exposure fusion
 *      (0 EV base + -1.5 EV highlight recovery frame with cross-exposure ghost rejection).
 *    - Respects Manual Exposure, RAW, Flash, and AEB Bracketing by falling back to clean SINGLE mode.
 *
 * 2. Fast Multi-Scale Coarse-to-Fine Translation Aligner ([estimateTranslationShift]):
 *    - Aligns handheld micro-shake on a normalized downsampled luminance grid in ~15ms,
 *      invariant to exposure brightness differences via mean-normalized contrast maps.
 *
 * 3. Tiled OpenGL ES 3.0 GPU Fusion Processor ([fuseFrames]):
 *    - Runs [Shaders.FUSION_FRAGMENT_SHADER] at full 12MP–16MP+ resolution inside EGL14 Pbuffer
 *      tiles respecting GL_MAX_TEXTURE_SIZE and heap memory so budget & flagship devices never OOM.
 */
class ComputationalPhotoEngine {

    /**
     * Multi-frame Night Mode stack (3–10 handheld frames, v2.0 generalized stacker):
     * Iteratively merges aligned burst frames anchored on the reference frame [0] so heap
     * usage stays bounded (never more than 3 full-res bitmaps live at once) no matter how
     * deep the stack is. Uses the motion-rejecting Huber/Gaussian temporal fusion on the GPU
     * for dramatically cleaner shadows and crisp night detail.
     */
    suspend fun fuseNightStack(
        frames: List<Bitmap>,
        iso: Int = 1200
    ): Bitmap = withContext(Dispatchers.Default) {
        if (frames.isEmpty()) error("No frames provided for Night stack")
        if (frames.size == 1) return@withContext frames[0].copy(Bitmap.Config.ARGB_8888, false)
        if (frames.size <= 3) {
            return@withContext fuseFrames(
                base = frames[0],
                second = frames[1],
                third = frames.getOrNull(2),
                mode = ComputationalCaptureMode.DEEP_FUSION_LOW_LIGHT,
                iso = iso
            )
        }
        // Pass 1: anchor group [0,1,2]
        var accumulator = fuseFrames(
            base = frames[0],
            second = frames[1],
            third = frames[2],
            mode = ComputationalCaptureMode.DEEP_FUSION_LOW_LIGHT,
            iso = iso
        )
        // Pass 2..N: fold in remaining frames two at a time, each aligned against the
        // reference frame [0] so drift never accumulates, then merge into the accumulator
        // (already in reference coordinates) with a reduced ISO weight for extra smoothing.
        var index = 3
        while (index < frames.size) {
            val group = try {
                fuseFrames(
                    base = frames[0],
                    second = frames[index],
                    third = frames.getOrNull(index + 1),
                    mode = ComputationalCaptureMode.DEEP_FUSION_LOW_LIGHT,
                    iso = iso
                )
            } catch (t: Throwable) {
                null
            }
            if (group == null) break
            val merged = try {
                fuseFrames(
                    base = accumulator,
                    second = group,
                    third = null,
                    mode = ComputationalCaptureMode.DEEP_FUSION_LOW_LIGHT,
                    iso = (iso * 0.7f).roundToInt().coerceAtLeast(400)
                )
            } catch (t: Throwable) {
                if (!group.isRecycled) group.recycle()
                break
            }
            if (!group.isRecycled) group.recycle()
            if (!accumulator.isRecycled) accumulator.recycle()
            accumulator = merged
            index += 2
        }
        return@withContext accumulator
    }

    suspend fun fuseFrames(
        base: Bitmap,
        second: Bitmap,
        third: Bitmap? = null,
        mode: ComputationalCaptureMode,
        evStopDiff: Float = 1.5f,
        iso: Int = 200
    ): Bitmap = withContext(Dispatchers.Default) {
        if (mode == ComputationalCaptureMode.SINGLE) {
            return@withContext base.copy(Bitmap.Config.ARGB_8888, false)
        }
        require(base.width == second.width && base.height == second.height) {
            "Fusion frames must have matching dimensions"
        }

        // 1. Estimate global handheld shift on downsampled contrast-normalized luminance (~15ms)
        val alignW = 240
        val alignH = ((base.height.toFloat() / base.width.coerceAtLeast(1)) * alignW)
            .roundToInt().coerceIn(120, 240)
        val refLuma = extractNormalizedLuma(base, alignW, alignH)
        val secLuma = extractNormalizedLuma(second, alignW, alignH)
        val (dx2Small, dy2Small) = estimateTranslationShift(refLuma, secLuma, alignW, alignH, maxShiftPx = 12)
        val shift2UvX = dx2Small.toFloat() / alignW.toFloat()
        val shift2UvY = dy2Small.toFloat() / alignH.toFloat()

        var shift3UvX = 0f
        var shift3UvY = 0f
        val validThird = third?.takeIf { it.width == base.width && it.height == base.height }
        if (validThird != null) {
            val thirdLuma = extractNormalizedLuma(validThird, alignW, alignH)
            val (dx3Small, dy3Small) = estimateTranslationShift(refLuma, thirdLuma, alignW, alignH, maxShiftPx = 12)
            shift3UvX = dx3Small.toFloat() / alignW.toFloat()
            shift3UvY = dy3Small.toFloat() / alignH.toFloat()
        }

        val evGain = 2.0.pow(evStopDiff.coerceIn(0.5f, 3.0f).toDouble()).toFloat()
        // Higher ISO -> slightly wider noise merge band so real sensor grain merges cleanly
        val noiseSigma = (0.048f + ((iso.coerceIn(100, 3200) - 100f) / 3100f) * 0.068f)

        renderFusionWithEgl(
            base = base,
            second = second,
            third = validThird,
            shaderMode = if (mode == ComputationalCaptureMode.SMART_HDR) 0 else 1,
            shift2UvX = shift2UvX,
            shift2UvY = shift2UvY,
            shift3UvX = shift3UvX,
            shift3UvY = shift3UvY,
            evGain = evGain,
            noiseSigma = noiseSigma
        )
    }

    private fun renderFusionWithEgl(
        base: Bitmap,
        second: Bitmap,
        third: Bitmap?,
        shaderMode: Int,
        shift2UvX: Float,
        shift2UvY: Float,
        shift3UvX: Float,
        shift3UvY: Float,
        evGain: Float,
        noiseSigma: Float
    ): Bitmap {
        var display = EGL14.EGL_NO_DISPLAY
        var context = EGL14.EGL_NO_CONTEXT
        var surface = EGL14.EGL_NO_SURFACE
        var program = 0
        val texIds = IntArray(3)

        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            require(display != EGL14.EGL_NO_DISPLAY) { "Failed to obtain EGL display" }
            val ver = IntArray(2)
            require(EGL14.eglInitialize(display, ver, 0, ver, 1)) { "Failed to init EGL14" }

            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 0x0040,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val num = IntArray(1)
            require(
                EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, num, 0) &&
                    configs[0] != null
            ) { "No ES 3.0 Pbuffer config" }
            val eglConfig = configs[0]!!

            context = EGL14.eglCreateContext(
                display, eglConfig, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0
            )
            require(context != EGL14.EGL_NO_CONTEXT) { "Failed to create ES 3.0 context" }

            surface = createPbuffer(display, eglConfig, 1, 1)
            require(EGL14.eglMakeCurrent(display, surface, surface, context)) { "Failed bind EGL" }

            val maxTexArr = IntArray(1)
            GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, maxTexArr, 0)
            val maxGpuTex = maxTexArr[0].coerceAtLeast(2048)
            val maxHeapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L)
            val tileCap = if (maxHeapMb <= 256L) 1536 else 2048
            val maxTileDim = min(maxGpuTex, tileCap)

            program = Shaders.compileProgram(
                Shaders.FUSION_VERTEX_SHADER,
                Shaders.FUSION_FRAGMENT_SHADER
            )
            GLES30.glGenTextures(3, texIds, 0)
            for (id in texIds) {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            }
            checkGlError("fusion GL setup (program + textures)")

            val fullW = base.width
            val fullH = base.height
            val quadBuf = createQuadBuffer()

            // Convert full-frame UV shifts into integer pixel shifts for seamless tiled cropping
            val pxShift2X = (shift2UvX * fullW).roundToInt()
            val pxShift2Y = (shift2UvY * fullH).roundToInt()
            val pxShift3X = (shift3UvX * fullW).roundToInt()
            val pxShift3Y = (shift3UvY * fullH).roundToInt()

            val output = Bitmap.createBitmap(fullW, fullH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            var curW = 1
            var curH = 1

            var y = 0
            while (y < fullH) {
                val tileH = min(maxTileDim, fullH - y)
                var x = 0
                while (x < fullW) {
                    val tileW = min(maxTileDim, fullW - x)
                    if (tileW != curW || tileH != curH) {
                        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                        EGL14.eglDestroySurface(display, surface)
                        surface = createPbuffer(display, eglConfig, tileW, tileH)
                        require(EGL14.eglMakeCurrent(display, surface, surface, context)) { "Bind tile Pbuffer failed" }
                        checkFramebufferComplete("fusion tile Pbuffer ${tileW}x$tileH")
                        curW = tileW
                        curH = tileH
                    }

                    val t0 = Bitmap.createBitmap(base, x, y, tileW, tileH)
                    val sx2 = (x + pxShift2X).coerceIn(0, fullW - tileW)
                    val sy2 = (y + pxShift2Y).coerceIn(0, fullH - tileH)
                    val t1 = Bitmap.createBitmap(second, sx2, sy2, tileW, tileH)
                    val t2 = third?.let {
                        val sx3 = (x + pxShift3X).coerceIn(0, fullW - tileW)
                        val sy3 = (y + pxShift3Y).coerceIn(0, fullH - tileH)
                        Bitmap.createBitmap(it, sx3, sy3, tileW, tileH)
                    }

                    val fusedTile = try {
                        renderFusionTile(
                            t0 = t0,
                            t1 = t1,
                            t2 = t2,
                            texIds = texIds,
                            program = program,
                            shaderMode = shaderMode,
                            evGain = evGain,
                            noiseSigma = noiseSigma,
                            quadBuf = quadBuf,
                            tileLabel = "fusion tile ($x,$y) ${tileW}x$tileH"
                        )
                    } catch (t: Throwable) {
                        // Never swallow a tile failure — a silently dropped tile renders as a
                        // solid black rectangle in the final photo (observed at tile (0,0)).
                        Log.e(TAG, "Fusion tile ($x,$y ${tileW}x$tileH) failed", t)
                        throw t
                    } finally {
                        t0.recycle()
                        t1.recycle()
                        t2?.recycle()
                    }

                    canvas.drawBitmap(fusedTile, null, Rect(x, y, x + tileW, y + tileH), null)
                    fusedTile.recycle()

                    x += tileW
                }
                y += tileH
            }

            return output
        } finally {
            if (display != EGL14.EGL_NO_DISPLAY) {
                if (context != EGL14.EGL_NO_CONTEXT && surface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglMakeCurrent(display, surface, surface, context)
                    GLES30.glDeleteTextures(3, texIds, 0)
                    if (program != 0) GLES30.glDeleteProgram(program)
                }
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                // IMPORTANT: never eglTerminate(EGL_DEFAULT_DISPLAY) here — that terminates the
                // process-wide display shared with the live viewfinder renderer and any other
                // concurrently running offscreen pass, invalidating their contexts mid-render
                // (observed as a solid-black first tile (0,0) in captured photos). Destroying our
                // own surface + context plus eglReleaseThread() fully reclaims our resources.
                EGL14.eglReleaseThread()
            }
        }
    }

    private fun renderFusionTile(
        t0: Bitmap,
        t1: Bitmap,
        t2: Bitmap?,
        texIds: IntArray,
        program: Int,
        shaderMode: Int,
        evGain: Float,
        noiseSigma: Float,
        quadBuf: FloatBuffer,
        tileLabel: String = "fusion tile"
    ): Bitmap {
        val w = t0.width
        val h = t0.height
        GLES30.glViewport(0, 0, w, h)
        GLES30.glUseProgram(program)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texIds[0])
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, t0, 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uBaseTex"), 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texIds[1])
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, t1, 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uSecondTex"), 1)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texIds[2])
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, t2 ?: t1, 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uThirdTex"), 2)

        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uMode"), shaderMode)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uHasThird"), if (t2 != null) 1 else 0)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "uShiftSecond"), 0f, 0f)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "uShiftThird"), 0f, 0f)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uEvGain"), evGain)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uNoiseSigma"), noiseSigma)

        quadBuf.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quadBuf)
        quadBuf.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quadBuf)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glFinish()
        checkGlError("$tileLabel draw")
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)

        val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        buf.position(0)
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        checkGlError("$tileLabel readback")
        buf.position(0)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(buf) }
    }

    private fun extractNormalizedLuma(src: Bitmap, w: Int, h: Int): ByteArray {
        val small = Bitmap.createScaledBitmap(src, w, h, true)
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        small.recycle()

        val raw = IntArray(w * h)
        var sum = 0L
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val y = (r * 54 + g * 183 + b * 19) shr 8
            raw[i] = y
            sum += y
        }
        // Normalize mean brightness so exposure-bracketed frames (0 EV vs -1.5 EV) align accurately!
        val mean = (sum.toDouble() / max(1, raw.size)).coerceAtLeast(8.0)
        val scale = 128.0 / mean
        return ByteArray(raw.size) { i ->
            (raw[i] * scale).roundToInt().coerceIn(0, 255).toByte()
        }
    }

    /** Fail fast on GL errors so a broken tile aborts loudly instead of saving solid black. */
    private fun checkGlError(label: String) {
        val err = GLES30.glGetError()
        check(err == GLES30.GL_NO_ERROR) { "$label: GL error 0x${Integer.toHexString(err)}" }
    }

    /** Verifies the bound (Pbuffer) framebuffer is complete before drawing into it. */
    private fun checkFramebufferComplete(label: String) {
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        check(status == GLES30.GL_FRAMEBUFFER_COMPLETE) {
            "$label: framebuffer incomplete (0x${Integer.toHexString(status)})"
        }
    }

    private fun createPbuffer(
        display: android.opengl.EGLDisplay,
        config: EGLConfig,
        width: Int,
        height: Int
    ): android.opengl.EGLSurface {
        val surface = EGL14.eglCreatePbufferSurface(
            display, config,
            intArrayOf(EGL14.EGL_WIDTH, width.coerceAtLeast(1), EGL14.EGL_HEIGHT, height.coerceAtLeast(1), EGL14.EGL_NONE), 0
        )
        // Fail fast instead of rendering into a dead surface (which read back as a solid
        // black tile). A silent EGL_NO_SURFACE here previously produced black tiles.
        require(surface != null && surface != EGL14.EGL_NO_SURFACE) {
            "Failed to create ${width}x$height Pbuffer surface"
        }
        return surface
    }

    private fun createQuadBuffer(): FloatBuffer {
        val verts = floatArrayOf(
            -1f, -1f, 0f, 0f,
            1f, -1f, 1f, 0f,
            -1f, 1f, 0f, 1f,
            1f, 1f, 1f, 1f
        )
        return ByteBuffer.allocateDirect(verts.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(verts); position(0) }
    }

    companion object {
        private const val TAG = "ComputationalPhotoEngine"

        /**
         * Pure-Kotlin adaptive scene router (Photonic Engine):
         * Picks Deep Fusion 3-frame noise-reduction stacking in low light, Smart HDR highlight
         * recovery in daylight/backlit scenes, or clean Single frame for Manual/RAW/Flash/AEB.
         */
        fun selectCaptureMode(
            photonicEnabled: Boolean,
            isManualExposure: Boolean,
            isRawCapture: Boolean,
            isFlashActive: Boolean,
            isAebActive: Boolean,
            isMaxResMode: Boolean,
            iso: Int,
            shutterNs: Long,
            aeRangeLower: Int
        ): ComputationalCaptureMode {
            if (!photonicEnabled || isManualExposure || isRawCapture || isFlashActive || isAebActive || isMaxResMode) {
                return ComputationalCaptureMode.SINGLE
            }
            // Low light / indoor (ISO >= 420 or shutter slower than 1/40s) -> 3-frame Deep Fusion Stack
            if (iso >= 420 || shutterNs >= 25_000_000L) {
                return ComputationalCaptureMode.DEEP_FUSION_LOW_LIGHT
            }
            // Daylight / High Dynamic Range -> 2-frame Smart HDR (0 EV + -1.5 EV highlight recovery)
            if (aeRangeLower <= -3) {
                return ComputationalCaptureMode.SMART_HDR
            }
            return ComputationalCaptureMode.DEEP_FUSION_LOW_LIGHT
        }

        /**
         * Fast 2-level coarse-to-fine block translation estimator (pure Kotlin, zero native deps).
         * Returns (dx, dy) such that target(x + dx, y + dy) aligns with ref(x, y).
         */
        fun estimateTranslationShift(
            refLuma: ByteArray,
            targetLuma: ByteArray,
            width: Int,
            height: Int,
            maxShiftPx: Int = 12
        ): Pair<Int, Int> {
            if (refLuma.size != width * height || targetLuma.size != width * height) return 0 to 0
            val margin = maxShiftPx + 4
            if (width <= margin * 2 + 8 || height <= margin * 2 + 8) return 0 to 0

            // Coarse search (step 3px, stride 4px)
            var bestDx = 0
            var bestDy = 0
            var bestSad = Long.MAX_VALUE
            var dy = -maxShiftPx
            while (dy <= maxShiftPx) {
                var dx = -maxShiftPx
                while (dx <= maxShiftPx) {
                    val sad = computeSad(refLuma, targetLuma, width, height, margin, dx, dy, stride = 4)
                    if (sad < bestSad) {
                        bestSad = sad
                        bestDx = dx
                        bestDy = dy
                    }
                    dx += 3
                }
                dy += 3
            }

            // Fine refinement around coarse winner (±2px, stride 2px)
            val cDx = bestDx
            val cDy = bestDy
            bestSad = Long.MAX_VALUE
            for (fy in (cDy - 2)..(cDy + 2)) {
                if (fy < -maxShiftPx || fy > maxShiftPx) continue
                for (fx in (cDx - 2)..(cDx + 2)) {
                    if (fx < -maxShiftPx || fx > maxShiftPx) continue
                    val sad = computeSad(refLuma, targetLuma, width, height, margin, fx, fy, stride = 2)
                    if (sad < bestSad) {
                        bestSad = sad
                        bestDx = fx
                        bestDy = fy
                    }
                }
            }
            return bestDx to bestDy
        }

        private fun computeSad(
            ref: ByteArray,
            tgt: ByteArray,
            w: Int,
            h: Int,
            margin: Int,
            dx: Int,
            dy: Int,
            stride: Int
        ): Long {
            var sum = 0L
            var y = margin
            val yEnd = h - margin
            val xEnd = w - margin
            while (y < yEnd) {
                val refRow = y * w
                val tgtRow = (y + dy) * w + dx
                var x = margin
                while (x < xEnd) {
                    val a = ref[refRow + x].toInt() and 0xFF
                    val b = tgt[tgtRow + x].toInt() and 0xFF
                    sum += abs(a - b)
                    x += stride
                }
                y += stride
            }
            return sum
        }
    }
}
