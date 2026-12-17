package com.nokt.camera.gl

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.SystemClock
import com.nokt.camera.camera.GpuDiagnosticsInfo
import com.nokt.camera.camera.LongExposureStyle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

data class HistogramData(
    val luma: FloatArray = FloatArray(64),
    val red: FloatArray = FloatArray(64),
    val green: FloatArray = FloatArray(64),
    val blue: FloatArray = FloatArray(64),
    // 32 horizontal columns x 16 vertical IRE rows (row 0 = black, row 15 = white)
    val waveform: FloatArray = FloatArray(32 * 16)
) {
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = luma.contentHashCode()
}

data class LookParameters(
    val lutIntensity: Float = 1.0f,
    val exposureEv: Float = 0.0f,
    val contrast: Float = 1.0f,
    val highlights: Float = 0.0f,
    val shadows: Float = 0.0f,
    val whites: Float = 0.0f,
    val blacks: Float = 0.0f,
    val temperature: Float = 0.0f,
    val tint: Float = 0.0f,
    val saturation: Float = 1.0f,
    val vibrance: Float = 0.0f,
    val sharpening: Float = 0.0f,
    val photonicStrength: Float = 0.0f,
    val clarity: Float = 0.0f,
    val halationAmount: Float = 0.0f,
    val grainAmount: Float = 0.0f,
    val vignetteAmount: Float = 0.0f,
    val focusPeakingEnabled: Boolean = false,
    val focusPeakingRgb: FloatArray = floatArrayOf(0.898f, 0.224f, 0.208f),
    val zebraEnabled: Boolean = false,
    val falseColorEnabled: Boolean = false,
    val logProfileEnabled: Boolean = false,
    val splitPosition: Float = 0.0f // 0 = off, 0.5 = half before/after split
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LookParameters) return false
        return lutIntensity == other.lutIntensity &&
            exposureEv == other.exposureEv &&
            contrast == other.contrast &&
            highlights == other.highlights &&
            shadows == other.shadows &&
            whites == other.whites &&
            blacks == other.blacks &&
            temperature == other.temperature &&
            tint == other.tint &&
            saturation == other.saturation &&
            vibrance == other.vibrance &&
            sharpening == other.sharpening &&
            photonicStrength == other.photonicStrength &&
            clarity == other.clarity &&
            halationAmount == other.halationAmount &&
            grainAmount == other.grainAmount &&
            vignetteAmount == other.vignetteAmount &&
            focusPeakingEnabled == other.focusPeakingEnabled &&
            focusPeakingRgb.contentEquals(other.focusPeakingRgb) &&
            zebraEnabled == other.zebraEnabled &&
            falseColorEnabled == other.falseColorEnabled &&
            logProfileEnabled == other.logProfileEnabled &&
            splitPosition == other.splitPosition
    }

    override fun hashCode(): Int {
        var result = lutIntensity.hashCode()
        result = 31 * result + exposureEv.hashCode()
        result = 31 * result + contrast.hashCode()
        result = 31 * result + halationAmount.hashCode()
        result = 31 * result + grainAmount.hashCode()
        result = 31 * result + vignetteAmount.hashCode()
        result = 31 * result + focusPeakingEnabled.hashCode()
        result = 31 * result + zebraEnabled.hashCode()
        result = 31 * result + falseColorEnabled.hashCode()
        result = 31 * result + splitPosition.hashCode()
        return result
    }
}

