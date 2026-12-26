package com.nokt.camera.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Rational
import android.view.Surface
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

data class CapturedFramePayload(
    val jpegBytes: ByteArray?,
    val dngBytes: ByteArray?,
    val jpegOrientation: Int,
    val isFrontCamera: Boolean,
    val lensFocal35mm: Int,
    val aperture: Float,
    val iso: Int?,
    val exposureTimeNs: Long?
)

class Camera2Controller(
    private val context: Context,
    private val onCapabilitiesChanged: (CameraCapabilities) -> Unit,
    private val onTelemetryUpdated: (LiveTelemetry) -> Unit,
    private val onFacesDetected: (List<DetectedFaceBox>) -> Unit = {},
    private val onAuxiliaryLensRejected: (failedCameraId: String, reason: String) -> Unit = { _, _ -> },
    private val onError: (String) -> Unit
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val openCloseLock = Semaphore(1)

    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var surfaceTexture: SurfaceTexture? = null
    private var jpegImageReader: ImageReader? = null
    private var rawImageReader: ImageReader? = null

    private var activeCameraId: String = "0"
    private var activePhysicalCameraId: String? = null
    private var fallbackCameraId: String = "0"
    private var activeCapabilities: CameraCapabilities? = null
    private var activeCharacteristics: CameraCharacteristics? = null
    @Volatile
    private var activeZoomRatio: Float = 1.0f
    private val pendingRepeatingUpdate = AtomicBoolean(false)
    private var activeCaptureFormat: CaptureFormat = CaptureFormat.JPEG
    private var activePhotoQualityTier: PhotoQualityTier = PhotoQualityTier.HIGH
    private var activeFlashMode: FlashMode = FlashMode.OFF
    private var aeAfLocked: Boolean = false
    private var targetFps: Int = 30
    private var videoStabilizationEnabled: Boolean = true
    private var faceTrackingEnabled: Boolean = true
    private var shutterAngle180Locked: Boolean = false
    private var videoStreamMode: Boolean = false
    private var videoTargetLongEdge: Int = 1920
    private var videoTargetShortEdge: Int = 1080
    private var activePhotoOptionIsMaxRes: Boolean = false
    // v2.0 Pro-grade image quality state
    private var activeJpegQuality: Int = 98
    private var ultraHdrStillWanted: Boolean = false
    private var ultraHdrSessionActive: Boolean = false
    private var ultraHdrHalRejected: Boolean = false
    private var postRawBoostSettingEnabled: Boolean = false
    private var postRawBoostActive: Boolean = false
    private var distortionCorrectionWanted: Boolean = true
    private var manualState: ManualControlState = ManualControlState()
    private var deviceOrientationDegrees: Int = 0
    private var lastAutoIso: Int = 100
    private var lastAutoShutterNs: Long = 10_000_000L
    private var lastAfState: Int = CaptureResult.CONTROL_AF_STATE_INACTIVE
    private var lastAeState: Int = CaptureResult.CONTROL_AE_STATE_INACTIVE
    private var lastTelemetryPushMs: Long = 0L
    private var lastFacePushMs: Long = 0L

    // Pending still-capture state
    private var pendingCaptureCallback: ((Result<CapturedFramePayload>) -> Unit)? = null
    private var pendingJpegBytes: ByteArray? = null
    private var pendingRawImage: Image? = null
    private var pendingCaptureResult: TotalCaptureResult? = null
    private var expectingJpeg: Boolean = false
    private var expectingRaw: Boolean = false
    private var pendingOrientation: Int = 90

    // Pending rapid zero-EV burst stack (Deep Fusion / Low-Light)
    private var pendingBurstTargetCount: Int = 0
    private var pendingBurstJpegs: MutableList<ByteArray> = mutableListOf()
    private var pendingBurstResults: MutableList<TotalCaptureResult> = mutableListOf()
    private var pendingBurstCallback: ((Result<List<CapturedFramePayload>>) -> Unit)? = null
    private var pendingBurstTimeoutRunnable: Runnable? = null

    fun setDeviceOrientationDegrees(degrees: Int) {
        deviceOrientationDegrees = ((degrees + 45) / 90 * 90) % 360
    }

    fun start(
        surfaceTexture: SurfaceTexture,
        lens: CameraLensOption,
        fallbackRearId: String,
        captureFormat: CaptureFormat
    ) {
        this.surfaceTexture = surfaceTexture
        this.fallbackCameraId = fallbackRearId
        this.activePhysicalCameraId = lens.physicalCameraId
        this.activeZoomRatio = lens.zoomRatio
        this.activeCaptureFormat = captureFormat
        startBackgroundThread()
        openCamera(lens.cameraId, lens.physicalCameraId)
    }

    fun switchLens(lens: CameraLensOption) {
        val handler = backgroundHandler ?: return
        handler.post {
            val currentCaps = activeCapabilities
            if (cameraDevice != null &&
                captureSession != null &&
                lens.cameraId == activeCameraId &&
                lens.physicalCameraId == activePhysicalCameraId &&
                currentCaps != null
            ) {
                // Smooth zero-teardown zoom ratio switch (Logical Multi-Cam / CONTROL_ZOOM_RATIO fast path)
                activeZoomRatio = lens.zoomRatio.coerceIn(
                    currentCaps.zoomRatioRange.start,
                    currentCaps.zoomRatioRange.endInclusive
                )
                updateRepeatingPreview()
                return@post
            }

            if (cameraDevice != null &&
                lens.cameraId == activeCameraId &&
                lens.physicalCameraId != activePhysicalCameraId
            ) {
                // Same logical camera device, switching direct physical sub-camera via OutputConfiguration.setPhysicalCameraId!
                activePhysicalCameraId = lens.physicalCameraId
                activeZoomRatio = lens.zoomRatio
                val probeId = lens.physicalCameraId ?: lens.cameraId
                runCatching {
                    val chars = cameraManager.getCameraCharacteristics(probeId)
                    val caps = CameraCapabilities.probe(probeId, chars)
                    activeCharacteristics = chars
                    activeCapabilities = caps
                    onCapabilitiesChanged(caps)
                }
                createCaptureSession()
                return@post
            }

            // Camera ID changed: close safely and reopen target lens sequentially on the camera thread (zero eviction race!)
            activePhysicalCameraId = lens.physicalCameraId
            activeZoomRatio = lens.zoomRatio
            closeCameraInternal()
            openCameraOnCurrentThread(lens.cameraId, lens.physicalCameraId)
        }
    }

    fun setVideoStreamMode(enabled: Boolean, targetLongEdge: Int = 1920, targetShortEdge: Int = 1080) {
        val changed = videoStreamMode != enabled ||
            (enabled && (videoTargetLongEdge != targetLongEdge || videoTargetShortEdge != targetShortEdge))
        if (!changed) return
        videoStreamMode = enabled
        videoTargetLongEdge = targetLongEdge
        videoTargetShortEdge = targetShortEdge
        val caps = activeCapabilities
        if (cameraDevice != null && surfaceTexture != null && caps != null) {
            createCaptureSession()
        }
    }

    fun getActivePreviewSize(): android.util.Size? {
        val caps = activeCapabilities ?: return null
        return if (videoStreamMode) {
            caps.choosePreviewSizeForVideo(videoTargetLongEdge, videoTargetShortEdge)
        } else {
            caps.optimalPreviewSize
        }
    }

    fun setPhotoQualityTier(tier: PhotoQualityTier) {
        if (tier == activePhotoQualityTier) return
        activePhotoQualityTier = tier
        if (cameraDevice != null && surfaceTexture != null) {
            createCaptureSession()
        }
    }

    fun setCaptureFormat(format: CaptureFormat) {
        val normalized = if (activeCapabilities?.supportsRaw == true) format else CaptureFormat.JPEG
        if (normalized == activeCaptureFormat) return
        activeCaptureFormat = normalized
        if (cameraDevice != null && surfaceTexture != null) {
            createCaptureSession()
        }
    }

    /**
     * v2.0: on-sensor JPEG quality (CaptureRequest.JPEG_QUALITY) used for every still + burst
     * frame. 92 = compact, 96 = high, 100 = archival. No session rebuild required.
     */
    fun setJpegQualityPreset(quality: Int) {
        activeJpegQuality = quality.coerceIn(85, 100)
    }

    /**
     * v2.0: request Ultra HDR (ImageFormat.JPEG_R, 10-bit gainmap) still capture. Silently
     * falls back to standard JPEG on devices without 10-bit dynamic range support, when
     * MAX-res pixel mode is active, or if the OEM HAL rejects the JPEG_R session config.
     */
    fun setUltraHdrStillCapture(enabled: Boolean) {
        if (ultraHdrStillWanted == enabled) return
        ultraHdrStillWanted = enabled
        ultraHdrHalRejected = false // allow a fresh attempt after user toggles
        if (cameraDevice != null && surfaceTexture != null) {
            createCaptureSession()
        }
    }

    /** v2.0: persistent setting gating the night Post-RAW sensitivity boost. */
    fun setPostRawBoostEnabled(enabled: Boolean) {
        postRawBoostSettingEnabled = enabled
    }

    /**
     * v2.0: arm/disarm the night Post-RAW sensitivity boost for the next still/burst
     * sequence. Uses HAL digital gain applied AFTER on-sensor noise reduction with a matched
     * negative EV compensation so shadows gain encoding precision while highlights keep headroom.
     */
    fun setPostRawBoostActive(active: Boolean) {
        postRawBoostActive = active
    }

    /** v2.0: prefer lens DISTORTION_CORRECTION_MODE_HIGH_QUALITY (API 28+) when supported. */
    fun setDistortionCorrection(enabled: Boolean) {
        if (distortionCorrectionWanted == enabled) return
        distortionCorrectionWanted = enabled
        updateRepeatingPreview()
    }

    fun setZoomRatio(ratio: Float) {
        val caps = activeCapabilities ?: return
        val clamped = ratio.coerceIn(
            caps.zoomRatioRange.start,
            caps.zoomRatioRange.endInclusive
        )
        if (kotlin.math.abs(clamped - activeZoomRatio) < 0.001f) return
        activeZoomRatio = clamped
        updateRepeatingPreview()
    }

    fun setFlashMode(mode: FlashMode) {
        val normalized = if (activeCapabilities?.hasFlash == true) mode else FlashMode.OFF
        if (normalized == activeFlashMode) return
        activeFlashMode = normalized
        updateRepeatingPreview()
    }

    fun setTargetFps(fps: Int) {
        if (fps == targetFps) return
        targetFps = fps
        updateRepeatingPreview()
    }

    fun setVideoStabilization(enabled: Boolean) {
        if (videoStabilizationEnabled == enabled) return
        videoStabilizationEnabled = enabled
        updateRepeatingPreview()
    }

    fun setFaceTrackingEnabled(enabled: Boolean) {
        if (faceTrackingEnabled == enabled) return
        faceTrackingEnabled = enabled
        if (!enabled) onFacesDetected(emptyList())
        updateRepeatingPreview()
    }

    fun setShutterAngle180Lock(locked: Boolean, fps: Int) {
        shutterAngle180Locked = locked
        targetFps = fps
        updateRepeatingPreview()
    }

    fun getDeviceOrientationDegrees(): Int = deviceOrientationDegrees

    fun captureStillWithEvOverride(
        evStepOverride: Int?,
        settleDelayMs: Long = 0L,
        onComplete: (Result<CapturedFramePayload>) -> Unit
    ) {
        val prevEv = manualState.evSteps
        val handler = backgroundHandler
        if (evStepOverride != null && evStepOverride != prevEv) {
            manualState = manualState.copy(evSteps = evStepOverride)
            updateRepeatingPreview()
            val waitMs = settleDelayMs.coerceIn(0L, 450L)
            if (waitMs > 0L && handler != null) {
                handler.postDelayed({
                    captureStill { result ->
                        manualState = manualState.copy(evSteps = prevEv)
                        updateRepeatingPreview()
                        onComplete(result)
                    }
                }, waitMs)
                return
            }
        }
        captureStill { result ->
            if (evStepOverride != null) {
                manualState = manualState.copy(evSteps = prevEv)
                updateRepeatingPreview()
            }
            onComplete(result)
        }
    }

    /**
     * Captures a rapid hardware `session.captureBurst` of [frameCount] JPEG frames at the current
     * exposure for Deep Fusion / Low-Light temporal noise-reduction stacking with minimal inter-frame shake.
     */
    fun captureRapidZeroEvBurst(
        frameCount: Int = 3,
        onComplete: (Result<List<CapturedFramePayload>>) -> Unit
    ) {
        val handler = backgroundHandler
        val device = cameraDevice
        val session = captureSession
        val caps = activeCapabilities
        val jReader = jpegImageReader

        if (handler == null || device == null || session == null || caps == null || jReader == null) {
            onComplete(Result.failure(IllegalStateException("Camera is not ready")))
            return
        }

        val count = frameCount.coerceIn(2, 10)
        handler.post {
            if (pendingCaptureCallback != null || pendingBurstCallback != null) {
                onComplete(Result.failure(IllegalStateException("Capture already in progress")))
                return@post
            }

            try {
                pendingOrientation = computeJpegOrientation(caps)
                pendingBurstTargetCount = count
                pendingBurstJpegs.clear()
                pendingBurstResults.clear()
                pendingBurstCallback = onComplete

                val requests = List(count) {
                    device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                        addTarget(jReader.surface)
                        set(CaptureRequest.JPEG_QUALITY, activeJpegQuality.toByte())
                        set(CaptureRequest.JPEG_ORIENTATION, pendingOrientation)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && activePhotoOptionIsMaxRes) {
                            set(
                                CaptureRequest.SENSOR_PIXEL_MODE,
                                CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION
                            )
                        }
                        applyControlsToBuilder(this, caps, isStillCapture = true)
                        set(CaptureRequest.CONTROL_CAPTURE_INTENT, CaptureRequest.CONTROL_CAPTURE_INTENT_STILL_CAPTURE)
                    }.build()
                }

                val timeoutRunnable = Runnable {
                    finalizeOrFailBurst(timedOut = true)
                }
                pendingBurstTimeoutRunnable = timeoutRunnable
                handler.postDelayed(timeoutRunnable, 1400L + count * 700L)

                session.captureBurst(
                    requests,
                    object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureCompleted(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            result: TotalCaptureResult
                        ) {
                            pendingBurstResults.add(result)
                            maybeFinalizeBurst()
                        }

                        override fun onCaptureFailed(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            failure: CaptureFailure
                        ) {
                            if (pendingBurstJpegs.isEmpty()) {
                                finalizeOrFailBurst(timedOut = true)
                            }
                        }
                    },
                    handler
                )
            } catch (t: Throwable) {
                pendingBurstTimeoutRunnable?.let { handler.removeCallbacks(it) }
                pendingBurstTimeoutRunnable = null
                pendingBurstTargetCount = 0
                pendingBurstJpegs.clear()
                pendingBurstResults.clear()
                pendingBurstCallback = null
                onComplete(Result.failure(t))
            }
        }
    }

    fun setAeAfLocked(locked: Boolean) {
        if (aeAfLocked == locked) return
        aeAfLocked = locked
        updateRepeatingPreview()
    }

    fun updateManualControls(state: ManualControlState) {
        manualState = state
        updateRepeatingPreview()
    }

    fun triggerTapToFocus(normX: Float, normY: Float) {
        val session = captureSession ?: return
        val device = cameraDevice ?: return
        val caps = activeCapabilities ?: return
        val handler = backgroundHandler ?: return

        handler.post {
            try {
                val activeRect = caps.activeArraySize
                // Transform portrait normalized coordinates into sensor coordinates
                val sensorNormX: Float
                val sensorNormY: Float
                when (caps.sensorOrientation) {
                    90 -> {
                        sensorNormX = normY
                        sensorNormY = 1f - normX
                    }
                    270 -> {
                        sensorNormX = 1f - normY
                        sensorNormY = if (caps.lensFacing == LensFacing.FRONT) 1f - normX else normX
                    }
                    180 -> {
                        sensorNormX = 1f - normX
                        sensorNormY = 1f - normY
                    }
                    else -> {
                        sensorNormX = normX
                        sensorNormY = normY
                    }
                }

                val cx = (activeRect.left + sensorNormX * activeRect.width()).roundToInt()
                val cy = (activeRect.top + sensorNormY * activeRect.height()).roundToInt()
                val halfW = (activeRect.width() * 0.08f).roundToInt().coerceAtLeast(64)
                val halfH = (activeRect.height() * 0.08f).roundToInt().coerceAtLeast(64)

                val focusRect = Rect(
                    (cx - halfW).coerceIn(activeRect.left, activeRect.right - 1),
                    (cy - halfH).coerceIn(activeRect.top, activeRect.bottom - 1),
                    (cx + halfW).coerceIn(activeRect.left + 1, activeRect.right),
                    (cy + halfH).coerceIn(activeRect.top + 1, activeRect.bottom)
                )
                val metering = arrayOf(MeteringRectangle(focusRect, MeteringRectangle.METERING_WEIGHT_MAX - 1))

                val triggerBuilder = buildPreviewRequestBuilder(device, caps) ?: return@post
                if (manualState.manualFocusNormalized == null) {
                    triggerBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                    triggerBuilder.set(CaptureRequest.CONTROL_AF_REGIONS, metering)
                    triggerBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
                }
                if (!manualState.isManualExposure) {
                    triggerBuilder.set(CaptureRequest.CONTROL_AE_REGIONS, metering)
                    triggerBuilder.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_START)
                }
                session.capture(triggerBuilder.build(), previewCaptureCallback, handler)
                updateRepeatingPreview()
            } catch (t: Throwable) {
                Log.w(TAG, "Tap-to-focus ignored: ${t.message}")
            }
        }
    }

    fun captureStill(onComplete: (Result<CapturedFramePayload>) -> Unit) {
        val handler = backgroundHandler
        val device = cameraDevice
        val session = captureSession
        val caps = activeCapabilities

        if (handler == null || device == null || session == null || caps == null) {
            onComplete(Result.failure(IllegalStateException("Camera is not ready")))
            return
        }

        handler.post {
            if (pendingCaptureCallback != null || pendingBurstCallback != null) {
                onComplete(Result.failure(IllegalStateException("Capture already in progress")))
                return@post
            }

            // Fast, bounded AE precapture / AF convergence guard:
            // Only waits briefly when flash needs precapture metering or AF is mid-scan;
            // fires with zero added latency when focus & exposure are already converged!
            val needsFlashPrecapture = caps.hasFlash && !manualState.isManualExposure && (
                activeFlashMode == FlashMode.ON ||
                    (activeFlashMode == FlashMode.AUTO && lastAeState == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED)
                )
            val isAfScanning = manualState.manualFocusNormalized == null && (
                lastAfState == CaptureResult.CONTROL_AF_STATE_ACTIVE_SCAN ||
                    lastAfState == CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN
                )

            if (needsFlashPrecapture) {
                runCatching {
                    val preBuilder = buildPreviewRequestBuilder(device, caps)
                    if (preBuilder != null) {
                        preBuilder.set(
                            CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER,
                            CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_START
                        )
                        session.capture(preBuilder.build(), previewCaptureCallback, handler)
                    }
                }
                handler.postDelayed({ executeStillCaptureInternal(onComplete) }, 280L)
            } else if (isAfScanning) {
                handler.postDelayed({ executeStillCaptureInternal(onComplete) }, 160L)
            } else {
                executeStillCaptureInternal(onComplete)
            }
        }
    }

    private fun executeStillCaptureInternal(onComplete: (Result<CapturedFramePayload>) -> Unit) {
        val handler = backgroundHandler
        val device = cameraDevice
        val session = captureSession
        val caps = activeCapabilities

        if (handler == null || device == null || session == null || caps == null) {
            onComplete(Result.failure(IllegalStateException("Camera is not ready")))
            return
        }
        if (pendingCaptureCallback != null) {
            onComplete(Result.failure(IllegalStateException("Capture already in progress")))
            return
        }

        try {
            val wantsRaw = (activeCaptureFormat == CaptureFormat.RAW || activeCaptureFormat == CaptureFormat.RAW_PLUS_JPEG) &&
                caps.supportsRaw && rawImageReader != null && !activePhotoOptionIsMaxRes
            val wantsJpeg = activeCaptureFormat == CaptureFormat.JPEG ||
                activeCaptureFormat == CaptureFormat.RAW_PLUS_JPEG || !wantsRaw

            pendingCaptureCallback = onComplete
            pendingJpegBytes = null
            pendingRawImage?.close()
            pendingRawImage = null
            pendingCaptureResult = null
            expectingJpeg = wantsJpeg
            expectingRaw = wantsRaw

            pendingOrientation = computeJpegOrientation(caps)

            val captureBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            if (wantsJpeg) {
                jpegImageReader?.surface?.let { captureBuilder.addTarget(it) }
                captureBuilder.set(CaptureRequest.JPEG_QUALITY, activeJpegQuality.toByte())
                captureBuilder.set(CaptureRequest.JPEG_ORIENTATION, pendingOrientation)
            }
            if (wantsRaw) {
                rawImageReader?.surface?.let { captureBuilder.addTarget(it) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && activePhotoOptionIsMaxRes) {
                captureBuilder.set(
                    CaptureRequest.SENSOR_PIXEL_MODE,
                    CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION
                )
            }
            applyControlsToBuilder(captureBuilder, caps, isStillCapture = true)
            captureBuilder.set(CaptureRequest.CONTROL_CAPTURE_INTENT, CaptureRequest.CONTROL_CAPTURE_INTENT_STILL_CAPTURE)

            session.capture(
                captureBuilder.build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult
                    ) {
                        pendingCaptureResult = result
                        maybeFinalizeCapture()
                    }

                    override fun onCaptureFailed(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        failure: CaptureFailure
                    ) {
                        failPendingCapture(IllegalStateException("Capture failed (reason=${failure.reason})"))
                    }
                },
                handler
            )
        } catch (t: Throwable) {
            failPendingCapture(t)
        }
    }

    fun stop() {
        closeCameraInternal()
        stopBackgroundThread()
    }

    @SuppressLint("MissingPermission")
    private fun openCamera(cameraId: String, physicalCameraId: String? = null) {
        val handler = backgroundHandler ?: return
        handler.post {
            openCameraOnCurrentThread(cameraId, physicalCameraId)
        }
    }

    @SuppressLint("MissingPermission")
    private fun openCameraOnCurrentThread(cameraId: String, physicalCameraId: String?) {
        val handler = backgroundHandler ?: return
        try {
            if (!openCloseLock.tryAcquire(2500, TimeUnit.MILLISECONDS)) {
                onError("Camera busy — please retry.")
                return
            }
            val probeId = physicalCameraId ?: cameraId
            val chars = cameraManager.getCameraCharacteristics(probeId)
            val caps = CameraCapabilities.probe(probeId, chars)
            activeCameraId = cameraId
            activePhysicalCameraId = physicalCameraId
            activeCharacteristics = chars
            activeCapabilities = caps
            activeZoomRatio = activeZoomRatio.coerceIn(
                caps.zoomRatioRange.start,
                caps.zoomRatioRange.endInclusive
            )
            onCapabilitiesChanged(caps)

            Log.i(TAG, "Opening cameraId=$cameraId physicalId=$physicalCameraId (${caps.focalLength35mmEq}mm eq, systemCam=${caps.isSystemCamera})")
            cameraManager.openCamera(cameraId, stateCallback, handler)
        } catch (e: CameraAccessException) {
            openCloseLock.release()
            if (cameraId != fallbackCameraId || physicalCameraId != null) {
                Log.w(TAG, "Auxiliary camera $cameraId/$physicalCameraId rejected (CameraAccessException: ${e.message}); rolling back to $fallbackCameraId")
                onAuxiliaryLensRejected(physicalCameraId ?: cameraId, e.message ?: "Restricted by OEM HAL")
                activePhysicalCameraId = null
                activeZoomRatio = 1.0f
                openCameraOnCurrentThread(fallbackCameraId, null)
            } else {
                onError("Camera access error: ${e.message ?: "unavailable"}")
            }
        } catch (e: SecurityException) {
            openCloseLock.release()
            if (cameraId != fallbackCameraId || physicalCameraId != null) {
                // Android 11+ CameraService throws SecurityException when an OEM flags an auxiliary lens SYSTEM_CAMERA!
                Log.w(TAG, "Auxiliary camera $cameraId/$physicalCameraId blocked by SYSTEM_CAMERA policy (${e.message}); rolling back to $fallbackCameraId")
                onAuxiliaryLensRejected(physicalCameraId ?: cameraId, "Restricted by OEM SYSTEM_CAMERA policy")
                activePhysicalCameraId = null
                activeZoomRatio = 1.0f
                openCameraOnCurrentThread(fallbackCameraId, null)
            } else {
                onError("Camera permission missing.")
            }
        } catch (e: IllegalArgumentException) {
            openCloseLock.release()
            if (cameraId != fallbackCameraId || physicalCameraId != null) {
                Log.w(TAG, "Auxiliary camera $cameraId/$physicalCameraId invalid (${e.message}); rolling back to $fallbackCameraId")
                onAuxiliaryLensRejected(physicalCameraId ?: cameraId, "Unsupported auxiliary camera ID")
                activePhysicalCameraId = null
                activeZoomRatio = 1.0f
                openCameraOnCurrentThread(fallbackCameraId, null)
            } else {
                onError("Camera unavailable: ${e.message ?: "unknown"}")
            }
        } catch (t: Throwable) {
            openCloseLock.release()
            if (cameraId != fallbackCameraId || physicalCameraId != null) {
                Log.w(TAG, "Auxiliary camera $cameraId/$physicalCameraId failed (${t.message}); rolling back to $fallbackCameraId")
                onAuxiliaryLensRejected(physicalCameraId ?: cameraId, t.message ?: "Unavailable")
                activePhysicalCameraId = null
                activeZoomRatio = 1.0f
                openCameraOnCurrentThread(fallbackCameraId, null)
            } else {
                onError("Failed to open camera: ${t.message ?: "unknown error"}")
            }
        }
    }

    private val stateCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            openCloseLock.release()
            cameraDevice = camera
            createCaptureSession()
        }

        override fun onDisconnected(camera: CameraDevice) {
            openCloseLock.release()
            camera.close()
            if (cameraDevice === camera) cameraDevice = null
        }

        override fun onError(camera: CameraDevice, error: Int) {
            openCloseLock.release()
            camera.close()
            if (cameraDevice === camera) cameraDevice = null
            val message = when (error) {
                ERROR_CAMERA_IN_USE -> "Camera is in use by another app."
                ERROR_MAX_CAMERAS_IN_USE -> "Too many cameras open simultaneously."
                ERROR_CAMERA_DISABLED -> "Camera disabled by device policy."
                ERROR_CAMERA_DEVICE -> "Camera hardware encountered a recoverable error."
                else -> "Camera service error ($error)."
            }
            onError(message)
        }
    }

    private fun createCaptureSession() {
        val device = cameraDevice ?: return
        val caps = activeCapabilities ?: return
        val st = surfaceTexture ?: return
        val handler = backgroundHandler ?: return

        try {
            captureSession?.close()
            captureSession = null
            jpegImageReader?.close()
            rawImageReader?.close()
            rawImageReader = null

            val chosenPreview = if (videoStreamMode) {
                caps.choosePreviewSizeForVideo(videoTargetLongEdge, videoTargetShortEdge)
            } else {
                caps.optimalPreviewSize
            }
            st.setDefaultBufferSize(chosenPreview.width, chosenPreview.height)
            onCapabilitiesChanged(caps)
            previewSurface?.release()
            val pSurface = Surface(st)
            previewSurface = pSurface

            val photoOption = caps.resolvePhotoOption(activePhotoQualityTier)
            activePhotoOptionIsMaxRes = photoOption.requiresMaxResolutionPixelMode
            val chosenJpeg = photoOption.size
            // v2.0 Ultra HDR: swap the still-capture reader to ImageFormat.JPEG_R (10-bit
            // gainmap stills) on API 34+ hardware with 10-bit dynamic range support. JPEG_R
            // payloads remain 100% backward-compatible JPEG files, so every downstream byte
            // path (EXIF, gallery, pristine save) keeps working untouched.
            val ultraHdrEligible = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                caps.supportsUltraHdr &&
                ultraHdrStillWanted &&
                !ultraHdrHalRejected &&
                activeCaptureFormat == CaptureFormat.JPEG &&
                !photoOption.requiresMaxResolutionPixelMode
            val stillReaderFormat = if (ultraHdrEligible) ImageFormat.JPEG_R else ImageFormat.JPEG
            ultraHdrSessionActive = ultraHdrEligible
            val jReader = ImageReader.newInstance(
                chosenJpeg.width,
                chosenJpeg.height,
                stillReaderFormat,
                6
            ).apply {
                setOnImageAvailableListener({ reader ->
                    val image = reader.acquireNextImage() ?: return@setOnImageAvailableListener
                    try {
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        if (pendingBurstCallback != null && pendingBurstTargetCount > 0) {
                            pendingBurstJpegs.add(bytes)
                            maybeFinalizeBurst()
                        } else {
                            pendingJpegBytes = bytes
                            maybeFinalizeCapture()
                        }
                    } finally {
                        image.close()
                    }
                }, handler)
            }
            jpegImageReader = jReader

            val surfaces = mutableListOf(pSurface, jReader.surface)

            val wantsRaw = (activeCaptureFormat == CaptureFormat.RAW || activeCaptureFormat == CaptureFormat.RAW_PLUS_JPEG) &&
                caps.supportsRaw && caps.optimalRawSize != null && !activePhotoOptionIsMaxRes
            if (wantsRaw) {
                val rawSize = caps.optimalRawSize!!
                val rReader = ImageReader.newInstance(
                    rawSize.width,
                    rawSize.height,
                    ImageFormat.RAW_SENSOR,
                    2
                ).apply {
                    setOnImageAvailableListener({ reader ->
                        val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                        pendingRawImage?.close()
                        pendingRawImage = image
                        maybeFinalizeCapture()
                    }, handler)
                }
                rawImageReader = rReader
                surfaces.add(rReader.surface)
            }

            val sessionCallback = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (cameraDevice == null) {
                        session.close()
                        return
                    }
                    captureSession = session
                    updateRepeatingPreview()
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    if (ultraHdrSessionActive) {
                        // OEM HAL rejected the JPEG_R stream combo — sticky-disable and rebuild
                        // the session with the standard JPEG reader (zero user-facing failure).
                        Log.w(TAG, "JPEG_R session rejected by HAL; falling back to standard JPEG")
                        ultraHdrSessionActive = false
                        ultraHdrHalRejected = true
                        createCaptureSession()
                    } else if (wantsRaw) {
                        activeCaptureFormat = CaptureFormat.JPEG
                        createCaptureSession()
                    } else if (activePhotoQualityTier == PhotoQualityTier.MAX) {
                        // Graceful fallback if OEM HAL restricts full quad-bayer stream in 3rd-party Camera2
                        activePhotoQualityTier = PhotoQualityTier.HIGH
                        createCaptureSession()
                    } else if (activePhysicalCameraId != null || activeCameraId != fallbackCameraId) {
                        val failedId = activePhysicalCameraId ?: activeCameraId
                        Log.w(TAG, "Auxiliary session config failed for $failedId; rolling back to $fallbackCameraId")
                        onAuxiliaryLensRejected(failedId, "Session unsupported by OEM HAL")
                        activePhysicalCameraId = null
                        activeZoomRatio = 1.0f
                        closeCameraInternal()
                        openCameraOnCurrentThread(fallbackCameraId, null)
                    } else {
                        onError("Failed to configure camera session.")
                    }
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val physId = activePhysicalCameraId
                val outputs = surfaces.mapIndexed { idx, surf ->
                    OutputConfiguration(surf).apply {
                        if (physId != null) {
                            setPhysicalCameraId(physId)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            idx == 1 && activePhotoOptionIsMaxRes
                        ) {
                            addSensorPixelModeUsed(CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
                        }
                    }
                }
                // Session callbacks are dispatched through an Executor backed by the SAME
                // backgroundHandler the camera device itself uses. startBackgroundThread()
                // spins up a fresh HandlerThread on every start()/retry, so this executor can
                // never hit a RejectedExecutionException from a shut-down pool after
                // onPause -> onResume, screen transitions, or "Retry Camera" (Bug fix: the
                // previous dedicated single-thread executor was a process-lifetime object that
                // could be terminated while the controller kept being reused). Routing session
                // callbacks through backgroundHandler also guarantees that onConfigured /
                // onConfigureFailed mutate controller state on the camera thread — no
                // cross-thread races.
                val sessionCallbackExecutor = Executor { command ->
                    val handler = backgroundHandler
                    if (handler == null || !handler.post(command)) {
                        Log.w(
                            TAG,
                            "Dropped Camera2 session callback: background thread unavailable (shutting down?)"
                        )
                    }
                }
                val config = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    outputs,
                    sessionCallbackExecutor,
                    sessionCallback
                )
                device.createCaptureSession(config)
            } else {
                @Suppress("DEPRECATION")
                device.createCaptureSession(surfaces, sessionCallback, handler)
            }
        } catch (t: Throwable) {
            onError("Session setup error: ${t.message ?: "unknown"}")
        }
    }

    private fun updateRepeatingPreview() {
        val handler = backgroundHandler ?: return
        // Coalesce rapid 120Hz zoom/manual updates so Camera2 HAL always applies the latest value
        // with zero Binder queue backlog or laggy frame stutter.
        if (!pendingRepeatingUpdate.compareAndSet(false, true)) return
        handler.post {
            pendingRepeatingUpdate.set(false)
            val session = captureSession ?: return@post
            val device = cameraDevice ?: return@post
            val caps = activeCapabilities ?: return@post
            try {
                val builder = buildPreviewRequestBuilder(device, caps) ?: return@post
                session.setRepeatingRequest(builder.build(), previewCaptureCallback, handler)
            } catch (t: Throwable) {
                Log.w(TAG, "Repeating request failed: ${t.message}")
            }
        }
    }

    private fun buildPreviewRequestBuilder(
        device: CameraDevice,
        caps: CameraCapabilities
    ): CaptureRequest.Builder? {
        val surface = previewSurface ?: return null
        if (!surface.isValid) return null
        val template = if (videoStreamMode) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW
        val builder = device.createCaptureRequest(template)
        builder.addTarget(surface)
        applyControlsToBuilder(builder, caps, isStillCapture = false)
        return builder
    }

    private fun applyControlsToBuilder(
        builder: CaptureRequest.Builder,
        caps: CameraCapabilities,
        isStillCapture: Boolean = false
    ) {
        builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)

        // ISP Hardware Image Quality Enhancement:
        // HIGH_QUALITY noise reduction, edge sharpness, aberration, tonemap, hot-pixel & lens shading on stills;
        // Full FAST ISP pipeline (including aberration, shading & tonemap) on live preview/video to sustain 60fps.
        if (isStillCapture) {
            builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
            builder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_HIGH_QUALITY)
            builder.set(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY)
            builder.set(CaptureRequest.HOT_PIXEL_MODE, CaptureRequest.HOT_PIXEL_MODE_HIGH_QUALITY)
            builder.set(CaptureRequest.SHADING_MODE, CaptureRequest.SHADING_MODE_HIGH_QUALITY)
            builder.set(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_HIGH_QUALITY)
        } else {
            builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_FAST)
            builder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_FAST)
            builder.set(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_FAST)
            builder.set(CaptureRequest.HOT_PIXEL_MODE, CaptureRequest.HOT_PIXEL_MODE_FAST)
            builder.set(CaptureRequest.SHADING_MODE, CaptureRequest.SHADING_MODE_FAST)
            builder.set(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_FAST)
        }
        if (caps.supportsAntibandingAuto) {
            builder.set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, CaptureRequest.CONTROL_AE_ANTIBANDING_MODE_AUTO)
        }

        // v2.0: Lens distortion correction (API 28+) — straightens ultra-wide auxiliary lens
        // geometry with the ISP's HIGH_QUALITY implementation on stills, FAST on live preview.
        if (caps.supportsDistortionCorrection) {
            builder.set(
                CaptureRequest.DISTORTION_CORRECTION_MODE,
                if (!distortionCorrectionWanted) {
                    CameraMetadata.DISTORTION_CORRECTION_MODE_OFF
                } else if (isStillCapture) {
                    CameraMetadata.DISTORTION_CORRECTION_MODE_HIGH_QUALITY
                } else {
                    CameraMetadata.DISTORTION_CORRECTION_MODE_FAST
                }
            )
        }
        if (!isStillCapture && faceTrackingEnabled && caps.faceDetectMode != CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF) {
            builder.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, caps.faceDetectMode)
        } else if (caps.faceDetectMode != CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF) {
            builder.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE, CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF)
        }

        // Zoom control (API 30+ CONTROL_ZOOM_RATIO primary path; SCALER_CROP_REGION fallback)
        val clampedZoom = activeZoomRatio.coerceIn(
            caps.zoomRatioRange.start,
            caps.zoomRatioRange.endInclusive
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && caps.supportsZoomRatioControl) {
            builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, clampedZoom)
        } else if (clampedZoom > 1.001f) {
            val active = caps.activeArraySize
            val cropW = (active.width() / clampedZoom).roundToInt().coerceAtLeast(1)
            val cropH = (active.height() / clampedZoom).roundToInt().coerceAtLeast(1)
            val left = (active.width() - cropW) / 2
            val top = (active.height() - cropH) / 2
            builder.set(CaptureRequest.SCALER_CROP_REGION, Rect(left, top, left + cropW, top + cropH))
        }

        // OIS & EIS stabilization:
        // - OIS always ON when supported.
        // - Video EIS: prefer API 33+ PREVIEW_STABILIZATION in Video mode (stabilizes BOTH viewfinder
        //   AND GL-recorded MP4 stream like iPhone!), and disable EIS crop in Photo mode so stills keep full FOV.
        if (caps.supportsOis) {
            builder.set(
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON
            )
        }
        if (videoStreamMode && videoStabilizationEnabled && !isStillCapture) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && caps.supportsPreviewStabilization) {
                builder.set(
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION
                )
            } else if (caps.supportsVideoStabilization) {
                builder.set(
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                    CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
                )
            }
        } else if (caps.supportsVideoStabilization || caps.supportsPreviewStabilization) {
            builder.set(
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF
            )
        }

        // Exposure: Manual ISO/Shutter (or 180° cinema shutter lock) vs Auto AE + EV Comp + Flash/Torch
        val state = manualState
        val supportsFlash = caps.hasFlash
        val cinemaShutterNs = if (shutterAngle180Locked && caps.supportsManualSensor) {
            // 180-degree shutter rule: shutter = 1 / (2 * fps)
            (1_000_000_000L / (targetFps.coerceAtLeast(24) * 2L))
        } else null

        if (caps.supportsManualSensor && (state.isManualExposure || cinemaShutterNs != null)) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            val isoRange = caps.isoRange!!
            val expRange = caps.exposureTimeRangeNs!!
            val targetIso = (state.manualIso ?: lastAutoIso).coerceIn(isoRange.lower, isoRange.upper)
            val targetShutter = (cinemaShutterNs ?: state.manualShutterNs ?: lastAutoShutterNs)
                .coerceIn(expRange.lower, expRange.upper)
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, targetIso)
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, targetShutter)
            if (supportsFlash && activeFlashMode == FlashMode.TORCH) {
                builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
            } else {
                builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            }
        } else {
            val aeMode = when {
                !supportsFlash -> CaptureRequest.CONTROL_AE_MODE_ON
                activeFlashMode == FlashMode.AUTO -> CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH
                activeFlashMode == FlashMode.ON -> CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                else -> CaptureRequest.CONTROL_AE_MODE_ON
            }
            builder.set(CaptureRequest.CONTROL_AE_MODE, aeMode)
            if (supportsFlash && activeFlashMode == FlashMode.TORCH) {
                builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
            } else if (activeFlashMode == FlashMode.OFF) {
                builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
            }
            val clampedEv = state.evSteps.coerceIn(
                caps.aeCompensationRange.lower,
                caps.aeCompensationRange.upper
            )
            builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, clampedEv)
            builder.set(CaptureRequest.CONTROL_AE_LOCK, aeAfLocked)

            // v2.0 Night Post-RAW Sensitivity Boost: HAL digital gain applied AFTER on-sensor
            // noise reduction, paired with a matched negative EV compensation so midtones stay
            // metered. Shadows are amplified inside the ISP's higher-bit-depth pipeline instead
            // of after 8-bit JPEG quantization — the same low-light trick first-party night modes
            // use (exposure shift + post-RAW gain). Capped at 4x to protect highlight headroom.
            if (isStillCapture && postRawBoostActive && postRawBoostSettingEnabled) {
                caps.postRawSensitivityBoostRange?.let { boostRange ->
                    val boost = boostRange.upper.coerceAtMost(400)
                    if (boost > 100) {
                        builder.set(CaptureRequest.CONTROL_POST_RAW_SENSITIVITY_BOOST, boost)
                        val boostStops = kotlin.math.ln(boost / 100f) / kotlin.math.ln(2f)
                        val stepSize = caps.aeCompensationStep.coerceAtLeast(1f / 3f)
                        val compensateSteps = (boostStops / stepSize).roundToInt().coerceAtLeast(1)
                        val compensatedEv = (clampedEv - compensateSteps).coerceIn(
                            caps.aeCompensationRange.lower,
                            caps.aeCompensationRange.upper
                        )
                        builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, compensatedEv)
                    }
                }
            }
        }

        // FPS range preference for rock-steady 24fps / 30fps / 60fps cinema video
        if (videoStreamMode) {
            activeCharacteristics?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.let { ranges ->
                when {
                    targetFps >= 60 -> ranges.firstOrNull { it.lower == 60 && it.upper == 60 }
                        ?: ranges.firstOrNull { it.upper >= 60 }
                    targetFps == 24 -> ranges.firstOrNull { it.lower == 24 && it.upper == 24 }
                        ?: ranges.firstOrNull { it.lower <= 24 && it.upper >= 24 }
                    else -> ranges.firstOrNull { it.lower == 30 && it.upper == 30 }
                        ?: ranges.firstOrNull { it.lower in 15..24 && it.upper == 30 }
                }?.let { builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            }
        }

        // White Balance: Manual Kelvin vs Auto AWB
        val kelvin = state.manualWbKelvin
        if (kelvin != null) {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
            builder.set(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
            builder.set(CaptureRequest.COLOR_CORRECTION_GAINS, kelvinToRggbGains(kelvin))
            builder.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, IDENTITY_COLOR_TRANSFORM)
        } else {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
        }

        // Focus: Manual Focus vs Continuous AF (Video uses smooth CONTINUOUS_VIDEO AF!)
        val focusNorm = state.manualFocusNormalized
        if (caps.supportsManualFocus && focusNorm != null) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            val diopters = (focusNorm.coerceIn(0f, 1f)) * caps.minFocusDistanceDiopters
            builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
        } else if (caps.supportsManualFocus) {
            builder.set(
                CaptureRequest.CONTROL_AF_MODE,
                if (videoStreamMode) {
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO
                } else {
                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                }
            )
        }
    }

    private val previewCaptureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            val caps = activeCapabilities ?: return
            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: lastAutoIso
            val shutterNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: lastAutoShutterNs
            val focusDist = result.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: 0f
            result.get(CaptureResult.CONTROL_AF_STATE)?.let { lastAfState = it }
            result.get(CaptureResult.CONTROL_AE_STATE)?.let { lastAeState = it }

            if (!manualState.isManualExposure) {
                lastAutoIso = iso
                lastAutoShutterNs = shutterNs
            }

            val now = System.currentTimeMillis()
            if (now - lastFacePushMs >= 80L) {
                lastFacePushMs = now
                if (faceTrackingEnabled && caps.faceDetectMode != CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF) {
                    val faces = result.get(CaptureResult.STATISTICS_FACES)
                    if (!faces.isNullOrEmpty()) {
                        val active = caps.activeArraySize
                        val w = active.width().coerceAtLeast(1).toFloat()
                        val h = active.height().coerceAtLeast(1).toFloat()
                        val mapped = faces.take(4).mapNotNull { face ->
                            val b = face.bounds ?: return@mapNotNull null
                            val sx1 = ((b.left - active.left) / w).coerceIn(0f, 1f)
                            val sy1 = ((b.top - active.top) / h).coerceIn(0f, 1f)
                            val sx2 = ((b.right - active.left) / w).coerceIn(0f, 1f)
                            val sy2 = ((b.bottom - active.top) / h).coerceIn(0f, 1f)
                            // Map sensor rect into portrait viewfinder coordinates
                            val (vx1, vy1, vx2, vy2) = when (caps.sensorOrientation) {
                                90 -> listOf(1f - sy2, sx1, 1f - sy1, sx2)
                                270 -> if (caps.lensFacing == LensFacing.FRONT) {
                                    listOf(1f - sy2, 1f - sx2, 1f - sy1, 1f - sx1)
                                } else {
                                    listOf(sy1, 1f - sx2, sy2, 1f - sx1)
                                }
                                180 -> listOf(1f - sx2, 1f - sy2, 1f - sx1, 1f - sy1)
                                else -> listOf(sx1, sy1, sx2, sy2)
                            }
                            DetectedFaceBox(
                                left = minOf(vx1, vx2).coerceIn(0f, 1f),
                                top = minOf(vy1, vy2).coerceIn(0f, 1f),
                                right = maxOf(vx1, vx2).coerceIn(0f, 1f),
                                bottom = maxOf(vy1, vy2).coerceIn(0f, 1f)
                            )
                        }
                        onFacesDetected(mapped)
                    } else {
                        onFacesDetected(emptyList())
                    }
                }
            }

            if (now - lastTelemetryPushMs >= 100L) {
                lastTelemetryPushMs = now
                val effectiveFocal = (caps.focalLength35mmEq * activeZoomRatio).roundToInt().coerceAtLeast(12)
                val shakeWarning = !caps.supportsOis && shutterNs > 33_333_333L // slower than 1/30s
                onTelemetryUpdated(
                    LiveTelemetry(
                        iso = iso,
                        shutterNs = shutterNs,
                        aperture = caps.aperture,
                        focalLength35mm = effectiveFocal,
                        focusDistanceDiopters = focusDist,
                        shakeWarning = shakeWarning,
                        aeLocked = aeAfLocked
                    )
                )
            }
        }
    }

    private fun maybeFinalizeCapture() {
        val callback = pendingCaptureCallback ?: return
        val result = pendingCaptureResult ?: return
        if (expectingJpeg && pendingJpegBytes == null) return
        if (expectingRaw && pendingRawImage == null) return

        val caps = activeCapabilities
        val chars = activeCharacteristics
        val jpegBytes = pendingJpegBytes
        val rawImage = pendingRawImage

        var dngBytes: ByteArray? = null
        if (rawImage != null && chars != null) {
            try {
                ByteArrayOutputStream().use { out ->
                    DngCreator(chars, result).use { creator ->
                        creator.writeImage(out, rawImage)
                    }
                    dngBytes = out.toByteArray()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "DNG encoding failed: ${t.message}")
            } finally {
                rawImage.close()
                pendingRawImage = null
            }
        }

        val payload = CapturedFramePayload(
            jpegBytes = jpegBytes,
            dngBytes = dngBytes,
            jpegOrientation = pendingOrientation,
            isFrontCamera = caps?.lensFacing == LensFacing.FRONT,
            lensFocal35mm = ((caps?.focalLength35mmEq ?: 26) * activeZoomRatio).roundToInt(),
            aperture = caps?.aperture ?: 1.8f,
            iso = result.get(CaptureResult.SENSOR_SENSITIVITY),
            exposureTimeNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
        )

        pendingCaptureCallback = null
        pendingJpegBytes = null
        pendingCaptureResult = null
        callback(Result.success(payload))
    }

    private fun maybeFinalizeBurst() {
        if (pendingBurstCallback == null || pendingBurstTargetCount <= 0) return
        if (pendingBurstJpegs.size >= pendingBurstTargetCount && pendingBurstResults.isNotEmpty()) {
            finalizeOrFailBurst(timedOut = false)
        }
    }

    private fun finalizeOrFailBurst(timedOut: Boolean) {
        val cb = pendingBurstCallback ?: return
        pendingBurstTimeoutRunnable?.let { backgroundHandler?.removeCallbacks(it) }
        pendingBurstTimeoutRunnable = null

        val caps = activeCapabilities
        val jpegs = pendingBurstJpegs.toList()
        val results = pendingBurstResults.toList()
        pendingBurstTargetCount = 0
        pendingBurstJpegs.clear()
        pendingBurstResults.clear()
        pendingBurstCallback = null

        if (jpegs.isEmpty()) {
            cb(Result.failure(IllegalStateException(if (timedOut) "Burst capture timed out" else "No frames captured")))
            return
        }

        val payloads = jpegs.mapIndexed { idx, bytes ->
            val res = results.getOrNull(idx) ?: results.lastOrNull()
            CapturedFramePayload(
                jpegBytes = bytes,
                dngBytes = null,
                jpegOrientation = pendingOrientation,
                isFrontCamera = caps?.lensFacing == LensFacing.FRONT,
                lensFocal35mm = ((caps?.focalLength35mmEq ?: 26) * activeZoomRatio).roundToInt(),
                aperture = caps?.aperture ?: 1.8f,
                iso = res?.get(CaptureResult.SENSOR_SENSITIVITY),
                exposureTimeNs = res?.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            )
        }
        cb(Result.success(payloads))
    }

    private fun failPendingCapture(error: Throwable) {
        pendingRawImage?.close()
        pendingRawImage = null
        pendingJpegBytes = null
        pendingCaptureResult = null
        val cb = pendingCaptureCallback
        pendingCaptureCallback = null
        cb?.invoke(Result.failure(error))
    }

    private fun computeJpegOrientation(caps: CameraCapabilities): Int {
        return if (caps.lensFacing == LensFacing.FRONT) {
            (caps.sensorOrientation - deviceOrientationDegrees + 360) % 360
        } else {
            (caps.sensorOrientation + deviceOrientationDegrees) % 360
        }
    }

    private fun closeCameraInternal() {
        try {
            openCloseLock.acquire()
            pendingBurstTimeoutRunnable?.let { backgroundHandler?.removeCallbacks(it) }
            pendingBurstTimeoutRunnable = null
            pendingBurstCallback = null
            pendingBurstTargetCount = 0
            pendingBurstJpegs.clear()
            pendingBurstResults.clear()
            pendingCaptureCallback = null
            captureSession?.close()
            captureSession = null
            cameraDevice?.close()
            cameraDevice = null
            jpegImageReader?.close()
            jpegImageReader = null
            rawImageReader?.close()
            rawImageReader = null
            pendingRawImage?.close()
            pendingRawImage = null
            previewSurface?.release()
            previewSurface = null
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            openCloseLock.release()
        }
    }

    private fun startBackgroundThread() {
        if (backgroundThread != null) return
        backgroundThread = HandlerThread("NoktCameraThread").also { thread ->
            thread.start()
            backgroundHandler = Handler(thread.looper)
        }
    }

    private fun stopBackgroundThread() {
        backgroundThread?.quitSafely()
        try {
            backgroundThread?.join(500)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        backgroundThread = null
        backgroundHandler = null
    }

    companion object {
        private const val TAG = "NoktCamera2"

        private val IDENTITY_COLOR_TRANSFORM = ColorSpaceTransform(
            arrayOf(
                Rational(1, 1), Rational(0, 1), Rational(0, 1),
                Rational(0, 1), Rational(1, 1), Rational(0, 1),
                Rational(0, 1), Rational(0, 1), Rational(1, 1)
            )
        )

        /**
         * Converts target white balance temperature (2500K–8000K) into balanced RGGB channel gains.
         */
        fun kelvinToRggbGains(kelvin: Int): RggbChannelVector {
            val temp = kelvin.coerceIn(2000, 10000) / 100.0
            val r: Double
            val g: Double
            val b: Double

            if (temp <= 66.0) {
                r = 255.0
                g = (99.4708025861 * ln(temp) - 161.1195681661).coerceIn(1.0, 255.0)
                b = if (temp <= 19.0) {
                    1.0
                } else {
                    (138.5177312231 * ln(temp - 10.0) - 305.0447927307).coerceIn(1.0, 255.0)
                }
            } else {
                r = (329.698727446 * (temp - 60.0).pow(-0.1332047592)).coerceIn(1.0, 255.0)
                g = (288.1221695283 * (temp - 60.0).pow(-0.0755148492)).coerceIn(1.0, 255.0)
                b = 255.0
            }

            // Camera white balance compensation gains are inversely balanced relative to 5500K neutral
            val rGain = (r / g).toFloat().coerceIn(0.6f, 2.8f)
            val bGain = (b / g).toFloat().coerceIn(0.6f, 2.8f)
            // Higher Kelvin dial makes the image warmer (more red, less blue) like real pro cameras
            val warmFactor = ((kelvin - 5200f) / 3000f)
            val finalR = (1.55f + warmFactor * 0.55f + (1f - rGain) * 0.15f).coerceIn(0.8f, 2.6f)
            val finalB = (1.55f - warmFactor * 0.55f + (1f - bGain) * 0.15f).coerceIn(0.8f, 2.6f)
            return RggbChannelVector(finalR, 1.0f, 1.0f, finalB)
        }
    }
}
