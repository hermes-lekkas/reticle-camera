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
import kotlin.math.min

/**
 * Full-resolution offscreen OpenGL ES 3.0 3D LUT & color-grade processor using EGL14 Pbuffers.
 * Uses the exact same GLSL fragment math as [ViewfinderRenderer] so live preview and exported
 * images match 1:1. Queries GL_MAX_TEXTURE_SIZE at runtime and automatically processes large
 * images in seamless GPU tiles so budget/mid-range GPUs never hit GL_OUT_OF_MEMORY.
 */
class OffscreenLutProcessor {

    suspend fun processBitmap(
        source: Bitmap,
        lut: CubeLut,
        params: LookParameters,
        timeSeed: Float = 1.0f
    ): Bitmap = withContext(Dispatchers.Default) {
        val srcRgba = if (source.config == Bitmap.Config.ARGB_8888 && !source.isMutable) {
            source
        } else if (source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            source.copy(Bitmap.Config.ARGB_8888, false)
        }

        val ownsConvertedCopy = srcRgba !== source
        try {
            renderWithEgl(srcRgba, lut, params, timeSeed)
        } finally {
            if (ownsConvertedCopy && !srcRgba.isRecycled) {
                srcRgba.recycle()
            }
        }
    }

    private fun renderWithEgl(
        source: Bitmap,
        lut: CubeLut,
        params: LookParameters,
        timeSeed: Float
    ): Bitmap {
        var display = EGL14.EGL_NO_DISPLAY
        var context = EGL14.EGL_NO_CONTEXT
        var surface = EGL14.EGL_NO_SURFACE
        var program = 0
        var inputTex = 0
        val lutManager = LutTextureManager()

        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            require(display != EGL14.EGL_NO_DISPLAY) { "Failed to obtain EGL display" }

            val version = IntArray(2)
            require(EGL14.eglInitialize(display, version, 0, version, 1)) {
                "Failed to initialize EGL14"
            }

            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 0x0040, // EGL_OPENGL_ES3_BIT_KHR
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            require(
                EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) &&
                    configs[0] != null
            ) { "No OpenGL ES 3.0 Pbuffer EGLConfig available" }

            val eglConfig = configs[0]!!
            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            require(context != EGL14.EGL_NO_CONTEXT) { "Failed to create EGL ES 3.0 context" }

            // Start with 1x1 Pbuffer to query GL_MAX_TEXTURE_SIZE safely
            surface = createPbuffer(display, eglConfig, 1, 1)
            require(EGL14.eglMakeCurrent(display, surface, surface, context)) {
                "Failed to bind initial EGL context"
            }

