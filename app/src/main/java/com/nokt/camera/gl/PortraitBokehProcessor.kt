package com.nokt.camera.gl

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES30
import android.opengl.GLUtils
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.coroutines.resume
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 100% Offline Optical Portrait Bokeh Engine:
 * 1. Runs bundled ML Kit Selfie Segmentation to extract a smooth foreground alpha matte.
 * 2. Falls back to a clean center-weighted radial optical depth matte if no person is in frame
 *    (so objects/flowers/food still receive natural optical shallow depth-of-field).
 * 3. Renders a 24-tap Golden-Angle Vogel Spiral optical disc bokeh blur with specular bokeh
 *    highlight blooming and strict foreground bleed rejection in OpenGL ES 3.0.
 */
class PortraitBokehProcessor {

    private val segmenter by lazy {
        val opts = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .enableRawSizeMask()
            .build()
        Segmentation.getClient(opts)
    }

    suspend fun applyOpticalBokeh(
        source: Bitmap,
        apertureF: Float = 2.0f
    ): Bitmap = withContext(Dispatchers.Default) {
        val maskBitmap = extractForegroundMask(source)
        try {
            // Map f/1.4 (strongest blur = 1.0) -> f/8.0 (subtle blur = 0.14)
            val blurStrength = ((8.5f - apertureF.coerceIn(1.4f, 8.0f)) / 7.1f).coerceIn(0.12f, 1.0f)
            renderBokehWithEgl(source, maskBitmap, blurStrength)
        } finally {
            if (!maskBitmap.isRecycled) maskBitmap.recycle()
        }
    }

    private suspend fun extractForegroundMask(source: Bitmap): Bitmap {
        // Downsample for ultra-fast ~40ms ML inference on any Android CPU/NPU
        val inferMax = 512
        val scale = inferMax.toFloat() / maxOf(source.width, source.height).coerceAtLeast(1)
        val inferBmp = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                source,
                (source.width * scale).roundToInt().coerceAtLeast(64),
                (source.height * scale).roundToInt().coerceAtLeast(64),
                true
            )
        } else source

        val mlMask = try {
            suspendCancellableCoroutine<Bitmap?> { cont ->
                val img = InputImage.fromBitmap(inferBmp, 0)
                segmenter.process(img)
                    .addOnSuccessListener { segMask ->
                        val mw = segMask.width
                        val mh = segMask.height
                        val buf = segMask.buffer
                        buf.rewind()
                        val pixels = IntArray(mw * mh)
                        var fgCount = 0
                        for (i in pixels.indices) {
                            val conf = buf.float.coerceIn(0f, 1f)
                            if (conf > 0.55f) fgCount++
                            val v = (conf * 255f).roundToInt().coerceIn(0, 255)
                            pixels[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                        }
                        val fgRatio = fgCount.toFloat() / pixels.size.coerceAtLeast(1)
                        // Require at least 4% and at most 92% foreground to trust person mask
                        val out = if (fgRatio in 0.04f..0.92f) {
                            Bitmap.createBitmap(pixels, mw, mh, Bitmap.Config.ARGB_8888)
                        } else null
                        if (cont.isActive) cont.resume(out)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(null)
                    }
            }
        } catch (_: Throwable) {
            null
        } finally {
            if (inferBmp !== source && !inferBmp.isRecycled) inferBmp.recycle()
        }

        return mlMask ?: createRadialSubjectFallbackMask(256, 256)
    }

    private fun createRadialSubjectFallbackMask(w: Int, h: Int): Bitmap {
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val ny = (y / h.toFloat() - 0.48f) * 2.1f
            for (x in 0 until w) {
                val nx = (x / w.toFloat() - 0.50f) * 2.2f
                val d = kotlin.math.sqrt(nx * nx + ny * ny)
                val fg = (1f - ((d - 0.38f) / 0.55f)).coerceIn(0f, 1f)
                val smooth = fg * fg * (3f - 2f * fg)
                val v = (smooth * 255f).roundToInt().coerceIn(0, 255)
                pixels[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun renderBokehWithEgl(source: Bitmap, mask: Bitmap, blurStrength: Float): Bitmap {
        var display = EGL14.EGL_NO_DISPLAY
        var context = EGL14.EGL_NO_CONTEXT
        var surface = EGL14.EGL_NO_SURFACE
        var program = 0
        val texIds = IntArray(2)

        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val ver = IntArray(2)
            EGL14.eglInitialize(display, ver, 0, ver, 1)

            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 0x0040,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val num = IntArray(1)
            EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, num, 0)
            val eglConfig = configs[0] ?: return source.copy(Bitmap.Config.ARGB_8888, false)

            context = EGL14.eglCreateContext(
                display, eglConfig, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0
            )
            surface = EGL14.eglCreatePbufferSurface(
                display, eglConfig,
                intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0
            )
            EGL14.eglMakeCurrent(display, surface, surface, context)

            val maxTexArr = IntArray(1)
            GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, maxTexArr, 0)
            val maxDim = min(maxTexArr[0].coerceAtLeast(2048), 2048)

            // Cap bokeh processing resolution cleanly if huge >16MP for fast sub-second portrait export
            val workSrc = if (source.width <= maxDim && source.height <= maxDim) {
                source
            } else {
                val ratio = maxDim.toFloat() / maxOf(source.width, source.height)
                Bitmap.createScaledBitmap(
                    source,
                    (source.width * ratio).roundToInt().coerceAtLeast(1),
                    (source.height * ratio).roundToInt().coerceAtLeast(1),
                    true
                )
            }
            val w = workSrc.width
            val h = workSrc.height

            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            surface = EGL14.eglCreatePbufferSurface(
                display, eglConfig,
                intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE), 0
            )
            EGL14.eglMakeCurrent(display, surface, surface, context)

            program = Shaders.compileProgram(Shaders.FUSION_VERTEX_SHADER, Shaders.BOKEH_FRAGMENT_SHADER)
            GLES30.glGenTextures(2, texIds, 0)
            for (id in texIds) {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            }

            GLES30.glViewport(0, 0, w, h)
            GLES30.glUseProgram(program)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texIds[0])
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, workSrc, 0)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uInputTex"), 0)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texIds[1])
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, mask, 0)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uMaskTex"), 1)

            GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uBlurStrength"), blurStrength)
            GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "uTexelStep"), 1f / w, 1f / h)

            val quadBuf: FloatBuffer = ByteBuffer.allocateDirect(16 * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                    put(floatArrayOf(-1f, -1f, 0f, 0f, 1f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, 1f, 1f, 1f, 1f))
                    position(0)
                }
            quadBuf.position(0)
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quadBuf)
            quadBuf.position(2)
            GLES30.glEnableVertexAttribArray(1)
            GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quadBuf)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            GLES30.glFinish()

            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            buf.position(0)
            GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
            buf.position(0)

            if (workSrc !== source && !workSrc.isRecycled) workSrc.recycle()
            return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(buf) }
        } finally {
            if (display != EGL14.EGL_NO_DISPLAY) {
                if (context != EGL14.EGL_NO_CONTEXT && surface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglMakeCurrent(display, surface, surface, context)
                    GLES30.glDeleteTextures(2, texIds, 0)
                    if (program != 0) GLES30.glDeleteProgram(program)
                }
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                // Never eglTerminate(EGL_DEFAULT_DISPLAY): it kills the process-wide display
                // shared with the viewfinder renderer and concurrent offscreen passes.
                EGL14.eglReleaseThread()
            }
        }
    }
}