class ViewfinderRenderer(
    private val onSurfaceTextureReady: (SurfaceTexture) -> Unit,
    private val onHistogramUpdated: (HistogramData) -> Unit,
    private val onGpuInfoReady: (GpuDiagnosticsInfo) -> Unit,
    private val onQrFrameSampled: (Bitmap) -> Unit = {}
) : GLSurfaceView.Renderer {

    private var program = 0
    private var longExpProgram = 0
    private var blitProgram = 0
    private var oesTextureId = 0
    private var surfaceTexture: SurfaceTexture? = null
    private val lutManager = LutTextureManager()

    private var viewportWidth = 1
    private var viewportHeight = 1
    @Volatile
    private var streamWidth = 1440
    @Volatile
    private var streamHeight = 1080
    @Volatile
    private var isFrontCamera = false
    @Volatile
    private var mirrorFrontCamera = true
    @Volatile
    private var anamorphicFactor = 1.0f
    @Volatile
    private var viewportDirty = true
    @Volatile
    private var qrScanEnabled = false

    // Silky GPU optical zoom transition for discrete physical lens switches (0.6x <-> 1x <-> 2x)
    @Volatile
    private var opticalTransitionPhase = 0 // 0=idle, 1=departing old lens, 2=settling new lens
    @Volatile
    private var opticalTransitionZoomIn = true
    @Volatile
    private var opticalTransitionStartMs = 0L
    @Volatile
    private var opticalScale = 1.0f
    @Volatile
    private var awaitingNewLensFrame = false
    @Volatile
    private var onLensSwitchSettled: (() -> Unit)? = null
    private val displayViewportMatrix = FloatArray(16)

    // Real-time Virtual ND Long Exposure state
    @Volatile
    private var longExpActive = false
    @Volatile
    private var longExpStyle = LongExposureStyle.MOTION_BLUR
    @Volatile
    private var longExpNeedsReset = false
    private var longExpFrameCount = 0
    private val pendingLongExpReadback = AtomicReference<((Bitmap) -> Unit)?>(null)
    private var longExpFbos = IntArray(3) // 0=curr, 1=accumA, 2=accumB
    private var longExpTexs = IntArray(3)
    private var longExpPingPong = 0
    private var longExpWidth = 1080
    private var longExpHeight = 1440

    // Lightweight QR frame readback FBO (240x320)
    private var qrFbo = 0
    private var qrTex = 0
    private val qrWidth = 240
    private val qrHeight = 320
    private val qrPixelBuf: ByteBuffer = ByteBuffer.allocateDirect(qrWidth * qrHeight * 4)
        .order(ByteOrder.nativeOrder())

    private val frameAvailable = AtomicBoolean(false)
    private val pendingLut = AtomicReference<CubeLut?>(null)
    private val lookParams = AtomicReference(LookParameters())
    @Volatile
    private var histogramEnabled = false
    @Volatile
    private var requestRenderCallback: (() -> Unit)? = null

    private val texMatrix = FloatArray(16)
    private val viewportMatrix = FloatArray(16)
    private val videoViewportMatrix = FloatArray(16)
    private val startTimeMs = SystemClock.elapsedRealtime()
    private var frameCounter = 0

    val videoRecorder = GlVideoRecorder()

    // Cached uniform locations
    private var uViewportMatrixLoc = -1
    private var uTexMatrixLoc = -1
    private var uCameraTexLoc = -1
    private var uLutTexLoc = -1
    private var uLutSizeLoc = -1
    private var uDomainMinLoc = -1
    private var uDomainMaxLoc = -1
    private var uLutIntensityLoc = -1
    private var uExposureLoc = -1
    private var uContrastLoc = -1
    private var uHighlightsLoc = -1
    private var uShadowsLoc = -1
    private var uWhitesLoc = -1
    private var uBlacksLoc = -1
    private var uTemperatureLoc = -1
    private var uTintLoc = -1
    private var uSaturationLoc = -1
    private var uVibranceLoc = -1
    private var uSharpeningLoc = -1
    private var uPhotonicStrengthLoc = -1
    private var uClarityLoc = -1
    private var uHalationLoc = -1
    private var uGrainLoc = -1
    private var uVignetteLoc = -1
    private var uTimeLoc = -1
    private var uLogProfileLoc = -1
    private var uFocusPeakingEnabledLoc = -1
    private var uFocusPeakingColorLoc = -1
    private var uZebraEnabledLoc = -1
    private var uFalseColorEnabledLoc = -1
    private var uSplitPositionLoc = -1
    private var uTexelStepLoc = -1

    // Histogram downsampled FBO (32x24 -> 768 pixels readback every 6 frames)
    private var histFbo = 0
    private var histTex = 0
    private val histWidth = 32
    private val histHeight = 24
    private val histPixelBuf: ByteBuffer = ByteBuffer.allocateDirect(histWidth * histHeight * 4)
        .order(ByteOrder.nativeOrder())

    private val vertexBuffer: FloatBuffer = ByteBuffer.allocateDirect(QUAD_VERTICES.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_VERTICES)
            position(0)
        }

    fun bindRequestRender(callback: (() -> Unit)?) {
        requestRenderCallback = callback
    }

    fun setLookParameters(params: LookParameters) {
        lookParams.set(params)
        requestRenderCallback?.invoke()
    }

    fun setLut(lut: CubeLut) {
        pendingLut.set(lut)
        requestRenderCallback?.invoke()
    }

    fun setHistogramEnabled(enabled: Boolean) {
        histogramEnabled = enabled
    }

    fun setMirrorFrontCamera(mirror: Boolean) {
        if (mirrorFrontCamera != mirror) {
            mirrorFrontCamera = mirror
            viewportDirty = true
            requestRenderCallback?.invoke()
        }
    }

    fun setAnamorphicFactor(factor: Float) {
        val clamped = factor.coerceIn(1.0f, 2.5f)
        if (kotlin.math.abs(anamorphicFactor - clamped) > 0.01f) {
            anamorphicFactor = clamped
            viewportDirty = true
            requestRenderCallback?.invoke()
        }
    }

    fun setQrScanEnabled(enabled: Boolean) {
        qrScanEnabled = enabled
    }

    /**
     * Starts a continuous GPU optical zoom glide when switching discrete physical cameras
     * (e.g., main 1× ↔ ultrawide 0.6× or front/rear) so the viewfinder never hard-cuts or flashes black.
     */
    fun beginLensSwitchTransition(zoomingIn: Boolean, onFirstNewFrame: () -> Unit) {
        opticalTransitionZoomIn = zoomingIn
        opticalTransitionPhase = 1
        opticalTransitionStartMs = SystemClock.uptimeMillis()
        awaitingNewLensFrame = false
        onLensSwitchSettled = onFirstNewFrame
        requestRenderCallback?.invoke()
    }

    fun markAwaitingNewLensFrame() {
        awaitingNewLensFrame = true
    }

    fun startLongExposure(style: LongExposureStyle) {
        longExpStyle = style
        longExpNeedsReset = true
        longExpActive = true
        requestRenderCallback?.invoke()
    }

    fun finishLongExposure(onResult: (Bitmap) -> Unit) {
        if (!longExpActive) return
        pendingLongExpReadback.set(onResult)
        requestRenderCallback?.invoke()
    }

    fun cancelLongExposure() {
        longExpActive = false
        longExpNeedsReset = false
        longExpFrameCount = 0
        pendingLongExpReadback.set(null)
        requestRenderCallback?.invoke()
    }

    fun updateStreamGeometry(width: Int, height: Int, frontCamera: Boolean) {
        streamWidth = width.coerceAtLeast(1)
        streamHeight = height.coerceAtLeast(1)
        isFrontCamera = frontCamera
        viewportDirty = true
        requestRenderCallback?.invoke()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        program = Shaders.compileProgram(
            Shaders.VIEWFINDER_VERTEX_SHADER,
            Shaders.VIEWFINDER_FRAGMENT_SHADER
        )
        longExpProgram = Shaders.compileProgram(
            Shaders.FUSION_VERTEX_SHADER,
            Shaders.LONG_EXP_ACCUM_FRAGMENT_SHADER
        )
        blitProgram = Shaders.compileProgram(
            Shaders.FUSION_VERTEX_SHADER,
            Shaders.BLIT_FRAGMENT_SHADER
        )
        cacheUniformLocations()

        val texIds = IntArray(1)
        GLES30.glGenTextures(1, texIds, 0)
        oesTextureId = texIds[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

        lutManager.initializeWithIdentity()
        pendingLut.getAndSet(null)?.let { lutManager.upload(it) }

        setupHistogramFbo()
        setupQrFbo()
        setupLongExpFbos()
        reportGpuInfo()

        Matrix.setIdentityM(texMatrix, 0)
        Matrix.setIdentityM(viewportMatrix, 0)

        val st = SurfaceTexture(oesTextureId).apply {
            setOnFrameAvailableListener {
                frameAvailable.set(true)
                requestRenderCallback?.invoke()
            }
        }
        surfaceTexture = st
        onSurfaceTextureReady(st)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportWidth = width.coerceAtLeast(1)
        viewportHeight = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
        recomputeViewportMatrix()
    }

    override fun onDrawFrame(gl: GL10?) {
        val st = surfaceTexture ?: return
        val isNewCameraFrame = frameAvailable.compareAndSet(true, false)
        if (isNewCameraFrame) {
            runCatching {
                st.updateTexImage()
                st.getTransformMatrix(texMatrix)
            }
            if (awaitingNewLensFrame && opticalTransitionPhase == 1) {
                awaitingNewLensFrame = false
                opticalTransitionPhase = 2
                opticalTransitionStartMs = SystemClock.uptimeMillis()
                onLensSwitchSettled?.invoke()
                onLensSwitchSettled = null
            }
        }

        // Advance GPU optical lens-switch scale curve smoothly at full display refresh rate
        updateOpticalTransitionScale()

        pendingLut.getAndSet(null)?.let { lut ->
            lutManager.upload(lut)
        }

        if (viewportDirty) {
            viewportDirty = false
            recomputeViewportMatrix()
        }

        val params = lookParams.get()

        // Main viewfinder pass (or real-time developing Virtual ND Long Exposure!)
        if (longExpActive && longExpFbos[0] != 0) {
            if (isNewCameraFrame || longExpNeedsReset) {
                stepLongExposureOnGlThread(params)
            }
            // Blit live developing long exposure directly to viewfinder screen!
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
            val activeAccumTex = if (longExpPingPong == 0) longExpTexs[1] else longExpTexs[2]
            drawBlitTex(activeAccumTex)

            pendingLongExpReadback.getAndSet(null)?.let { cb ->
                val bmp = readBackFboBitmap(
                    if (longExpPingPong == 0) longExpFbos[1] else longExpFbos[2],
                    longExpWidth,
                    longExpHeight
                )
                longExpActive = false
                longExpFrameCount = 0
                cb(bmp)
            }
        } else {
            // In Flat Log Video mode, viewfinder displays active 3D LUT as a Monitoring LUT (logProfile=false)
            // while the video encoder pass records the clean Flat Log curve!
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
            drawQuad(params.copy(logProfileEnabled = false), forHistogram = false, customMatrix = null)
        }

        // Encode video ONLY on genuine new camera sensor frames, stamped with exact hardware timestamp
        // for zero duplicate frames and butter-smooth frame pacing on 90Hz/120Hz OLED displays!
        if (isNewCameraFrame) {
            val sensorPtsNs = st.timestamp.takeIf { it > 0L } ?: System.nanoTime()
            videoRecorder.onGlFrame(sensorPtsNs) { vidW, vidH ->
                computeVideoAspectMatrix(vidW, vidH)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                GLES30.glViewport(0, 0, vidW, vidH)
                GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
                val videoParams = if (params.logProfileEnabled) {
                    params.copy(
                        lutIntensity = 0f,
                        focusPeakingEnabled = false,
                        zebraEnabled = false,
                        falseColorEnabled = false,
                        splitPosition = 0f,
                        logProfileEnabled = true
                    )
                } else {
                    params.copy(
                        focusPeakingEnabled = false,
                        zebraEnabled = false,
                        falseColorEnabled = false,
                        splitPosition = 0f,
                        logProfileEnabled = false
                    )
                }
                drawQuad(
                    params = videoParams,
                    forHistogram = false,
                    customMatrix = videoViewportMatrix
                )
            }

            // Periodic low-cost RGB + Luma + Waveform pass (only when scope is actively visible)
            frameCounter++
            if (histogramEnabled && histFbo != 0 && frameCounter % 8 == 0) {
                sampleHistogram(params)
            }
            // Periodic ultra-lightweight 240x320 QR frame sample (~1Hz, zero Camera2 overhead)
            if (qrScanEnabled && !videoRecorder.isRecording && !longExpActive && qrFbo != 0 && frameCounter % 28 == 0) {
                sampleQrFrame()
            }
        }
    }

    private fun drawQuad(params: LookParameters, forHistogram: Boolean, customMatrix: FloatArray? = null) {
        GLES30.glUseProgram(program)

        if (forHistogram) {
            val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
            GLES30.glUniformMatrix4fv(uViewportMatrixLoc, 1, false, identity, 0)
        } else if (customMatrix != null) {
            GLES30.glUniformMatrix4fv(uViewportMatrixLoc, 1, false, customMatrix, 0)
        } else {
            val s = opticalScale
            if (kotlin.math.abs(s - 1.0f) > 0.0005f) {
                System.arraycopy(viewportMatrix, 0, displayViewportMatrix, 0, 16)
                Matrix.scaleM(displayViewportMatrix, 0, s, s, 1f)
                GLES30.glUniformMatrix4fv(uViewportMatrixLoc, 1, false, displayViewportMatrix, 0)
            } else {
                GLES30.glUniformMatrix4fv(uViewportMatrixLoc, 1, false, viewportMatrix, 0)
            }
        }
        GLES30.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES30.glUniform1i(uCameraTexLoc, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutManager.textureId)
        GLES30.glUniform1i(uLutTexLoc, 1)

        GLES30.glUniform1f(uLutSizeLoc, lutManager.lutSize.toFloat())
        GLES30.glUniform3fv(uDomainMinLoc, 1, lutManager.domainMin, 0)
        GLES30.glUniform3fv(uDomainMaxLoc, 1, lutManager.domainMax, 0)
        GLES30.glUniform1f(uLutIntensityLoc, params.lutIntensity)
        GLES30.glUniform1f(uExposureLoc, params.exposureEv)
        GLES30.glUniform1f(uContrastLoc, params.contrast)
        GLES30.glUniform1f(uHighlightsLoc, params.highlights)
        GLES30.glUniform1f(uShadowsLoc, params.shadows)
        GLES30.glUniform1f(uWhitesLoc, params.whites)
        GLES30.glUniform1f(uBlacksLoc, params.blacks)
        GLES30.glUniform1f(uTemperatureLoc, params.temperature)
        GLES30.glUniform1f(uTintLoc, params.tint)
        GLES30.glUniform1f(uSaturationLoc, params.saturation)
        GLES30.glUniform1f(uVibranceLoc, params.vibrance)
        GLES30.glUniform1f(uSharpeningLoc, if (forHistogram) 0f else params.sharpening)
        GLES30.glUniform1f(uPhotonicStrengthLoc, if (forHistogram) 0f else params.photonicStrength)
        GLES30.glUniform1f(uClarityLoc, if (forHistogram) 0f else params.clarity)
        GLES30.glUniform1f(uHalationLoc, if (forHistogram) 0f else params.halationAmount)
        GLES30.glUniform1f(uGrainLoc, if (forHistogram) 0f else params.grainAmount)
        GLES30.glUniform1f(uVignetteLoc, if (forHistogram) 0f else params.vignetteAmount)

        val elapsedSec = ((SystemClock.elapsedRealtime() - startTimeMs) % 60_000L) / 1000f
        GLES30.glUniform1f(uTimeLoc, elapsedSec)
        GLES30.glUniform1f(uLogProfileLoc, if (!forHistogram && params.logProfileEnabled) 1f else 0f)

        GLES30.glUniform1i(
            uFocusPeakingEnabledLoc,
            if (!forHistogram && params.focusPeakingEnabled) 1 else 0
        )
        GLES30.glUniform3fv(uFocusPeakingColorLoc, 1, params.focusPeakingRgb, 0)
        GLES30.glUniform1i(uZebraEnabledLoc, if (!forHistogram && params.zebraEnabled) 1 else 0)
        GLES30.glUniform1i(uFalseColorEnabledLoc, if (!forHistogram && params.falseColorEnabled) 1 else 0)
        GLES30.glUniform1f(uSplitPositionLoc, if (forHistogram) 0f else params.splitPosition)
        GLES30.glUniform2f(
            uTexelStepLoc,
            1f / viewportWidth.coerceAtLeast(1).toFloat(),
            1f / viewportHeight.coerceAtLeast(1).toFloat()
        )

        vertexBuffer.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 4 * 4, vertexBuffer)

        vertexBuffer.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 4 * 4, vertexBuffer)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }

    private fun sampleHistogram(params: LookParameters) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, histFbo)
        GLES30.glViewport(0, 0, histWidth, histHeight)
        drawQuad(params, forHistogram = true)

        histPixelBuf.position(0)
        GLES30.glReadPixels(
            0, 0, histWidth, histHeight,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, histPixelBuf
        )
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        val lumaBins = FloatArray(64)
        val rBins = FloatArray(64)
        val gBins = FloatArray(64)
        val bBins = FloatArray(64)
        val waveform = FloatArray(32 * 16)
        histPixelBuf.position(0)
        for (row in 0 until histHeight) {
            for (col in 0 until histWidth) {
                val r = histPixelBuf.get().toInt() and 0xFF
                val g = histPixelBuf.get().toInt() and 0xFF
                val b = histPixelBuf.get().toInt() and 0xFF
                histPixelBuf.get()
                val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b)
                lumaBins[((luma / 255f) * 63f).toInt().coerceIn(0, 63)] += 1f
                rBins[((r / 255f) * 63f).toInt().coerceIn(0, 63)] += 1f
                gBins[((g / 255f) * 63f).toInt().coerceIn(0, 63)] += 1f
                bBins[((b / 255f) * 63f).toInt().coerceIn(0, 63)] += 1f
                // Populate 32-column x 16-row Luma Waveform scope at zero extra GPU cost!
                val wfRow = ((luma / 255f) * 15f).toInt().coerceIn(0, 15)
                waveform[col * 16 + wfRow] += 1f
            }
        }
        normalizeBins(lumaBins)
        normalizeBins(rBins)
        normalizeBins(gBins)
        normalizeBins(bBins)
        for (c in 0 until 32) {
            var colMax = 1f
            for (r in 0 until 16) {
                val v = waveform[c * 16 + r]
                if (v > colMax) colMax = v
            }
            for (r in 0 until 16) {
                waveform[c * 16 + r] = (waveform[c * 16 + r] / colMax).coerceIn(0f, 1f)
            }
        }
        onHistogramUpdated(HistogramData(luma = lumaBins, red = rBins, green = gBins, blue = bBins, waveform = waveform))
    }

    private fun normalizeBins(bins: FloatArray) {
        var maxCount = 1f
        for (v in bins) if (v > maxCount) maxCount = v
        for (i in bins.indices) bins[i] = (bins[i] / maxCount).coerceIn(0f, 1f)
    }

    private fun recomputeViewportMatrix() {
        Matrix.setIdentityM(viewportMatrix, 0)
        if (viewportWidth <= 0 || viewportHeight <= 0) return

        val baseContentAspect = if (viewportHeight >= viewportWidth) {
            minOf(streamWidth, streamHeight).toFloat() / maxOf(streamWidth, streamHeight).toFloat()
        } else {
            maxOf(streamWidth, streamHeight).toFloat() / minOf(streamWidth, streamHeight).toFloat()
        }
        val contentAspect = baseContentAspect * anamorphicFactor
        val viewAspect = viewportWidth.toFloat() / viewportHeight.toFloat()

        var scaleX = 1f
        var scaleY = 1f
        if (viewAspect > contentAspect) {
            scaleX = contentAspect / viewAspect
        } else {
            scaleY = viewAspect / contentAspect
        }
        // Android Camera2 SurfaceTexture.getTransformMatrix() ALREADY applies natural mirror
        // horizontal flip for LENS_FACING_FRONT. So we only negate scaleX when mirrorFrontCamera
        // is OFF (to flip back to true un-mirrored / text-readable orientation).
        if (isFrontCamera && !mirrorFrontCamera) {
            scaleX = -scaleX
        }
        Matrix.scaleM(viewportMatrix, 0, scaleX, scaleY, 1f)
    }

    private fun updateOpticalTransitionScale() {
        val phase = opticalTransitionPhase
        if (phase == 0) {
            opticalScale = 1.0f
            return
        }
        val elapsed = (SystemClock.uptimeMillis() - opticalTransitionStartMs).coerceAtLeast(0L)
        if (phase == 1) {
            // Gently glide out of the old lens toward the target direction (zooming in -> gentle zoom up; out -> gentle zoom down)
            val t = (elapsed / 140f).coerceIn(0f, 1f)
            val eased = 1f - (1f - t) * (1f - t) * (1f - t)
            val target = if (opticalTransitionZoomIn) 1.16f else 0.90f
            opticalScale = 1.0f + (target - 1.0f) * eased
            if (elapsed < 550L) {
                requestRenderCallback?.invoke()
            } else {
                // Safety timeout if camera failed to deliver frame
                opticalTransitionPhase = 0
                opticalScale = 1.0f
                onLensSwitchSettled?.invoke()
                onLensSwitchSettled = null
            }
        } else if (phase == 2) {
            // New lens frame is live! Ease seamlessly from slight reciprocal scale into exact 1.0x
            val t = (elapsed / 220f).coerceIn(0f, 1f)
            val eased = 1f - (1f - t) * (1f - t) * (1f - t) * (1f - t)
            val start = if (opticalTransitionZoomIn) 0.88f else 1.13f
            opticalScale = start + (1.0f - start) * eased
            if (t < 1f) {
                requestRenderCallback?.invoke()
            } else {
                opticalTransitionPhase = 0
                opticalScale = 1.0f
            }
        }
    }

    private fun computeVideoAspectMatrix(vidW: Int, vidH: Int) {
        Matrix.setIdentityM(videoViewportMatrix, 0)
        val baseContentAspect = if (vidH >= vidW) {
            minOf(streamWidth, streamHeight).toFloat() / maxOf(streamWidth, streamHeight).toFloat()
        } else {
            maxOf(streamWidth, streamHeight).toFloat() / minOf(streamWidth, streamHeight).toFloat()
        }
        val contentAspect = baseContentAspect * anamorphicFactor
        val targetAspect = vidW.toFloat() / vidH.coerceAtLeast(1).toFloat()

        var scaleX = 1f
        var scaleY = 1f
        if (contentAspect > targetAspect) {
            scaleX = contentAspect / targetAspect
        } else {
            scaleY = targetAspect / contentAspect
        }
        if (isFrontCamera && !mirrorFrontCamera) {
            scaleX = -scaleX
        }
        Matrix.scaleM(videoViewportMatrix, 0, scaleX, scaleY, 1f)
    }

    private fun setupHistogramFbo() {
        val fbos = IntArray(1)
        val texs = IntArray(1)
        GLES30.glGenFramebuffers(1, fbos, 0)
        GLES30.glGenTextures(1, texs, 0)
        histFbo = fbos[0]
        histTex = texs[0]

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, histTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8,
            histWidth, histHeight, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, histFbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, histTex, 0
        )
        if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(histFbo), 0)
            GLES30.glDeleteTextures(1, intArrayOf(histTex), 0)
            histFbo = 0
            histTex = 0
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    private fun setupQrFbo() {
        val fbos = IntArray(1)
        val texs = IntArray(1)
        GLES30.glGenFramebuffers(1, fbos, 0)
        GLES30.glGenTextures(1, texs, 0)
        qrFbo = fbos[0]
        qrTex = texs[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, qrTex)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, qrWidth, qrHeight, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, qrFbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, qrTex, 0)
        if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(qrFbo), 0)
            GLES30.glDeleteTextures(1, intArrayOf(qrTex), 0)
            qrFbo = 0; qrTex = 0
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun setupLongExpFbos() {
        GLES30.glGenFramebuffers(3, longExpFbos, 0)
        GLES30.glGenTextures(3, longExpTexs, 0)
        for (i in 0 until 3) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, longExpTexs[i])
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, longExpWidth, longExpHeight, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, longExpFbos[i])
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, longExpTexs[i], 0)
            if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
                GLES30.glDeleteFramebuffers(3, longExpFbos, 0)
                GLES30.glDeleteTextures(3, longExpTexs, 0)
                longExpFbos = IntArray(3); longExpTexs = IntArray(3)
                break
            }
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun stepLongExposureOnGlThread(params: LookParameters) {
        // 1. Render current camera frame (clean, no overlays) into longExpFbos[0]
        val cleanParams = params.copy(
            focusPeakingEnabled = false,
            zebraEnabled = false,
            falseColorEnabled = false,
            splitPosition = 0f,
            logProfileEnabled = false
        )
        if (longExpNeedsReset) {
            longExpNeedsReset = false
            longExpFrameCount = 1
            longExpPingPong = 0
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, longExpFbos[1])
            GLES30.glViewport(0, 0, longExpWidth, longExpHeight)
            val idMat = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
            drawQuad(cleanParams, forHistogram = false, customMatrix = idMat)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            return
        }

        val idMat = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, longExpFbos[0])
        GLES30.glViewport(0, 0, longExpWidth, longExpHeight)
        drawQuad(cleanParams, forHistogram = false, customMatrix = idMat)

        // 2. Accumulate into ping-pong FBO
        longExpFrameCount++
        val srcTex = if (longExpPingPong == 0) longExpTexs[1] else longExpTexs[2]
        val dstFbo = if (longExpPingPong == 0) longExpFbos[2] else longExpFbos[1]
        longExpPingPong = 1 - longExpPingPong

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, dstFbo)
        GLES30.glViewport(0, 0, longExpWidth, longExpHeight)
        GLES30.glUseProgram(longExpProgram)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, srcTex)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(longExpProgram, "uPrevTex"), 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, longExpTexs[0])
        GLES30.glUniform1i(GLES30.glGetUniformLocation(longExpProgram, "uCurrTex"), 1)

        GLES30.glUniform1i(
            GLES30.glGetUniformLocation(longExpProgram, "uStyle"),
            if (longExpStyle == LongExposureStyle.LIGHT_TRAILS) 1 else 0
        )
        // Adaptive alpha floor (0.04) prevents 8-bit quantization stalling during long 8s–16s ND exposures
        val alpha = maxOf(1f / longExpFrameCount.toFloat(), 0.04f)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(longExpProgram, "uBlendAlpha"), alpha)

        drawFullQuadGeometry()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun drawBlitTex(texId: Int) {
        GLES30.glUseProgram(blitProgram)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(blitProgram, "uTex"), 0)
        drawFullQuadGeometry()
    }

    private fun drawFullQuadGeometry() {
        vertexBuffer.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer)
        vertexBuffer.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, vertexBuffer)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }

    private fun readBackFboBitmap(fbo: Int, w: Int, h: Int): Bitmap {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        buf.position(0)
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        buf.position(0)
        val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(buf) }
        // Flip vertically to upright Android Bitmap coordinates
        val mat = android.graphics.Matrix().apply { preScale(1f, -1f) }
        val upright = Bitmap.createBitmap(raw, 0, 0, w, h, mat, false)
        raw.recycle()
        return upright
    }

    private fun sampleQrFrame() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, qrFbo)
        GLES30.glViewport(0, 0, qrWidth, qrHeight)
        val idMat = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        drawQuad(LookParameters(lutIntensity = 0f), forHistogram = true, customMatrix = idMat)
        qrPixelBuf.position(0)
        GLES30.glReadPixels(0, 0, qrWidth, qrHeight, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, qrPixelBuf)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        qrPixelBuf.position(0)
        val bmp = Bitmap.createBitmap(qrWidth, qrHeight, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(qrPixelBuf)
        val mat = android.graphics.Matrix().apply { preScale(1f, -1f) }
        val upright = Bitmap.createBitmap(bmp, 0, 0, qrWidth, qrHeight, mat, false)
        bmp.recycle()
        onQrFrameSampled(upright)
    }

    private fun reportGpuInfo() {
        val max2d = IntArray(1)
        val max3d = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, max2d, 0)
        GLES30.glGetIntegerv(GLES30.GL_MAX_3D_TEXTURE_SIZE, max3d, 0)
        onGpuInfoReady(
            GpuDiagnosticsInfo(
                vendor = GLES30.glGetString(GLES30.GL_VENDOR) ?: "Unknown",
                renderer = GLES30.glGetString(GLES30.GL_RENDERER) ?: "Unknown",
                glVersion = GLES30.glGetString(GLES30.GL_VERSION) ?: "OpenGL ES 3.0",
                maxTextureSize = max2d[0].coerceAtLeast(2048),
                max3dTextureSize = max3d[0].coerceAtLeast(256)
            )
        )
    }

    private fun cacheUniformLocations() {
        uViewportMatrixLoc = GLES30.glGetUniformLocation(program, "uViewportMatrix")
        uTexMatrixLoc = GLES30.glGetUniformLocation(program, "uTexMatrix")
        uCameraTexLoc = GLES30.glGetUniformLocation(program, "uCameraTex")
        uLutTexLoc = GLES30.glGetUniformLocation(program, "uLutTex")
        uLutSizeLoc = GLES30.glGetUniformLocation(program, "uLutSize")
        uDomainMinLoc = GLES30.glGetUniformLocation(program, "uDomainMin")
        uDomainMaxLoc = GLES30.glGetUniformLocation(program, "uDomainMax")
        uLutIntensityLoc = GLES30.glGetUniformLocation(program, "uLutIntensity")
        uExposureLoc = GLES30.glGetUniformLocation(program, "uExposure")
        uContrastLoc = GLES30.glGetUniformLocation(program, "uContrast")
        uHighlightsLoc = GLES30.glGetUniformLocation(program, "uHighlights")
        uShadowsLoc = GLES30.glGetUniformLocation(program, "uShadows")
        uWhitesLoc = GLES30.glGetUniformLocation(program, "uWhites")
        uBlacksLoc = GLES30.glGetUniformLocation(program, "uBlacks")
        uTemperatureLoc = GLES30.glGetUniformLocation(program, "uTemperature")
        uTintLoc = GLES30.glGetUniformLocation(program, "uTint")
        uSaturationLoc = GLES30.glGetUniformLocation(program, "uSaturation")
        uVibranceLoc = GLES30.glGetUniformLocation(program, "uVibrance")
        uSharpeningLoc = GLES30.glGetUniformLocation(program, "uSharpening")
        uPhotonicStrengthLoc = GLES30.glGetUniformLocation(program, "uPhotonicStrength")
        uClarityLoc = GLES30.glGetUniformLocation(program, "uClarity")
        uHalationLoc = GLES30.glGetUniformLocation(program, "uHalation")
        uGrainLoc = GLES30.glGetUniformLocation(program, "uGrainAmount")
        uVignetteLoc = GLES30.glGetUniformLocation(program, "uVignetteAmount")
        uTimeLoc = GLES30.glGetUniformLocation(program, "uTime")
        uLogProfileLoc = GLES30.glGetUniformLocation(program, "uLogProfile")
        uFocusPeakingEnabledLoc = GLES30.glGetUniformLocation(program, "uFocusPeakingEnabled")
        uFocusPeakingColorLoc = GLES30.glGetUniformLocation(program, "uFocusPeakingColor")
        uZebraEnabledLoc = GLES30.glGetUniformLocation(program, "uZebraEnabled")
        uFalseColorEnabledLoc = GLES30.glGetUniformLocation(program, "uFalseColorEnabled")
        uSplitPositionLoc = GLES30.glGetUniformLocation(program, "uSplitPosition")
        uTexelStepLoc = GLES30.glGetUniformLocation(program, "uTexelStep")
    }

    fun release() {
        videoRecorder.releaseGlResourcesOnGlThread()
        surfaceTexture?.setOnFrameAvailableListener(null)
        surfaceTexture?.release()
        surfaceTexture = null
        lutManager.release()
        if (oesTextureId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
            oesTextureId = 0
        }
        if (histFbo != 0) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(histFbo), 0)
            histFbo = 0
        }
        if (histTex != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(histTex), 0)
            histTex = 0
        }
        if (qrFbo != 0) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(qrFbo), 0)
            qrFbo = 0
        }
        if (qrTex != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(qrTex), 0)
            qrTex = 0
        }
        if (longExpFbos[0] != 0) {
            GLES30.glDeleteFramebuffers(3, longExpFbos, 0)
            GLES30.glDeleteTextures(3, longExpTexs, 0)
            longExpFbos = IntArray(3); longExpTexs = IntArray(3)
        }
        if (program != 0) {
            GLES30.glDeleteProgram(program)
            program = 0
        }
        if (longExpProgram != 0) {
            GLES30.glDeleteProgram(longExpProgram)
            longExpProgram = 0
        }
        if (blitProgram != 0) {
            GLES30.glDeleteProgram(blitProgram)
            blitProgram = 0
        }
    }

    companion object {
        private val QUAD_VERTICES = floatArrayOf(
            -1f, -1f, 0f, 0f,
            1f, -1f, 1f, 0f,
            -1f, 1f, 0f, 1f,
            1f, 1f, 1f, 1f
        )
    }
}