            val maxTexArr = IntArray(1)
            GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, maxTexArr, 0)
            val maxGpuTex = maxTexArr[0].coerceAtLeast(2048)
            // Adapt Pbuffer tile budget to available JVM heap so budget 4GB Android phones never OOM
            val maxHeapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L)
            val heapTileCap = if (maxHeapMb <= 256L) 1536 else 2048
            val maxTileDim = min(maxGpuTex, heapTileCap)

            program = Shaders.compileProgram(
                Shaders.OFFSCREEN_VERTEX_SHADER,
                Shaders.OFFSCREEN_FRAGMENT_SHADER
            )
            lutManager.upload(lut)
            checkGlError("initial offscreen GL setup (program + 3D LUT upload)")

            val texIds = IntArray(1)
            GLES30.glGenTextures(1, texIds, 0)
            inputTex = texIds[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, inputTex)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

            val fullWidth = source.width
            val fullHeight = source.height
            val vertexBuffer = createQuadBuffer()

            // Fast single-pass path when image fits inside maxTileDim
            if (fullWidth <= maxTileDim && fullHeight <= maxTileDim) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, surface)
                surface = createPbuffer(display, eglConfig, fullWidth, fullHeight)
                require(EGL14.eglMakeCurrent(display, surface, surface, context)) {
                    "Failed to bind full-frame Pbuffer"
                }
                checkFramebufferComplete("full-frame Pbuffer ${fullWidth}x$fullHeight")

                return renderTile(
                    tileBitmap = source,
                    inputTex = inputTex,
                    program = program,
                    lutManager = lutManager,
                    params = params,
                    uvOffsetX = 0f,
                    uvOffsetY = 0f,
                    uvScaleX = 1f,
                    uvScaleY = 1f,
                    timeSeed = timeSeed,
                    vertexBuffer = vertexBuffer
                )
            }

            // Seamless tiled GPU path for high-res images exceeding maxTileDim or GL_MAX_TEXTURE_SIZE
            val output = Bitmap.createBitmap(fullWidth, fullHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            var currentSurfaceW = 1
            var currentSurfaceH = 1

            var y = 0
            while (y < fullHeight) {
                val tileH = min(maxTileDim, fullHeight - y)
                var x = 0
                while (x < fullWidth) {
                    val tileW = min(maxTileDim, fullWidth - x)

                    if (tileW != currentSurfaceW || tileH != currentSurfaceH) {
                        EGL14.eglMakeCurrent(
                            display,
                            EGL14.EGL_NO_SURFACE,
                            EGL14.EGL_NO_SURFACE,
                            EGL14.EGL_NO_CONTEXT
                        )
                        EGL14.eglDestroySurface(display, surface)
                        surface = createPbuffer(display, eglConfig, tileW, tileH)
                        require(EGL14.eglMakeCurrent(display, surface, surface, context)) {
                            "Failed to bind tiled Pbuffer ${tileW}x$tileH"
                        }
                        checkFramebufferComplete("tile Pbuffer ${tileW}x$tileH")
                        currentSurfaceW = tileW
                        currentSurfaceH = tileH
                    }

                    val tileSrc = Bitmap.createBitmap(source, x, y, tileW, tileH)
                    val tileOut = try {
                        renderTile(
                            tileBitmap = tileSrc,
                            inputTex = inputTex,
                            program = program,
                            lutManager = lutManager,
                            params = params,
                            uvOffsetX = x.toFloat() / fullWidth.toFloat(),
                            uvOffsetY = y.toFloat() / fullHeight.toFloat(),
                            uvScaleX = tileW.toFloat() / fullWidth.toFloat(),
                            uvScaleY = tileH.toFloat() / fullHeight.toFloat(),
                            timeSeed = timeSeed,
                            vertexBuffer = vertexBuffer,
                            tileLabel = "tile ($x,$y) ${tileW}x$tileH"
                        )
                    } catch (t: Throwable) {
                        // Never swallow a tile failure — a silently dropped tile renders as a
                        // solid black rectangle in the final photo (observed at tile (0,0)).
                        Log.e(TAG, "Offscreen LUT tile ($x,$y ${tileW}x$tileH) failed", t)
                        throw t
                    } finally {
                        tileSrc.recycle()
                    }

                    canvas.drawBitmap(tileOut, null, Rect(x, y, x + tileW, y + tileH), null)
                    tileOut.recycle()

                    x += tileW
                }
                y += tileH
            }

            return output
        } finally {
            if (display != EGL14.EGL_NO_DISPLAY) {
                if (context != EGL14.EGL_NO_CONTEXT && surface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglMakeCurrent(display, surface, surface, context)
                    lutManager.release()
                    if (inputTex != 0) GLES30.glDeleteTextures(1, intArrayOf(inputTex), 0)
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

    private fun renderTile(
        tileBitmap: Bitmap,
        inputTex: Int,
        program: Int,
        lutManager: LutTextureManager,
        params: LookParameters,
        uvOffsetX: Float,
        uvOffsetY: Float,
        uvScaleX: Float,
        uvScaleY: Float,
        timeSeed: Float,
        vertexBuffer: FloatBuffer,
        tileLabel: String = "tile"
    ): Bitmap {
        val w = tileBitmap.width
        val h = tileBitmap.height

        GLES30.glViewport(0, 0, w, h)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        GLES30.glUseProgram(program)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, inputTex)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, tileBitmap, 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uInputTex"), 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutManager.textureId)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uLutTex"), 1)

        GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "uUvOffset"), uvOffsetX, uvOffsetY)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "uUvScale"), uvScaleX, uvScaleY)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uLutSize"), lutManager.lutSize.toFloat())
        GLES30.glUniform3fv(GLES30.glGetUniformLocation(program, "uDomainMin"), 1, lutManager.domainMin, 0)
        GLES30.glUniform3fv(GLES30.glGetUniformLocation(program, "uDomainMax"), 1, lutManager.domainMax, 0)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uLutIntensity"), params.lutIntensity)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uExposure"), params.exposureEv)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uContrast"), params.contrast)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uHighlights"), params.highlights)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uShadows"), params.shadows)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uWhites"), params.whites)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uBlacks"), params.blacks)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uTemperature"), params.temperature)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uTint"), params.tint)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uSaturation"), params.saturation)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uVibrance"), params.vibrance)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uSharpening"), params.sharpening)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uPhotonicStrength"), params.photonicStrength)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uClarity"), params.clarity)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uHalation"), params.halationAmount)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uGrainAmount"), params.grainAmount)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uVignetteAmount"), params.vignetteAmount)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uTime"), timeSeed)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uLogProfile"), if (params.logProfileEnabled) 1f else 0f)
        GLES30.glUniform2f(
            GLES30.glGetUniformLocation(program, "uTexelStep"),
            1f / w.coerceAtLeast(1).toFloat(),
            1f / h.coerceAtLeast(1).toFloat()
        )

        vertexBuffer.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 4 * 4, vertexBuffer)

        vertexBuffer.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 4 * 4, vertexBuffer)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glFinish()
        checkGlError("$tileLabel draw")

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)

        val pixelBuffer = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        pixelBuffer.position(0)
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixelBuffer)
        checkGlError("$tileLabel readback")
        pixelBuffer.position(0)

        val outBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        outBitmap.copyPixelsFromBuffer(pixelBuffer)
        return outBitmap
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
        val attribs = intArrayOf(
            EGL14.EGL_WIDTH, width.coerceAtLeast(1),
            EGL14.EGL_HEIGHT, height.coerceAtLeast(1),
            EGL14.EGL_NONE
        )
        val surface = EGL14.eglCreatePbufferSurface(display, config, attribs, 0)
        require(surface != EGL14.EGL_NO_SURFACE) {
            "Failed to create ${width}x$height Pbuffer surface"
        }
        return surface
    }

    private fun createQuadBuffer(): FloatBuffer {
        // GLUtils.texImage2D loads Android Bitmap row 0 at v=0; reading back with glReadPixels
        // returns row 0 from y=-1, so mapping (-1,-1)->(0,0) and (1,1)->(1,1) keeps exact upright orientation.
        val verts = floatArrayOf(
            -1f, -1f, 0f, 0f,
            1f, -1f, 1f, 0f,
            -1f, 1f, 0f, 1f,
            1f, 1f, 1f, 1f
        )
        return ByteBuffer.allocateDirect(verts.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(verts)
                position(0)
            }
    }

    private companion object {
        private const val TAG = "OffscreenLutProcessor"
    }
}
