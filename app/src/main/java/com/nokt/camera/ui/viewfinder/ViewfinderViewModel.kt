package com.nokt.camera.ui.viewfinder

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import com.nokt.camera.camera.AnamorphicLens
import com.nokt.camera.camera.Camera2Controller
import com.nokt.camera.camera.CameraCapabilities
import com.nokt.camera.camera.CameraDiagnostics
import com.nokt.camera.camera.CameraLensOption
import com.nokt.camera.camera.CameraUiExperience
import com.nokt.camera.camera.CaptureAspectRatio
import com.nokt.camera.camera.CaptureFormat
import com.nokt.camera.camera.DetectedFaceBox
import com.nokt.camera.camera.FlashMode
import com.nokt.camera.camera.GridOverlayMode
import com.nokt.camera.camera.HistogramMode
import com.nokt.camera.camera.HorizonLevelState
import com.nokt.camera.camera.LensConfiguration
import com.nokt.camera.camera.LensFacing
import com.nokt.camera.camera.LensRepository
import com.nokt.camera.camera.LiveTelemetry
import com.nokt.camera.camera.LongExposureDuration
import com.nokt.camera.camera.LongExposureStyle
import com.nokt.camera.camera.ManualControlState
import com.nokt.camera.camera.PhotoQualityTier
import com.nokt.camera.camera.PristineCapturePolicy
import com.nokt.camera.camera.ProOutputFormat
import com.nokt.camera.camera.QrFrameScanner
import com.nokt.camera.camera.QrScanResult
import com.nokt.camera.camera.RackFocusDuration
import com.nokt.camera.camera.ShutterSoundPlayer
import com.nokt.camera.camera.SpiritLevelSensor
import com.nokt.camera.camera.TimerMode
import com.nokt.camera.camera.VideoQualityPreset
import com.nokt.camera.frame.BitmapTransformUtils
import com.nokt.camera.frame.ExifMetadata
import com.nokt.camera.frame.ExifMetadataReader
import com.nokt.camera.frame.FrameTemplate
import com.nokt.camera.frame.OpticalFrameCompositor
import com.nokt.camera.gl.BuiltInLuts
import com.nokt.camera.gl.ComputationalCaptureMode
import com.nokt.camera.gl.ComputationalPhotoEngine
import com.nokt.camera.gl.CubeLut
import com.nokt.camera.gl.HistogramData
import com.nokt.camera.gl.LookParameters
import com.nokt.camera.gl.LutPreset
import com.nokt.camera.gl.OffscreenLutProcessor
import com.nokt.camera.gl.PortraitBokehProcessor
import com.nokt.camera.gl.ViewfinderRenderer
import com.nokt.camera.licensing.Entitlements
import com.nokt.camera.licensing.LicenseRepository
import com.nokt.camera.storage.CameraMemoryBank
import com.nokt.camera.storage.CustomLutStore
import com.nokt.camera.storage.ExportImageFormat
import com.nokt.camera.storage.FilmRecipe
import com.nokt.camera.storage.FilmRecipeStore
import com.nokt.camera.storage.LocationHelper
import com.nokt.camera.storage.MediaStoreSaver
import com.nokt.camera.storage.MemoryBankStore
import com.nokt.camera.storage.SettingsStore
import com.nokt.camera.storage.UserSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

data class ViewfinderUiState(
    val settings: UserSettings = UserSettings(),
    val entitlements: Entitlements = Entitlements.FREE,
    val presets: List<LutPreset> = BuiltInLuts.ALL,
    val recipes: List<FilmRecipe> = FilmRecipeStore.BUILT_IN_RECIPES,
    val memoryBanks: Map<Int, CameraMemoryBank> = emptyMap(),
    val activeMemoryBankSlot: Int? = null,
    val lensConfig: LensConfiguration? = null,
    val activeLens: CameraLensOption? = null,
    val activeCapabilities: CameraCapabilities? = null,
    val currentZoomRatio: Float = 1.0f,
    val zoomCaliberExpanded: Boolean = false,
    val flashMode: FlashMode = FlashMode.OFF,
    val frontScreenFlashActive: Boolean = false,
    val timerMode: TimerMode = TimerMode.OFF,
    val timerCountdownSec: Int = 0,
    val isRecordingVideo: Boolean = false,
    val isRecordingPaused: Boolean = false,
    val isTimelapseRecording: Boolean = false,
    val isSlowMoRecording: Boolean = false,
    val recordingElapsedSec: Int = 0,
    val audioLevel: Float = 0f,
    val isLongExposureRunning: Boolean = false,
    val longExposureProgress: Float = 0f,
    val isNightCapturing: Boolean = false,
    val rackFocusA: Float? = null,
    val rackFocusB: Float? = null,
    val rackFocusDuration: RackFocusDuration = RackFocusDuration.MEDIUM,
    val isPullingRackFocus: Boolean = false,
    val detectedFaces: List<DetectedFaceBox> = emptyList(),
    val detectedQr: QrScanResult? = null,
    val aeAfLocked: Boolean = false,
    val splitComparePosition: Float = 0f, // 0f = off, 0.5f = active split screen
    val horizonLevel: HorizonLevelState = HorizonLevelState(),
    val manualState: ManualControlState = ManualControlState(),
    val telemetry: LiveTelemetry = LiveTelemetry(),
    val histogram: HistogramData = HistogramData(),
    val isCapturing: Boolean = false,
    val shutterBlinkVisible: Boolean = false,
    val lensSwitchVeilVisible: Boolean = false,
    val focusReticle: FocusReticleState? = null,
    val lastShot: LastCapturedShot? = null,
    val cameraError: String? = null
)

sealed interface ViewfinderEvent {
    data class ShowMessage(val text: String) : ViewfinderEvent
    data class RequestProUnlock(val featureName: String) : ViewfinderEvent
    data object TimerTickHaptic : ViewfinderEvent
}

class ViewfinderViewModel(
    private val context: Context,
    private val lensRepository: LensRepository,
    private val cameraDiagnostics: CameraDiagnostics,
    private val customLutStore: CustomLutStore,
    private val filmRecipeStore: FilmRecipeStore,
    private val memoryBankStore: MemoryBankStore,
    private val settingsStore: SettingsStore,
    private val licenseRepository: LicenseRepository,
    private val offscreenLutProcessor: OffscreenLutProcessor,
    private val computationalPhotoEngine: ComputationalPhotoEngine,
    private val portraitBokehProcessor: PortraitBokehProcessor,
    private val qrFrameScanner: QrFrameScanner,
    private val mediaStoreSaver: MediaStoreSaver
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _uiState = MutableStateFlow(ViewfinderUiState())
    val uiState: StateFlow<ViewfinderUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<ViewfinderEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<ViewfinderEvent> = _events.asSharedFlow()

    private var activeSurfaceTexture: SurfaceTexture? = null
    private var loadedCubeLut: CubeLut = CubeLut.identity()
    private var isCameraActive = false

    private var zoomAnimJob: Job? = null
    private var timerJob: Job? = null
    private var recordingClockJob: Job? = null
    private var longExpJob: Job? = null
    private var rackFocusJob: Job? = null
    private var qrDismissJob: Job? = null
    private var qrScanInFlight = false
    private var activeTempVideoFile: File? = null

    private val shutterSoundPlayer = ShutterSoundPlayer()

    private val spiritLevelSensor = SpiritLevelSensor(context) { levelState ->
        _uiState.update { it.copy(horizonLevel = levelState) }
    }

    val renderer: ViewfinderRenderer = ViewfinderRenderer(
        onSurfaceTextureReady = { st ->
            activeSurfaceTexture = st
            scope.launch {
                if (isCameraActive) startCameraSession()
            }
        },
        onHistogramUpdated = { hist ->
            _uiState.update { it.copy(histogram = hist) }
        },
        onGpuInfoReady = { gpuInfo ->
            cameraDiagnostics.recordLiveGpuInfo(gpuInfo)
        },
        onQrFrameSampled = { qrBmp ->
            handleQrFrameSample(qrBmp)
        }
    )

    private val cameraController: Camera2Controller = Camera2Controller(
        context = context,
        onCapabilitiesChanged = { caps ->
            val previewSize = cameraController.getActivePreviewSize() ?: caps.optimalPreviewSize
            renderer.updateStreamGeometry(
                width = previewSize.width,
                height = previewSize.height,
                frontCamera = caps.lensFacing == LensFacing.FRONT
            )
            renderer.markAwaitingNewLensFrame()
            _uiState.update { state ->
                val adjustedManual = state.manualState.copy(
                    manualIso = if (caps.supportsManualSensor) state.manualState.manualIso else null,
                    manualShutterNs = if (caps.supportsManualSensor) state.manualState.manualShutterNs else null,
                    manualFocusNormalized = if (caps.supportsManualFocus) state.manualState.manualFocusNormalized else null
                )
                val clampedZoom = state.currentZoomRatio.coerceIn(
                    caps.zoomRatioRange.start,
                    caps.zoomRatioRange.endInclusive
                )
                state.copy(
                    activeCapabilities = caps,
                    manualState = adjustedManual,
                    currentZoomRatio = clampedZoom,
                    flashMode = if (caps.hasFlash || caps.lensFacing == LensFacing.FRONT) state.flashMode else FlashMode.OFF,
                    cameraError = null
                )
            }
            pushLookParametersToRenderer()
        },
        onTelemetryUpdated = { telemetry ->
            _uiState.update { it.copy(telemetry = telemetry) }
        },
        onFacesDetected = { faces ->
            _uiState.update { it.copy(detectedFaces = faces) }
        },
        onAuxiliaryLensRejected = { failedId, _ ->
            handleAuxiliaryLensRejected(failedId)
        },
        onError = { message ->
            _uiState.update { it.copy(cameraError = message) }
        }
    )

    init {
        val config = lensRepository.loadConfiguration()
        val defaultLens = config.rearPills.firstOrNull { it.label == "1×" }
            ?: config.rearPills.firstOrNull()
            ?: config.frontLens
        _uiState.update {
            it.copy(
                lensConfig = config,
                activeLens = defaultLens,
                currentZoomRatio = defaultLens?.zoomRatio ?: 1.0f
            )
        }

        // Pre-load the latest photo thumbnail from DCIM/Reticle so the gallery well is live on launch
        loadLatestGalleryThumbnail()

        // Collect Custom Memory Banks (C1 / C2 / C3)
        scope.launch {
            memoryBankStore.banksFlow.collect { banks ->
                _uiState.update { it.copy(memoryBanks = banks) }
            }
        }

        // Collect live audio VU meter from video recorder
        scope.launch {
            renderer.videoRecorder.audioLevel.collect { level ->
                _uiState.update { it.copy(audioLevel = level) }
            }
        }

        var healedStickyAspect = false
        scope.launch {
            combine(
                settingsStore.settingsFlow,
                licenseRepository.entitlements,
                customLutStore.presets,
                filmRecipeStore.recipesFlow
            ) { settings, entitlements, presets, recipes ->
                Quad(settings, entitlements, presets, recipes)
            }.collect { (settings, entitlements, presets, recipes) ->
                if (!healedStickyAspect) {
                    healedStickyAspect = true
                    // Auto-heal sticky XPAN/1:1 aspect ratio left behind by earlier grid cycling bug
                    val stuckXpan = settings.captureAspectRatio == CaptureAspectRatio.XPAN_65_24 &&
                        settings.gridMode != GridOverlayMode.XPAN_65_24
                    val stuckSquare = settings.captureAspectRatio == CaptureAspectRatio.SQUARE_1_1 &&
                        settings.gridMode != GridOverlayMode.SQUARE_1_1
                    if (stuckXpan || stuckSquare) {
                        settingsStore.updateCaptureAspectRatio(CaptureAspectRatio.NATIVE_4_3)
                    }
                }
                val safePreset = presets.firstOrNull { it.id == settings.selectedLutId }
                    ?.takeIf { !it.isPro || entitlements.canUseAllLuts }
                    ?: BuiltInLuts.ALL.first { it.id == "nokt_authentic" }

                val safeFormat = if (settings.captureFormat.requiresPro && !entitlements.canCaptureRaw) {
                    CaptureFormat.JPEG
                } else settings.captureFormat

                val safePeaking = settings.focusPeakingEnabled && entitlements.canUseFocusPeaking
                val safeFalseColor = settings.falseColorEnabled && entitlements.canUseFalseColor
                val safeAnamorphic = if (entitlements.canUseAnamorphic) settings.anamorphicLens else AnamorphicLens.OFF
                val safeLogVideo = settings.logVideoProfileEnabled && entitlements.canUseLogVideo
                val safeHistogram = if (settings.histogramMode == HistogramMode.WAVEFORM && !entitlements.canUseWaveformScope) {
                    HistogramMode.LUMA
                } else settings.histogramMode
                val safeFrame = if (settings.captureFrameTemplate.isPro && !entitlements.canUseAllFrames) {
                    FrameTemplate.CLASSIC_WHITE
                } else settings.captureFrameTemplate

                val normalizedSettings = settings.copy(
                    selectedLutId = safePreset.id,
                    captureFormat = safeFormat,
                    focusPeakingEnabled = safePeaking,
                    falseColorEnabled = safeFalseColor,
                    anamorphicLens = safeAnamorphic,
                    logVideoProfileEnabled = safeLogVideo,
                    histogramMode = safeHistogram,
                    captureFrameTemplate = safeFrame
                )

                val lutChanged = loadedCubeLut.id != safePreset.id
                _uiState.update {
                    it.copy(
                        settings = normalizedSettings,
                        entitlements = entitlements,
                        presets = presets,
                        recipes = recipes
                    )
                }

                renderer.setHistogramEnabled(normalizedSettings.showHistogram)
                renderer.setMirrorFrontCamera(normalizedSettings.mirrorFrontCamera)
                renderer.setAnamorphicFactor(normalizedSettings.anamorphicLens.factor)
                renderer.setQrScanEnabled(normalizedSettings.qrScannerEnabled)
                cameraController.setCaptureFormat(normalizedSettings.captureFormat)
                cameraController.setPhotoQualityTier(normalizedSettings.photoQualityTier)
                cameraController.setJpegQualityPreset(normalizedSettings.jpegQualityPreset.quality)
                cameraController.setUltraHdrStillCapture(normalizedSettings.ultraHdrEnabled)
                cameraController.setPostRawBoostEnabled(normalizedSettings.postRawBoostEnabled)
                cameraController.setDistortionCorrection(normalizedSettings.distortionCorrectionEnabled)
                cameraController.setVideoStabilization(normalizedSettings.videoStabilizationEnabled)
                cameraController.setFaceTrackingEnabled(normalizedSettings.faceTrackingEnabled)
                pushLookParametersToRenderer()

                if (lutChanged) {
                    loadAndUploadLut(safePreset)
                }
            }
        }
    }

    fun onResumeCamera() {
        isCameraActive = true
        spiritLevelSensor.start()
        if (activeSurfaceTexture != null) startCameraSession()
    }

    fun onPauseCamera() {
        isCameraActive = false
        timerJob?.cancel()
        zoomAnimJob?.cancel()
        longExpJob?.cancel()
        rackFocusJob?.cancel()
        renderer.cancelLongExposure()
        _uiState.update { it.copy(isLongExposureRunning = false, longExposureProgress = 0f, isPullingRackFocus = false) }
        spiritLevelSensor.stop()
        if (_uiState.value.isRecordingVideo) stopVideoRecording()
        cameraController.stop()
    }

    fun retryCamera() {
        _uiState.update { it.copy(cameraError = null) }
        if (activeSurfaceTexture != null) startCameraSession()
    }

    fun setDeviceOrientation(degrees: Int) {
        cameraController.setDeviceOrientationDegrees(degrees)
    }

    fun selectLens(lens: CameraLensOption) {
        val current = _uiState.value.activeLens
        val caps = _uiState.value.activeCapabilities
        zoomAnimJob?.cancel()

        if (current != null &&
            current.cameraId == lens.cameraId &&
            current.physicalCameraId == lens.physicalCameraId &&
            caps != null
        ) {
            val startZ = _uiState.value.currentZoomRatio.coerceAtLeast(0.5f)
            val targetZ = lens.zoomRatio.coerceIn(caps.zoomRatioRange.start, caps.zoomRatioRange.endInclusive).coerceAtLeast(0.5f)
            _uiState.update { it.copy(activeLens = lens, cameraError = null) }

            if (kotlin.math.abs(targetZ - startZ) < 0.005f) {
                _uiState.update { it.copy(currentZoomRatio = targetZ) }
                cameraController.setZoomRatio(targetZ)
                return
            }

            // Wall-clock 120Hz logarithmic optical zoom interpolation (perceptually uniform magnification speed!)
            zoomAnimJob = scope.launch {
                val logStart = ln(startZ.toDouble())
                val logTarget = ln(targetZ.toDouble())
                val logDist = kotlin.math.abs(logTarget - logStart)
                val durationMs = (240.0 + logDist * 110.0).coerceIn(240.0, 380.0).toLong()
                val startMs = SystemClock.uptimeMillis()

                while (true) {
                    val elapsed = (SystemClock.uptimeMillis() - startMs).coerceAtLeast(0L)
                    val t = (elapsed.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    // Silky ColorOS 17 Living Flow quartic ease-out curve
                    val eased = 1f - (1f - t).pow(4)
                    val z = exp(logStart + (logTarget - logStart) * eased).toFloat()
                    _uiState.update { it.copy(currentZoomRatio = z) }
                    cameraController.setZoomRatio(z)
                    if (t >= 1f) break
                    delay(8L) // 120Hz frame cadence (coalesced cleanly in Camera2Controller)
                }
            }
        } else {
            val zoomingIn = (current == null) || (lens.displayZoomFactor >= current.displayZoomFactor)
            _uiState.update {
                it.copy(
                    activeLens = lens,
                    currentZoomRatio = lens.zoomRatio,
                    zoomCaliberExpanded = false,
                    aeAfLocked = false,
                    lensSwitchVeilVisible = true,
                    cameraError = null
                )
            }
            renderer.beginLensSwitchTransition(zoomingIn = zoomingIn) {
                scope.launch {
                    _uiState.update { it.copy(lensSwitchVeilVisible = false) }
                }
            }
            // Safety fallback in case device HAL takes longer than expected
            scope.launch {
                delay(420L)
                _uiState.update { it.copy(lensSwitchVeilVisible = false) }
            }
            cameraController.setAeAfLocked(false)
            cameraController.switchLens(lens)
        }
    }

    fun setContinuousZoom(zoomRatio: Float) {
        val caps = _uiState.value.activeCapabilities ?: return
        zoomAnimJob?.cancel()
        val maxSupported = caps.zoomRatioRange.endInclusive.coerceAtMost(12f)
        val clamped = zoomRatio.coerceIn(caps.zoomRatioRange.start, maxSupported)
        _uiState.update { it.copy(currentZoomRatio = clamped) }
        cameraController.setZoomRatio(clamped)
    }

    fun setZoomCaliberExpanded(expanded: Boolean) {
        _uiState.update { it.copy(zoomCaliberExpanded = expanded) }
    }

    private fun handleAuxiliaryLensRejected(failedId: String) {
        scope.launch {
            val state = _uiState.value
            val config = state.lensConfig ?: return@launch
            val failedLens = state.activeLens?.takeIf {
                it.cameraId == failedId || it.physicalCameraId == failedId
            }
            val mainLens = config.rearPills.firstOrNull { it.id == "rear_main" }
                ?: config.rearPills.firstOrNull { it.cameraId == config.primaryRearId }
                ?: return@launch

            val primaryCaps = config.capabilitiesById[config.primaryRearId]
            val maxPrimaryZoom = primaryCaps?.zoomRatioRange?.endInclusive ?: 1f

            // If a discrete Telephoto lens was blocked by OEM SYSTEM_CAMERA policy, seamlessly upgrade the pill
            // to high-res digital zoom on the main sensor so 2×/3× still works!
            if (failedLens != null && failedLens.displayZoomFactor >= 1.5f && maxPrimaryZoom >= failedLens.displayZoomFactor) {
                val digitalFallback = failedLens.copy(
                    cameraId = config.primaryRearId,
                    physicalCameraId = null,
                    zoomRatio = failedLens.displayZoomFactor.coerceIn(1f, maxPrimaryZoom),
                    isOpticalLens = false
                )
                val updatedPills = config.rearPills.map { if (it.id == failedLens.id) digitalFallback else it }
                _uiState.update {
                    it.copy(
                        lensConfig = config.copy(rearPills = updatedPills),
                        activeLens = digitalFallback,
                        currentZoomRatio = digitalFallback.zoomRatio,
                        lensSwitchVeilVisible = false,
                        cameraError = null
                    )
                }
                cameraController.setZoomRatio(digitalFallback.zoomRatio)
                _events.tryEmit(ViewfinderEvent.ShowMessage("${digitalFallback.label} main-sensor zoom (OEM locks direct tele)"))
            } else {
                // Ultrawide or other auxiliary sensor blocked by OEM SYSTEM_CAMERA policy: cleanly revert to 1×
                _uiState.update {
                    it.copy(
                        activeLens = mainLens,
                        currentZoomRatio = mainLens.zoomRatio,
                        lensSwitchVeilVisible = false,
                        cameraError = null
                    )
                }
                val label = failedLens?.label ?: "Auxiliary lens"
                _events.tryEmit(ViewfinderEvent.ShowMessage("$label restricted by device OEM for 3rd-party apps"))
            }
        }
    }

    fun toggleFrontRearCamera() {
        if (_uiState.value.isRecordingVideo) return
        val config = _uiState.value.lensConfig ?: return
        val current = _uiState.value.activeLens ?: return
        val target = if (current.isFront) {
            config.rearPills.firstOrNull { it.label == "1×" } ?: config.rearPills.firstOrNull()
        } else config.frontLens ?: return
        target?.let { selectLens(it) }
    }

    fun cyclePhotoFlashMode() {
        val isFront = _uiState.value.activeLens?.isFront == true
        if (_uiState.value.activeCapabilities?.hasFlash != true && !isFront) return
        val next = when (_uiState.value.flashMode) {
            FlashMode.OFF -> FlashMode.AUTO
            FlashMode.AUTO -> FlashMode.ON
            FlashMode.ON, FlashMode.TORCH -> FlashMode.OFF
        }
        _uiState.update { it.copy(flashMode = next) }
        if (!isFront) cameraController.setFlashMode(next)
        if (isFront) {
            _events.tryEmit(ViewfinderEvent.ShowMessage("Screen Flash: ${next.label}"))
        }
    }

    fun setUiExperience(experience: CameraUiExperience) {
        if (_uiState.value.settings.uiExperience == experience) return
        scope.launch { settingsStore.updateUiExperience(experience) }
        if (experience == CameraUiExperience.SIMPLE) {
            // Clean reset of pro manual overrides when entering Simple iPhone-like mode
            updateManualState(ManualControlState())
            _uiState.update { it.copy(splitComparePosition = 0f) }
        }
        _events.tryEmit(
            ViewfinderEvent.ShowMessage(
                if (experience == CameraUiExperience.SIMPLE) "Simple Mode — Clean Everyday Camera"
                else "Pro Mode — Full Studio Controls"
            )
        )
    }

    fun setPortraitAperture(fStop: Float) {
        scope.launch { settingsStore.updatePortraitAperture(fStop) }
    }

    fun cycleAnamorphicLens() {
        if (!_uiState.value.entitlements.canUseAnamorphic) {
            _events.tryEmit(ViewfinderEvent.RequestProUnlock("Anamorphic Lens De-Squeeze"))
            return
        }
        val all = AnamorphicLens.entries
        val next = all[(_uiState.value.settings.anamorphicLens.ordinal + 1) % all.size]
        scope.launch { settingsStore.updateAnamorphicLens(next) }
        _events.tryEmit(ViewfinderEvent.ShowMessage("Anamorphic De-Squeeze: ${next.label}"))
    }

    fun toggleLogVideoProfile() {
        if (!_uiState.value.entitlements.canUseLogVideo) {
            _events.tryEmit(ViewfinderEvent.RequestProUnlock("Flat Log Cinema Video"))
            return
        }
        val next = !_uiState.value.settings.logVideoProfileEnabled
        scope.launch { settingsStore.updateLogVideoProfile(next) }
        _events.tryEmit(
            ViewfinderEvent.ShowMessage(
                if (next) "Flat Log Video: ON (Viewfinder = Monitoring LUT)" else "Flat Log Video: OFF"
            )
        )
    }

    fun setLongExposureStyle(style: LongExposureStyle) {
        scope.launch { settingsStore.updateLongExposureStyle(style) }
    }

    fun setLongExposureDuration(duration: LongExposureDuration) {
        scope.launch { settingsStore.updateLongExposureDuration(duration) }
    }

    fun dismissQrBanner() {
        _uiState.update { it.copy(detectedQr = null) }
    }

    // --- Cinema A -> B Rack Focus Pull (Pro Video) ---
    fun setRackFocusPointA() {
        if (!_uiState.value.entitlements.canUseRackFocus) {
            _events.tryEmit(ViewfinderEvent.RequestProUnlock("Cinema A→B Rack Focus"))
            return
        }
        val cur = _uiState.value.manualState.manualFocusNormalized ?: 0.25f
        _uiState.update { it.copy(rackFocusA = cur) }
        updateManualState(_uiState.value.manualState.copy(manualFocusNormalized = cur))
        _events.tryEmit(ViewfinderEvent.ShowMessage("Focus Point A Locked"))
    }

    fun setRackFocusPointB() {
        if (!_uiState.value.entitlements.canUseRackFocus) {
            _events.tryEmit(ViewfinderEvent.RequestProUnlock("Cinema A→B Rack Focus"))
            return
        }
        val cur = _uiState.value.manualState.manualFocusNormalized ?: 0.80f
        _uiState.update { it.copy(rackFocusB = cur) }
        updateManualState(_uiState.value.manualState.copy(manualFocusNormalized = cur))
        _events.tryEmit(ViewfinderEvent.ShowMessage("Focus Point B Locked"))
    }

    fun cycleRackFocusDuration() {
        val all = RackFocusDuration.entries
        _uiState.update {
            it.copy(rackFocusDuration = all[(it.rackFocusDuration.ordinal + 1) % all.size])
        }
    }

    fun pullRackFocus(toPointB: Boolean) {
        if (!_uiState.value.entitlements.canUseRackFocus) {
            _events.tryEmit(ViewfinderEvent.RequestProUnlock("Cinema A→B Rack Focus"))
            return
        }
        val a = _uiState.value.rackFocusA
        val b = _uiState.value.rackFocusB
        if (a == null || b == null) {
            _events.tryEmit(ViewfinderEvent.ShowMessage("Set both Focus Point A and B first"))
            return
        }
        val start = _uiState.value.manualState.manualFocusNormalized ?: if (toPointB) a else b
        val target = if (toPointB) b else a
        val durMs = _uiState.value.rackFocusDuration.durationMs
        rackFocusJob?.cancel()
        rackFocusJob = scope.launch {
            _uiState.update { it.copy(isPullingRackFocus = true) }
            val steps = (durMs / 25L).toInt().coerceIn(20, 240)
            for (i in 1..steps) {
                val t = i.toFloat() / steps.toFloat()
                // Smooth cinema ease-in-out cubic curve
                val eased = if (t < 0.5f) 4f * t * t * t else 1f - (-2f * t + 2f).pow(3) / 2f
                val focusVal = (start + (target - start) * eased).coerceIn(0f, 1f)
                updateManualState(_uiState.value.manualState.copy(manualFocusNormalized = focusVal))
                delay(25L)
            }
            _uiState.update { it.copy(isPullingRackFocus = false) }
        }
    }

    // --- Custom Camera Memory Banks (C1 / C2 / C3 — Pro) ---
    fun saveCurrentToMemoryBank(slot: Int) {
        if (!_uiState.value.entitlements.canUseMemoryBanks) {
            _events.tryEmit(ViewfinderEvent.RequestProUnlock("Custom C1–C3 Memory Banks"))
            return
        }
        val s = _uiState.value.settings
        val m = _uiState.value.manualState
        scope.launch {
            memoryBankStore.saveBank(
                CameraMemoryBank(
                    slot = slot,
                    label = "C$slot",
                    lutId = s.selectedLutId,
                    lutIntensity = s.lutIntensity,
                    grainAmount = s.grainAmount,
                    halationAmount = s.halationAmount,
                    vignetteAmount = s.vignetteAmount,
                    captureAspectRatioName = s.captureAspectRatio.name,
                    photoQualityTierName = s.photoQualityTier.name,
                    autoFrame = s.autoApplyFrameOnCapture,
                    frameTemplateName = s.captureFrameTemplate.name,
                    evSteps = m.evSteps,
                    manualIso = m.manualIso,
                    manualShutterNs = m.manualShutterNs,
                    manualWbKelvin = m.manualWbKelvin,
                    anamorphicName = s.anamorphicLens.name
                )
            )
            _uiState.update { it.copy(activeMemoryBankSlot = slot) }
            _events.tryEmit(ViewfinderEvent.ShowMessage("Saved setup to C$slot"))
        }
    }

    fun recallMemoryBank(slot: Int) {
        if (!_uiState.value.entitlements.canUseMemoryBanks) {
            _events.tryEmit(ViewfinderEvent.RequestProUnlock("Custom C1–C3 Memory Banks"))
            return
        }
        val bank = _uiState.value.memoryBanks[slot]
        if (bank == null) {
            saveCurrentToMemoryBank(slot)
            return
        }
        scope.launch {
            settingsStore.updateSelectedLut(bank.lutId)
            settingsStore.updateLutIntensity(bank.lutIntensity)
            settingsStore.updateGrain(bank.grainAmount)
            settingsStore.updateHalation(bank.halationAmount)
            settingsStore.updateVignette(bank.vignetteAmount)
            runCatching { CaptureAspectRatio.valueOf(bank.captureAspectRatioName) }
                .onSuccess { settingsStore.updateCaptureAspectRatio(it) }
            runCatching { PhotoQualityTier.valueOf(bank.photoQualityTierName) }
                .onSuccess { settingsStore.updatePhotoQualityTier(it) }
            settingsStore.updateAutoApplyFrame(bank.autoFrame)
            runCatching { FrameTemplate.valueOf(bank.frameTemplateName) }
                .onSuccess { settingsStore.updateCaptureFrameTemplate(it) }
            runCatching { AnamorphicLens.valueOf(bank.anamorphicName) }
                .onSuccess { settingsStore.updateAnamorphicLens(it) }
            updateManualState(
                ManualControlState(
                    evSteps = bank.evSteps,
                    manualIso = bank.manualIso,
                    manualShutterNs = bank.manualShutterNs,
                    manualWbKelvin = bank.manualWbKelvin
                )
            )
            _uiState.update { it.copy(activeMemoryBankSlot = slot) }
            _events.tryEmit(ViewfinderEvent.ShowMessage("Recalled Memory Bank C$slot"))
        }
    }

    private fun handleQrFrameSample(frame: Bitmap) {
        if (qrScanInFlight || !_uiState.value.settings.qrScannerEnabled || _uiState.value.isRecordingVideo) {
            if (!frame.isRecycled) frame.recycle()
            return
        }
        qrScanInFlight = true
        scope.launch(Dispatchers.Default) {
            try {
                val scanned = qrFrameScanner.scanBitmap(frame)
                if (scanned != null) {
                    _uiState.update { it.copy(detectedQr = scanned) }
                    qrDismissJob?.cancel()
                    qrDismissJob = scope.launch {
                        delay(4500L)
                        _uiState.update { it.copy(detectedQr = null) }
                    }
                }
            } finally {
                if (!frame.isRecycled) frame.recycle()
                qrScanInFlight = false
            }
        }
    }

    fun toggleVideoTorch() {
        if (_uiState.value.activeCapabilities?.hasFlash != true) return
        val next = if (_uiState.value.flashMode == FlashMode.TORCH) FlashMode.OFF else FlashMode.TORCH
        _uiState.update { it.copy(flashMode = next) }
        cameraController.setFlashMode(next)
    }

    fun setHistogramActivelyShown(visible: Boolean) {
        renderer.setHistogramEnabled(visible && _uiState.value.settings.showHistogram)
    }

    fun onEnterVideoMode() {
        val s = _uiState.value.settings
        val resolvedQuality = resolveSupportedVideoQuality(s.videoQuality)
        cameraController.setShutterAngle180Lock(s.shutterAngle180Lock, resolvedQuality.fps)
        cameraController.setVideoStreamMode(
            enabled = true,
            targetLongEdge = resolvedQuality.height,
            targetShortEdge = resolvedQuality.width
        )
    }

    fun resetTorchIfLeavingVideo() {
        if (_uiState.value.flashMode == FlashMode.TORCH) {
            _uiState.update { it.copy(flashMode = FlashMode.OFF) }
            cameraController.setFlashMode(FlashMode.OFF)
        }
        cameraController.setShutterAngle180Lock(false, 30)
        cameraController.setVideoStreamMode(false)
    }

    fun cycleTimerMode() {
        val all = TimerMode.entries
        _uiState.update { it.copy(timerMode = all[(it.timerMode.ordinal + 1) % all.size]) }
    }

    fun cycleVideoQuality() {
        if (_uiState.value.isRecordingVideo) return
        val supported = getSupportedVideoQualityPresets()
        val cur = resolveSupportedVideoQuality(_uiState.value.settings.videoQuality)
        val curIdx = supported.indexOf(cur).coerceAtLeast(0)
        val next = supported[(curIdx + 1) % supported.size]
        scope.launch { settingsStore.updateVideoQuality(next) }
        cameraController.setShutterAngle180Lock(_uiState.value.settings.shutterAngle180Lock, next.fps)
        cameraController.setVideoStreamMode(
            enabled = true,
            targetLongEdge = next.height,
            targetShortEdge = next.width
        )
        _events.tryEmit(ViewfinderEvent.ShowMessage("Video Quality: ${next.label}"))
    }

    private fun getSupportedVideoQualityPresets(): List<VideoQualityPreset> {
        val probedIds = _uiState.value.activeCapabilities?.supportedVideoProfiles?.map { it.id }?.toSet().orEmpty()
        val matched = VideoQualityPreset.entries.filter { it.profileId in probedIds }
        return if (matched.isNotEmpty()) matched else listOf(VideoQualityPreset.FHD_30)
    }

    private fun resolveSupportedVideoQuality(desired: VideoQualityPreset): VideoQualityPreset {
        val supported = getSupportedVideoQualityPresets()
        return if (desired in supported) desired else supported.last()
    }

    fun cycleHistogramMode() {
        val canWave = _uiState.value.entitlements.canUseWaveformScope
        val next = when (_uiState.value.settings.histogramMode) {
            HistogramMode.LUMA -> HistogramMode.RGB
            HistogramMode.RGB -> if (canWave) HistogramMode.WAVEFORM else HistogramMode.LUMA
            HistogramMode.WAVEFORM -> HistogramMode.LUMA
            HistogramMode.OFF -> HistogramMode.LUMA
        }
        scope.launch { settingsStore.updateHistogramMode(next) }
    }

    fun toggleSplitCompare() {
        _uiState.update {
            it.copy(splitComparePosition = if (it.splitComparePosition > 0.01f) 0f else 0.5f)
        }
        pushLookParametersToRenderer()
    }

    fun setSplitComparePosition(pos: Float) {
        _uiState.update { it.copy(splitComparePosition = pos.coerceIn(0.05f, 0.95f)) }
        pushLookParametersToRenderer()
    }

    fun toggleZebra() {
        val next = !_uiState.value.settings.zebraEnabled
        scope.launch { settingsStore.updateZebra(next) }
    }

    fun toggleFalseColor() {
        if (!_uiState.value.entitlements.isPro) {
            _events.tryEmit(ViewfinderEvent.RequestProUnlock("False Color IRE Assist"))
            return
        }
        val next = !_uiState.value.settings.falseColorEnabled
        scope.launch { settingsStore.updateFalseColor(next) }
    }

    fun updateManualState(newState: ManualControlState) {
        _uiState.update { it.copy(manualState = newState) }
        cameraController.updateManualControls(newState)
    }

    fun adjustEvByDelta(stepDelta: Int) {
        val caps = _uiState.value.activeCapabilities ?: return
        val current = _uiState.value.manualState
        if (current.isManualExposure) return
        val next = (current.evSteps + stepDelta).coerceIn(caps.aeCompensationRange.lower, caps.aeCompensationRange.upper)
        if (next != current.evSteps) {
            updateManualState(current.copy(evSteps = next))
            val label = String.format(Locale.US, "%+.1f EV", next * caps.aeCompensationStep)
            val maxAbs = maxOf(kotlin.math.abs(caps.aeCompensationRange.lower), kotlin.math.abs(caps.aeCompensationRange.upper)).coerceAtLeast(1)
            val normEv = (next.toFloat() / maxAbs.toFloat()).coerceIn(-1f, 1f)
            _uiState.update { state ->
                state.focusReticle?.let { ret ->
                    state.copy(focusReticle = ret.copy(evOffsetLabel = label, evNormalized = normEv))
                } ?: state
            }
        }
    }

    fun onTapToFocus(xPx: Float, yPx: Float, viewWidth: Float, viewHeight: Float) {
        if (viewWidth <= 0f || viewHeight <= 0f) return
        if (_uiState.value.aeAfLocked) {
            _uiState.update { it.copy(aeAfLocked = false) }
            cameraController.setAeAfLocked(false)
        }
        cameraController.triggerTapToFocus((xPx / viewWidth).coerceIn(0f, 1f), (yPx / viewHeight).coerceIn(0f, 1f))
        val triggerId = System.nanoTime()
        _uiState.update { it.copy(focusReticle = FocusReticleState(xPx, yPx, triggerId, isLocked = false)) }
        scope.launch {
            delay(2000)
            _uiState.update { s ->
                if (s.focusReticle?.triggerId == triggerId && !s.aeAfLocked) s.copy(focusReticle = null) else s
            }
        }
    }

    fun onLongPressAeAfLock(xPx: Float, yPx: Float, viewWidth: Float, viewHeight: Float) {
        if (viewWidth <= 0f || viewHeight <= 0f) return
        cameraController.triggerTapToFocus((xPx / viewWidth).coerceIn(0f, 1f), (yPx / viewHeight).coerceIn(0f, 1f))
        cameraController.setAeAfLocked(true)
        val triggerId = System.nanoTime()
        _uiState.update {
            it.copy(aeAfLocked = true, focusReticle = FocusReticleState(xPx, yPx, triggerId, isLocked = true))
        }
        _events.tryEmit(ViewfinderEvent.ShowMessage("AE/AF Locked — tap to unlock"))
    }

    fun selectLut(preset: LutPreset) {
        if (preset.isPro && !_uiState.value.entitlements.canUseAllLuts) {
            _events.tryEmit(ViewfinderEvent.RequestProUnlock(preset.name))
            return
        }
        scope.launch { settingsStore.updateSelectedLut(preset.id) }
    }

    fun applyRecipe(recipe: FilmRecipe) {
        val preset = customLutStore.findPresetById(recipe.lutId)
        if (preset.isPro && !_uiState.value.entitlements.canUseAllLuts) {
            _events.tryEmit(ViewfinderEvent.RequestProUnlock(recipe.name))
            return
        }
        scope.launch {
            settingsStore.updateSelectedLut(recipe.lutId)
            settingsStore.updateLutIntensity(recipe.lutIntensity)
            settingsStore.updateHalation(recipe.halationAmount)
            settingsStore.updateGrain(recipe.grainAmount)
            settingsStore.updateVignette(recipe.vignetteAmount)
            _events.tryEmit(ViewfinderEvent.ShowMessage("Recipe: ${recipe.name}"))
        }
    }

    fun saveCurrentAsRecipe(name: String) {
        val clean = name.trim().take(28)
        if (clean.isEmpty()) return
        val s = _uiState.value.settings
        scope.launch {
            filmRecipeStore.saveCustomRecipe(
                FilmRecipe(
                    id = "",
                    name = clean,
                    lutId = s.selectedLutId,
                    lutIntensity = s.lutIntensity,
                    halationAmount = s.halationAmount,
                    grainAmount = s.grainAmount,
                    vignetteAmount = s.vignetteAmount
                )
            )
            _events.tryEmit(ViewfinderEvent.ShowMessage("Saved recipe \"$clean\""))
        }
    }

    fun importCustomLut(uri: Uri) {
        if (!_uiState.value.entitlements.canImportCustomLuts) {
            _events.tryEmit(ViewfinderEvent.RequestProUnlock("Custom .cube LUT Import"))
            return
        }
        scope.launch {
            customLutStore.importFromUri(uri)
                .onSuccess { imported ->
                    settingsStore.updateSelectedLut(imported.id)
                    _events.tryEmit(ViewfinderEvent.ShowMessage("Imported ${imported.name}"))
                }
                .onFailure { err ->
                    _events.tryEmit(ViewfinderEvent.ShowMessage(err.message ?: "Invalid .cube file"))
                }
        }
    }

    fun requestCustomLutImport(): Boolean {
        if (!_uiState.value.entitlements.canImportCustomLuts) {
            _events.tryEmit(ViewfinderEvent.RequestProUnlock("Custom .cube LUT Import"))
            return false
        }
        return true
    }

    fun setLutIntensity(value: Float) { scope.launch { settingsStore.updateLutIntensity(value) } }
    fun setHalation(value: Float) { scope.launch { settingsStore.updateHalation(value) } }
    fun setGrain(value: Float) { scope.launch { settingsStore.updateGrain(value) } }
    fun setVignette(value: Float) { scope.launch { settingsStore.updateVignette(value) } }

    fun cycleGridMode() {
        val current = _uiState.value.settings.gridMode
        val all = GridOverlayMode.entries
        val next = all[(current.ordinal + 1) % all.size]
        scope.launch {
            settingsStore.updateGridMode(next)
            // Keep capture aspect ratio bidirectionally synced when entering OR leaving 1:1 / XPAN!
            when (next) {
                GridOverlayMode.SQUARE_1_1 -> settingsStore.updateCaptureAspectRatio(CaptureAspectRatio.SQUARE_1_1)
                GridOverlayMode.XPAN_65_24 -> settingsStore.updateCaptureAspectRatio(CaptureAspectRatio.XPAN_65_24)
                else -> {
                    if (current == GridOverlayMode.SQUARE_1_1 || current == GridOverlayMode.XPAN_65_24) {
                        settingsStore.updateCaptureAspectRatio(CaptureAspectRatio.NATIVE_4_3)
                    }
                }
            }
        }
    }

    fun cycleCaptureAspectRatio() {
        val all = CaptureAspectRatio.entries
        val next = all[(_uiState.value.settings.captureAspectRatio.ordinal + 1) % all.size]
        scope.launch {
            settingsStore.updateCaptureAspectRatio(next)
            when (next) {
                CaptureAspectRatio.SQUARE_1_1 -> settingsStore.updateGridMode(GridOverlayMode.SQUARE_1_1)
                CaptureAspectRatio.XPAN_65_24 -> settingsStore.updateGridMode(GridOverlayMode.XPAN_65_24)
                else -> {
                    val curGrid = _uiState.value.settings.gridMode
                    if (curGrid == GridOverlayMode.SQUARE_1_1 || curGrid == GridOverlayMode.XPAN_65_24) {
                        settingsStore.updateGridMode(GridOverlayMode.OFF)
                    }
                }
            }
        }
        _events.tryEmit(ViewfinderEvent.ShowMessage("Aspect Ratio: ${next.label}"))
    }

    fun toggleFocusPeaking() {
        if (!_uiState.value.entitlements.canUseFocusPeaking) {
            _events.tryEmit(ViewfinderEvent.RequestProUnlock("Focus Peaking"))
            return
        }
        if (_uiState.value.activeCapabilities?.supportsManualFocus != true) {
            _events.tryEmit(ViewfinderEvent.ShowMessage("Fixed-focus lens active"))
            return
        }
        val next = !_uiState.value.settings.focusPeakingEnabled
        scope.launch { settingsStore.updateFocusPeaking(next) }
    }

    fun cyclePhotoQualityTier() {
        if (_uiState.value.isRecordingVideo) return
        val all = PhotoQualityTier.entries
        val next = all[(_uiState.value.settings.photoQualityTier.ordinal + 1) % all.size]
        scope.launch { settingsStore.updatePhotoQualityTier(next) }
        val caps = _uiState.value.activeCapabilities
        val size = caps?.resolveJpegSize(next)
        val detail = if (caps != null && size != null) {
            "Photo Quality: ${next.label} · ${caps.formatMegapixels(size)} (${size.width}×${size.height})"
        } else {
            "Photo Quality: ${next.label}"
        }
        _events.tryEmit(ViewfinderEvent.ShowMessage(detail))
    }

    fun cycleCaptureFormat() {
        val caps = _uiState.value.activeCapabilities
        if (caps?.supportsRaw != true) {
            _events.tryEmit(ViewfinderEvent.ShowMessage("RAW (DNG) not supported on this lens"))
            return
        }
        if (!_uiState.value.entitlements.canCaptureRaw) {
            _events.tryEmit(ViewfinderEvent.RequestProUnlock("RAW + LUT Dual Capture"))
            return
        }
        val all = CaptureFormat.entries
        val next = all[(_uiState.value.settings.captureFormat.ordinal + 1) % all.size]
        scope.launch { settingsStore.updateCaptureFormat(next) }
    }

    fun toggleAutoFrame() {
        val next = !_uiState.value.settings.autoApplyFrameOnCapture
        scope.launch { settingsStore.updateAutoApplyFrame(next) }
    }

    fun togglePhotonicEngine() {
        val next = !_uiState.value.settings.photonicEngineEnabled
        scope.launch { settingsStore.updatePhotonicEngine(next) }
        _events.tryEmit(
            ViewfinderEvent.ShowMessage(
                if (next) "Photonic Engine (Smart HDR & Deep Fusion): ON" else "Photonic Engine: OFF"
            )
        )
    }

    fun toggleMirrorFrontCamera() {
        val next = !_uiState.value.settings.mirrorFrontCamera
        scope.launch { settingsStore.updateMirrorFrontCamera(next) }
        _events.tryEmit(
            ViewfinderEvent.ShowMessage(
                if (next) "Front Camera Mirror: ON" else "Front Camera Mirror: OFF (True Orientation)"
            )
        )
    }

    fun toggleVideoRecording(
        hasAudioPermission: Boolean,
        isTimelapse: Boolean = false,
        isSlowMo: Boolean = false
    ) {
        if (_uiState.value.isRecordingVideo) {
            stopVideoRecording()
        } else {
            startVideoRecording(hasAudioPermission, isTimelapse, isSlowMo)
        }
    }

    fun toggleLongExposureCapture() {
        if (!_uiState.value.entitlements.canUseLongExposure) {
            _events.tryEmit(ViewfinderEvent.RequestProUnlock("Virtual ND Long Exposure"))
            return
        }
        if (_uiState.value.isLongExposureRunning) {
            finishAndSaveLongExposure()
            return
        }
        if (_uiState.value.isCapturing || _uiState.value.isRecordingVideo) return

        val settings = _uiState.value.settings
        val durSec = settings.longExposureDuration.seconds
        renderer.startLongExposure(settings.longExposureStyle)
        _uiState.update { it.copy(isLongExposureRunning = true, longExposureProgress = 0f) }

        longExpJob?.cancel()
        longExpJob = scope.launch {
            val totalMs = durSec * 1000L
            val stepMs = 50L
            var elapsed = 0L
            while (elapsed < totalMs && _uiState.value.isLongExposureRunning) {
                delay(stepMs)
                elapsed += stepMs
                _uiState.update { it.copy(longExposureProgress = (elapsed.toFloat() / totalMs).coerceIn(0f, 1f)) }
            }
            if (_uiState.value.isLongExposureRunning) {
                finishAndSaveLongExposure()
            }
        }
    }

    private fun finishAndSaveLongExposure() {
        longExpJob?.cancel()
        val settings = _uiState.value.settings
        val activePreset = customLutStore.findPresetById(settings.selectedLutId)
        val telemetry = _uiState.value.telemetry
        _uiState.update { it.copy(isLongExposureRunning = false, longExposureProgress = 0f, isCapturing = true) }
        if (settings.shutterSoundEnabled) shutterSoundPlayer.playClick()

        renderer.finishLongExposure { rawBmp ->
            scope.launch {
                try {
                    val shot = withContext(Dispatchers.Default) {
                        val gps = if (settings.gpsGeotaggingEnabled && !settings.stripExifByDefault) {
                            LocationHelper.getLastKnownLatLon(context)
                        } else null
                        val exifMeta = ExifMetadata(
                            deviceMake = android.os.Build.MANUFACTURER,
                            deviceModel = android.os.Build.MODEL,
                            focalLength35mm = telemetry.focalLength35mm,
                            aperture = telemetry.aperture,
                            exposureTimeSec = settings.longExposureDuration.seconds.toDouble(),
                            iso = telemetry.iso,
                            dateTimeOriginal = ExifMetadata.nowExifDateString(),
                            latitude = gps?.first,
                            longitude = gps?.second
                        )
                        val desqueezed = BitmapTransformUtils.applyAnamorphicDesqueeze(rawBmp, settings.anamorphicLens.factor)
                        if (desqueezed !== rawBmp && !rawBmp.isRecycled) rawBmp.recycle()
                        val cropped = BitmapTransformUtils.cropToCaptureAspect(desqueezed, settings.captureAspectRatio)
                        if (cropped !== desqueezed && !desqueezed.isRecycled) desqueezed.recycle()
                        val finalBmp = if (settings.autoApplyFrameOnCapture && settings.captureFrameTemplate != FrameTemplate.NONE) {
                            try {
                                OpticalFrameCompositor.applyFrame(cropped, settings.captureFrameTemplate, exifMeta, settings.photographerSignature)
                            } finally {
                                if (!cropped.isRecycled) cropped.recycle()
                            }
                        } else cropped

                        val saved = mediaStoreSaver.saveBitmap(
                            bitmap = finalBmp,
                            format = ExportImageFormat.JPEG,
                            exifMetadata = exifMeta,
                            preserveExif = !settings.stripExifByDefault,
                            prefix = "RETICLE_ND"
                        ).getOrThrow()
                        val preview = createDownsampledPreview(finalBmp, 1440)
                        if (!finalBmp.isRecycled) finalBmp.recycle()
                        LastCapturedShot(saved.uri, preview, exifMeta, activePreset.name, false)
                    }
                    _uiState.update { st ->
                        st.lastShot?.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
                        st.copy(isCapturing = false, lastShot = shot)
                    }
                    _events.tryEmit(ViewfinderEvent.ShowMessage("Saved Long Exposure (${settings.longExposureDuration.label})"))
                } catch (t: Throwable) {
                    if (!rawBmp.isRecycled) rawBmp.recycle()
                    _uiState.update { it.copy(isCapturing = false) }
                    _events.tryEmit(ViewfinderEvent.ShowMessage("Long exposure save failed"))
                }
            }
        }
    }

    fun toggleVideoPause() {
        if (!_uiState.value.isRecordingVideo) return
        val nowPaused = renderer.videoRecorder.togglePause()
        _uiState.update { it.copy(isRecordingPaused = nowPaused) }
    }

    fun captureVideoSnapshot() {
        if (!_uiState.value.isRecordingVideo) return
        if (_uiState.value.settings.shutterSoundEnabled) shutterSoundPlayer.playClick()
        _uiState.update { it.copy(shutterBlinkVisible = true) }
        scope.launch { delay(55); _uiState.update { it.copy(shutterBlinkVisible = false) } }

        renderer.videoRecorder.requestSnapshot { bmp ->
            scope.launch {
                val meta = ExifMetadata(
                    deviceModel = android.os.Build.MODEL,
                    focalLength35mm = _uiState.value.telemetry.focalLength35mm,
                    aperture = _uiState.value.telemetry.aperture,
                    iso = _uiState.value.telemetry.iso,
                    dateTimeOriginal = ExifMetadata.nowExifDateString()
                )
                mediaStoreSaver.saveBitmap(
                    bitmap = bmp,
                    format = ExportImageFormat.JPEG,
                    exifMetadata = meta,
                    preserveExif = !_uiState.value.settings.stripExifByDefault,
                    prefix = "RETICLE_SNAP"
                ).onSuccess {
                    _events.tryEmit(ViewfinderEvent.ShowMessage("Saved video snapshot"))
                }
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    private fun startVideoRecording(
        hasAudioPermission: Boolean,
        isTimelapse: Boolean,
        isSlowMo: Boolean = false
    ) {
        val settings = _uiState.value.settings
        val caps = _uiState.value.activeCapabilities
        val quality = if (isSlowMo) {
            // Slow-Mo uses highest smooth FPS stream (60fps / 120fps) stretched cleanly to 30fps playback!
            VideoQualityPreset.FHD_60
        } else {
            resolveSupportedVideoQuality(settings.videoQuality)
        }
        val slowMoFactor = if (isSlowMo) {
            if ((caps?.maxSlowMoFps ?: 60) >= 120) 4.0f else 2.0f
        } else 1.0f
        if (isSlowMo) {
            cameraController.setTargetFps((caps?.maxSlowMoFps ?: 60).coerceAtMost(120))
        }
        cameraController.setShutterAngle180Lock(settings.shutterAngle180Lock && !isTimelapse && !isSlowMo, quality.fps)
        val tempFile = File(context.cacheDir, "reticle_rec_${System.currentTimeMillis()}.mp4")
        activeTempVideoFile = tempFile

        val devOrient = cameraController.getDeviceOrientationDegrees()
        val muxHint = when (devOrient) {
            90 -> 90
            270 -> 270
            180 -> 180
            else -> 0
        }

        renderer.videoRecorder.start(
            destFile = tempFile,
            quality = quality,
            codecChoice = settings.videoCodec,
            bitrateTier = settings.videoBitrateTier,
            orientationHintDegrees = muxHint,
            audioSource = settings.audioInputSource,
            hasAudioPermission = hasAudioPermission,
            timelapseIntervalSec = if (isTimelapse) settings.timelapseInterval.seconds else 0,
            slowMoFactor = slowMoFactor
        ).onSuccess {
            _uiState.update {
                it.copy(
                    isRecordingVideo = true,
                    isRecordingPaused = false,
                    isTimelapseRecording = isTimelapse,
                    isSlowMoRecording = isSlowMo,
                    recordingElapsedSec = 0
                )
            }
            recordingClockJob?.cancel()
            recordingClockJob = scope.launch {
                while (_uiState.value.isRecordingVideo) {
                    delay(1000L)
                    if (!_uiState.value.isRecordingPaused) {
                        _uiState.update { it.copy(recordingElapsedSec = it.recordingElapsedSec + 1) }
                    }
                }
            }
        }.onFailure { err ->
            tempFile.delete()
            activeTempVideoFile = null
            _events.tryEmit(ViewfinderEvent.ShowMessage("Video failed: ${err.message ?: "codec error"}"))
        }
    }

    private fun stopVideoRecording() {
        recordingClockJob?.cancel()
        val wasTl = _uiState.value.isTimelapseRecording
        val wasSlowMo = _uiState.value.isSlowMoRecording
        _uiState.update {
            it.copy(
                isRecordingVideo = false,
                isRecordingPaused = false,
                isTimelapseRecording = false,
                isSlowMoRecording = false
            )
        }
        val tempFile = activeTempVideoFile
        activeTempVideoFile = null

        scope.launch {
            val stopResult = withContext(Dispatchers.Default) { renderer.videoRecorder.stop() }
            stopResult.fold(
                onSuccess = { mp4 ->
                    val prefix = when {
                        wasTl -> "RETICLE_TL"
                        wasSlowMo -> "RETICLE_SLOMO"
                        else -> "RETICLE_VID"
                    }
                    mediaStoreSaver.saveVideoFile(mp4, prefix = prefix)
                        .onSuccess {
                            _events.tryEmit(
                                ViewfinderEvent.ShowMessage(
                                    when {
                                        wasTl -> "Saved time-lapse MP4 to DCIM/Reticle"
                                        wasSlowMo -> "Saved Slow-Mo video to DCIM/Reticle"
                                        else -> "Saved video to DCIM/Reticle"
                                    }
                                )
                            )
                        }
                        .onFailure { err ->
                            _events.tryEmit(ViewfinderEvent.ShowMessage("Video save failed: ${err.message}"))
                        }
                    mp4.delete()
                },
                onFailure = { err ->
                    tempFile?.delete()
                    _events.tryEmit(ViewfinderEvent.ShowMessage(err.message ?: "Recording stopped"))
                }
            )
            _uiState.update { it.copy(recordingElapsedSec = 0) }
        }
    }

    fun capturePhoto(isPortrait: Boolean = false, isNight: Boolean = false) {
        if (_uiState.value.timerCountdownSec > 0) {
            timerJob?.cancel()
            _uiState.update { it.copy(timerCountdownSec = 0) }
            return
        }
        if (_uiState.value.isCapturing) return

        val timerSecs = _uiState.value.timerMode.seconds
        if (timerSecs > 0) {
            timerJob?.cancel()
            timerJob = scope.launch {
                for (rem in timerSecs downTo 1) {
                    _uiState.update { it.copy(timerCountdownSec = rem) }
                    _events.tryEmit(ViewfinderEvent.TimerTickHaptic)
                    delay(1000L)
                }
                _uiState.update { it.copy(timerCountdownSec = 0) }
                triggerPhotoOrAebCapture(isPortrait = isPortrait, isNight = isNight)
            }
        } else {
            triggerPhotoOrAebCapture(isPortrait = isPortrait, isNight = isNight)
        }
    }

    fun captureBurstThreeShots() {
        if (_uiState.value.isCapturing || _uiState.value.isRecordingVideo) return
        scope.launch {
            _events.tryEmit(ViewfinderEvent.ShowMessage("Burst: 3 frames"))
            repeat(3) {
                executeImmediateCaptureSuspend(evOverride = null)
                delay(140L)
            }
        }
    }

    private fun triggerPhotoOrAebCapture(isPortrait: Boolean = false, isNight: Boolean = false) {
        if (isNight) {
            scope.launch { executeNightModeCaptureSuspend() }
            return
        }
        if (!isPortrait && _uiState.value.settings.aebBracketingEnabled && !_uiState.value.manualState.isManualExposure) {
            val caps = _uiState.value.activeCapabilities
            val stepPerEv = ((1f / (caps?.aeCompensationStep ?: (1f / 3f))).roundToInt()).coerceAtLeast(1)
            val baseEv = _uiState.value.manualState.evSteps
            scope.launch {
                _events.tryEmit(ViewfinderEvent.ShowMessage("AEB Bracket (-1 / 0 / +1 EV)"))
                for (offset in listOf(-stepPerEv, 0, stepPerEv)) {
                    executeImmediateCaptureSuspend(evOverride = baseEv + offset, isPortrait = false)
                    delay(180L)
                }
            }
        } else {
            scope.launch { executeImmediateCaptureSuspend(evOverride = null, isPortrait = isPortrait) }
        }
    }

    private suspend fun executeNightModeCaptureSuspend() {
        if (_uiState.value.isCapturing) return
        _uiState.update { it.copy(isCapturing = true, isNightCapturing = true) }
        if (_uiState.value.settings.shutterSoundEnabled) shutterSoundPlayer.playClick()

        val settings = _uiState.value.settings
        val activePreset = customLutStore.findPresetById(settings.selectedLutId)
        val activeLut = loadedCubeLut
        val nightLook = LookParameters(
            lutIntensity = if (activePreset.id == BuiltInLuts.NONE.id) 0f else settings.lutIntensity,
            sharpening = 0.36f,
            photonicStrength = 0.92f,
            clarity = 0.28f,
            shadows = 0.16f,
            halationAmount = settings.halationAmount,
            grainAmount = settings.grainAmount,
            vignetteAmount = settings.vignetteAmount
        )

        val burstRes = suspendCancellableCoroutine { cont ->
            // v2.0: deep night stacks (user-selectable 6/8 frames) armed with the Post-RAW
            // sensitivity boost — HAL digital gain applied after on-sensor noise reduction,
            // EV-compensated so highlights keep their headroom.
            cameraController.setPostRawBoostActive(true)
            cameraController.captureRapidZeroEvBurst(frameCount = settings.nightStackDepth.frames) { res ->
                cameraController.setPostRawBoostActive(false)
                if (cont.isActive) cont.resume(res)
            }
        }
        _uiState.update { it.copy(isNightCapturing = false, shutterBlinkVisible = true) }
        scope.launch { delay(60); _uiState.update { it.copy(shutterBlinkVisible = false) } }

        burstRes.fold(
            onSuccess = { frames ->
                processAndSaveComputationalCapture(
                    frames = frames,
                    mode = ComputationalCaptureMode.DEEP_FUSION_LOW_LIGHT,
                    evStopDiff = 0f,
                    lut = activeLut,
                    lutName = activePreset.name,
                    lookParams = nightLook,
                    settings = settings,
                    isNightStack = true
                )
            },
            onFailure = {
                val single = suspendCancellableCoroutine { cont ->
                    cameraController.captureStillWithEvOverride(null) { res ->
                        if (cont.isActive) cont.resume(res)
                    }
                }
                single.fold(
                    onSuccess = { p -> processAndSaveCapture(p, activeLut, activePreset.name, nightLook, settings) },
                    onFailure = { err ->
                        _uiState.update { it.copy(isCapturing = false) }
                        _events.tryEmit(ViewfinderEvent.ShowMessage(err.message ?: "Night capture failed"))
                    }
                )
            }
        )
    }

    private suspend fun executeImmediateCaptureSuspend(evOverride: Int?, isPortrait: Boolean = false) {
        if (_uiState.value.isCapturing) return

        // Front-Camera AMOLED Screen Fill-Flash (warm Retina-style fill light when Flash is ON/AUTO)
        val useFrontScreenFlash = _uiState.value.activeLens?.isFront == true &&
            (_uiState.value.flashMode == FlashMode.ON ||
                (_uiState.value.flashMode == FlashMode.AUTO && _uiState.value.telemetry.iso >= 320))
        if (useFrontScreenFlash) {
            _uiState.update { it.copy(isCapturing = true, frontScreenFlashActive = true) }
            delay(220L)
        } else {
            _uiState.update { it.copy(isCapturing = true, shutterBlinkVisible = true) }
            scope.launch {
                delay(60)
                _uiState.update { it.copy(shutterBlinkVisible = false) }
            }
        }
        if (_uiState.value.settings.shutterSoundEnabled) shutterSoundPlayer.playClick()

        val currentSettings = _uiState.value.settings
        val activePreset = customLutStore.findPresetById(currentSettings.selectedLutId)
        val activeLut = loadedCubeLut
        val photonicOn = currentSettings.photonicEngineEnabled
        val lookParams = LookParameters(
            lutIntensity = if (activePreset.id == BuiltInLuts.NONE.id) 0f else currentSettings.lutIntensity,
            sharpening = if (photonicOn) 0.34f else 0.14f,
            photonicStrength = if (photonicOn) 0.78f else 0.0f,
            clarity = if (photonicOn) 0.30f else 0.0f,
            halationAmount = currentSettings.halationAmount,
            grainAmount = currentSettings.grainAmount,
            vignetteAmount = currentSettings.vignetteAmount
        )

        val caps = _uiState.value.activeCapabilities
        val telemetry = _uiState.value.telemetry
        val isMaxRes = caps?.resolvePhotoOption(currentSettings.photoQualityTier)?.requiresMaxResolutionPixelMode == true
        val captureMode = if (evOverride != null || isPortrait || useFrontScreenFlash) {
            ComputationalCaptureMode.SINGLE
        } else {
            ComputationalPhotoEngine.selectCaptureMode(
                photonicEnabled = photonicOn,
                isManualExposure = _uiState.value.manualState.isManualExposure,
                isRawCapture = currentSettings.captureFormat != CaptureFormat.JPEG,
                isFlashActive = _uiState.value.flashMode != FlashMode.OFF,
                isAebActive = currentSettings.aebBracketingEnabled,
                isMaxResMode = isMaxRes,
                iso = telemetry.iso,
                shutterNs = telemetry.shutterNs,
                aeRangeLower = caps?.aeCompensationRange?.lower ?: 0
            )
        }

        when (captureMode) {
            ComputationalCaptureMode.DEEP_FUSION_LOW_LIGHT -> {
                val burstResult = suspendCancellableCoroutine { cont ->
                    cameraController.setPostRawBoostActive(true)
                    cameraController.captureRapidZeroEvBurst(frameCount = 3) { res ->
                        cameraController.setPostRawBoostActive(false)
                        if (cont.isActive) cont.resume(res)
                    }
                }
                burstResult.fold(
                    onSuccess = { frames ->
                        processAndSaveComputationalCapture(
                            frames = frames,
                            mode = ComputationalCaptureMode.DEEP_FUSION_LOW_LIGHT,
                            evStopDiff = 0f,
                            lut = activeLut,
                            lutName = activePreset.name,
                            lookParams = lookParams,
                            settings = currentSettings
                        )
                    },
                    onFailure = {
                        // Graceful fallback to clean single shot
                        val singleRes = suspendCancellableCoroutine { cont ->
                            cameraController.captureStillWithEvOverride(null) { res ->
                                if (cont.isActive) cont.resume(res)
                            }
                        }
                        singleRes.fold(
                            onSuccess = { payload ->
                                processAndSaveCapture(payload, activeLut, activePreset.name, lookParams, currentSettings)
                            },
                            onFailure = { err ->
                                _uiState.update { it.copy(isCapturing = false) }
                                _events.tryEmit(ViewfinderEvent.ShowMessage(err.message ?: "Capture failed"))
                            }
                        )
                    }
                )
            }

            ComputationalCaptureMode.SMART_HDR -> {
                // Capture 0 EV base reference + -1.5 EV highlight-recovery frame
                val baseResult = suspendCancellableCoroutine { cont ->
                    cameraController.captureStillWithEvOverride(null) { res ->
                        if (cont.isActive) cont.resume(res)
                    }
                }
                baseResult.fold(
                    onSuccess = { basePayload ->
                        val stepSize = (caps?.aeCompensationStep ?: (1f / 3f)).coerceAtLeast(0.1f)
                        val underSteps = (1.5f / stepSize).roundToInt().coerceAtLeast(2)
                        val baseEv = _uiState.value.manualState.evSteps
                        val targetUnderEv = (baseEv - underSteps).coerceAtLeast(caps?.aeCompensationRange?.lower ?: -6)
                        val underResult = suspendCancellableCoroutine { cont ->
                            cameraController.captureStillWithEvOverride(
                                evStepOverride = targetUnderEv,
                                settleDelayMs = 150L
                            ) { res ->
                                if (cont.isActive) cont.resume(res)
                            }
                        }
                        val underPayload = underResult.getOrNull()
                        if (underPayload?.jpegBytes != null && basePayload.jpegBytes != null) {
                            processAndSaveComputationalCapture(
                                frames = listOf(basePayload, underPayload),
                                mode = ComputationalCaptureMode.SMART_HDR,
                                evStopDiff = (baseEv - targetUnderEv) * stepSize,
                                lut = activeLut,
                                lutName = activePreset.name,
                                lookParams = lookParams,
                                settings = currentSettings
                            )
                        } else {
                            processAndSaveCapture(basePayload, activeLut, activePreset.name, lookParams, currentSettings)
                        }
                    },
                    onFailure = { err ->
                        _uiState.update { it.copy(isCapturing = false) }
                        _events.tryEmit(ViewfinderEvent.ShowMessage(err.message ?: "Capture failed"))
                    }
                )
            }

            ComputationalCaptureMode.SINGLE -> {
                val result = suspendCancellableCoroutine { cont ->
                    cameraController.captureStillWithEvOverride(evOverride, settleDelayMs = if (evOverride != null) 140L else 0L) { res ->
                        if (cont.isActive) cont.resume(res)
                    }
                }
                if (useFrontScreenFlash) {
                    _uiState.update { it.copy(frontScreenFlashActive = false) }
                }
                result.fold(
                    onSuccess = { payload ->
                        processAndSaveCapture(
                            payload = payload,
                            lut = activeLut,
                            lutName = activePreset.name,
                            lookParams = lookParams,
                            settings = currentSettings,
                            applyPortraitBokeh = isPortrait
                        )
                    },
                    onFailure = { err ->
                        _uiState.update { it.copy(isCapturing = false, frontScreenFlashActive = false) }
                        _events.tryEmit(ViewfinderEvent.ShowMessage(err.message ?: "Capture failed"))
                    }
                )
            }
        }
    }

    private suspend fun processAndSaveComputationalCapture(
        frames: List<com.nokt.camera.camera.CapturedFramePayload>,
        mode: ComputationalCaptureMode,
        evStopDiff: Float,
        lut: CubeLut,
        lutName: String,
        lookParams: LookParameters,
        settings: UserSettings,
        isNightStack: Boolean = false
    ) {
        val primary = frames.firstOrNull()
        val primaryBytes = primary?.jpegBytes
        if (primary == null || primaryBytes == null) {
            _uiState.update { it.copy(isCapturing = false) }
            return
        }
        if (frames.size < 2) {
            processAndSaveCapture(primary, lut, lutName, lookParams, settings)
            return
        }

        try {
            val resultShot = withContext(Dispatchers.Default) {
                val gps = if (settings.gpsGeotaggingEnabled && !settings.stripExifByDefault) {
                    LocationHelper.getLastKnownLatLon(context)
                } else null
                val exifMeta = ExifMetadataReader.readFromBytes(
                    jpegBytes = primaryBytes,
                    fallbackFocal35mm = primary.lensFocal35mm,
                    fallbackAperture = primary.aperture,
                    fallbackIso = primary.iso,
                    fallbackExposureNs = primary.exposureTimeNs
                ).copy(latitude = gps?.first, longitude = gps?.second)
                val mirror = primary.isFrontCamera && settings.mirrorFrontCamera

                val orientedFrames = mutableListOf<Bitmap>()
                try {
                    val limit = if (isNightStack) settings.nightStackDepth.frames else 3
                    for (frame in frames.take(limit)) {
                        val bytes = frame.jpegBytes ?: continue
                        val orient = ExifMetadataReader.readOrientationFromBytes(bytes)
                        val dec = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                        val upright = try {
                            orientAndMirrorBitmap(dec, orient, mirror)
                        } finally {
                            if (!dec.isRecycled) dec.recycle()
                        }
                        orientedFrames.add(upright)
                    }

                    val baseBmp = orientedFrames.firstOrNull() ?: error("No valid burst frames decoded")
                    val fusedBmp = if (orientedFrames.size >= 2) {
                        runCatching {
                            if (isNightStack) {
                                computationalPhotoEngine.fuseNightStack(orientedFrames, iso = primary.iso ?: 1000)
                            } else {
                                computationalPhotoEngine.fuseFrames(
                                    base = baseBmp,
                                    second = orientedFrames[1],
                                    third = orientedFrames.getOrNull(2),
                                    mode = mode,
                                    evStopDiff = evStopDiff,
                                    iso = primary.iso ?: 200
                                )
                            }
                        }.getOrElse { baseBmp.copy(Bitmap.Config.ARGB_8888, false) }
                    } else {
                        baseBmp.copy(Bitmap.Config.ARGB_8888, false)
                    }

                    // Recycle decoded burst inputs immediately to free heap before LUT/frame pass
                    orientedFrames.forEach { if (!it.isRecycled) it.recycle() }
                    orientedFrames.clear()

                    val desqueezed = BitmapTransformUtils.applyAnamorphicDesqueeze(fusedBmp, settings.anamorphicLens.factor)
                    if (desqueezed !== fusedBmp && !fusedBmp.isRecycled) fusedBmp.recycle()

                    val cropped = BitmapTransformUtils.cropToCaptureAspect(desqueezed, settings.captureAspectRatio)
                    if (cropped !== desqueezed && !desqueezed.isRecycled) desqueezed.recycle()

                    val graded = try {
                        offscreenLutProcessor.processBitmap(
                            source = cropped,
                            lut = lut,
                            params = lookParams,
                            timeSeed = (System.currentTimeMillis() % 1000L) / 100f
                        )
                    } finally {
                        if (!cropped.isRecycled) cropped.recycle()
                    }

                    val finalBitmap = if (settings.autoApplyFrameOnCapture &&
                        settings.captureFrameTemplate != FrameTemplate.NONE
                    ) {
                        try {
                            OpticalFrameCompositor.applyFrame(
                                source = graded,
                                template = settings.captureFrameTemplate,
                                metadata = exifMeta,
                                photographerSignature = settings.photographerSignature
                            )
                        } finally {
                            if (!graded.isRecycled) graded.recycle()
                        }
                    } else {
                        graded
                    }

                    val saved = try {
                        mediaStoreSaver.saveBitmap(
                            bitmap = finalBitmap,
                            format = resolveExportFormat(settings),
                            exifMetadata = exifMeta,
                            preserveExif = !settings.stripExifByDefault,
                            quality = settings.jpegQualityPreset.quality
                        ).getOrThrow()
                    } catch (t: Throwable) {
                        if (!finalBitmap.isRecycled) finalBitmap.recycle()
                        throw t
                    }

                    val reviewBitmap = createDownsampledPreview(finalBitmap, maxDim = 1440)
                    if (!finalBitmap.isRecycled) finalBitmap.recycle()

                    LastCapturedShot(
                        uri = saved.uri,
                        previewBitmap = reviewBitmap,
                        exif = exifMeta,
                        lutName = lutName,
                        savedDng = false
                    )
                } finally {
                    orientedFrames.forEach { if (!it.isRecycled) it.recycle() }
                }
            }

            _uiState.update { state ->
                state.lastShot?.previewBitmap?.let { old -> if (!old.isRecycled) old.recycle() }
                state.copy(isCapturing = false, lastShot = resultShot)
            }
        } catch (t: Throwable) {
            _uiState.update { it.copy(isCapturing = false) }
            _events.tryEmit(ViewfinderEvent.ShowMessage("Save failed: ${t.message ?: "error"}"))
        }
    }

    private suspend fun processAndSaveCapture(
        payload: com.nokt.camera.camera.CapturedFramePayload,
        lut: CubeLut,
        lutName: String,
        lookParams: LookParameters,
        settings: UserSettings,
        applyPortraitBokeh: Boolean = false
    ) {
        try {
            var savedDng = false
            payload.dngBytes?.let { dng ->
                mediaStoreSaver.saveRawDng(dng).onSuccess { savedDng = true }
            }

            val jpegBytes = payload.jpegBytes
            if (jpegBytes == null) {
                _uiState.update { it.copy(isCapturing = false) }
                if (savedDng) _events.tryEmit(ViewfinderEvent.ShowMessage("Saved DNG to DCIM/Reticle"))
                return
            }

            // v2.0 Pristine Pipeline: when no look/effect needs to touch pixels, persist the
            // device ISP's original JPEG (or Ultra HDR JPEG_R) payload byte-for-byte — zero
            // decode/re-encode generation loss, exactly like first-party pro cameras when no
            // look is engaged. Any active LUT / grain / bokeh / frame / crop / mirror still
            // routes through the full GPU processing pipeline below.
            val pristineEligible = settings.pristineCaptureEnabled && PristineCapturePolicy.shouldSaveUntouched(
                PristineCapturePolicy.Inputs(
                    pristineEnabled = true,
                    hasLut = lookParams.lutIntensity > 0.001f,
                    grainAmount = settings.grainAmount,
                    halationAmount = settings.halationAmount,
                    applyBokeh = applyPortraitBokeh,
                    anamorphicFactor = settings.anamorphicLens.factor,
                    aspectIsNative = settings.captureAspectRatio == CaptureAspectRatio.NATIVE_4_3,
                    frameTemplateEnabled = settings.autoApplyFrameOnCapture &&
                        settings.captureFrameTemplate != FrameTemplate.NONE,
                    needsMirror = payload.isFrontCamera && settings.mirrorFrontCamera,
                    stripExif = settings.stripExifByDefault
                )
            )
            if (pristineEligible) {
                val gps = if (settings.gpsGeotaggingEnabled && !settings.stripExifByDefault) {
                    LocationHelper.getLastKnownLatLon(context)
                } else null
                val pristineExif = ExifMetadataReader.readFromBytes(
                    jpegBytes = jpegBytes,
                    fallbackFocal35mm = payload.lensFocal35mm,
                    fallbackAperture = payload.aperture,
                    fallbackIso = payload.iso,
                    fallbackExposureNs = payload.exposureTimeNs
                ).copy(latitude = gps?.first, longitude = gps?.second)
                val savedPristine = mediaStoreSaver.saveJpegBytes(jpegBytes, pristineExif).getOrNull()
                if (savedPristine != null) {
                    val reviewBitmap = withContext(Dispatchers.Default) {
                        decodeDownsampledForReview(jpegBytes)
                    }
                    val pristineShot = LastCapturedShot(
                        uri = savedPristine.uri,
                        previewBitmap = reviewBitmap,
                        exif = pristineExif,
                        lutName = lutName,
                        savedDng = savedDng
                    )
                    _uiState.update { state ->
                        state.lastShot?.previewBitmap?.let { old -> if (!old.isRecycled) old.recycle() }
                        state.copy(isCapturing = false, lastShot = pristineShot)
                    }
                    return
                }
                // Pristine save failed (rare) — fall through to the full processing pipeline.
            }

            val resultShot = withContext(Dispatchers.Default) {
                val gps = if (settings.gpsGeotaggingEnabled && !settings.stripExifByDefault) {
                    LocationHelper.getLastKnownLatLon(context)
                } else null
                val exifMeta = ExifMetadataReader.readFromBytes(
                    jpegBytes = jpegBytes,
                    fallbackFocal35mm = payload.lensFocal35mm,
                    fallbackAperture = if (applyPortraitBokeh) settings.portraitApertureF else payload.aperture,
                    fallbackIso = payload.iso,
                    fallbackExposureNs = payload.exposureTimeNs
                ).copy(latitude = gps?.first, longitude = gps?.second)
                val exifOrient = ExifMetadataReader.readOrientationFromBytes(jpegBytes)
                val decoded = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
                    ?: error("Failed to decode captured JPEG")

                val oriented = try {
                    orientAndMirrorBitmap(decoded, exifOrient, payload.isFrontCamera && settings.mirrorFrontCamera)
                } finally {
                    if (!decoded.isRecycled) decoded.recycle()
                }

                // Optional Portrait Mode Optical Bokeh Pass
                val bokehReady = if (applyPortraitBokeh) {
                    try {
                        portraitBokehProcessor.applyOpticalBokeh(oriented, settings.portraitApertureF)
                    } catch (_: Throwable) {
                        oriented.copy(Bitmap.Config.ARGB_8888, false)
                    } finally {
                        if (!oriented.isRecycled) oriented.recycle()
                    }
                } else oriented

                // Optional Anamorphic Lens De-Squeeze (Pro)
                val desqueezed = BitmapTransformUtils.applyAnamorphicDesqueeze(bokehReady, settings.anamorphicLens.factor)
                if (desqueezed !== bokehReady && !bokehReady.isRecycled) bokehReady.recycle()

                // True aspect-ratio cropping (4:3, 16:9, 1:1, 65:24 XPAN)
                val cropped = BitmapTransformUtils.cropToCaptureAspect(desqueezed, settings.captureAspectRatio)
                if (cropped !== desqueezed && !desqueezed.isRecycled) desqueezed.recycle()

                val graded = try {
                    offscreenLutProcessor.processBitmap(
                        source = cropped,
                        lut = lut,
                        params = lookParams,
                        timeSeed = (System.currentTimeMillis() % 1000L) / 100f
                    )
                } finally {
                    if (!cropped.isRecycled) cropped.recycle()
                }

                val finalBitmap = if (settings.autoApplyFrameOnCapture &&
                    settings.captureFrameTemplate != FrameTemplate.NONE
                ) {
                    try {
                        OpticalFrameCompositor.applyFrame(
                            source = graded,
                            template = settings.captureFrameTemplate,
                            metadata = exifMeta,
                            photographerSignature = settings.photographerSignature
                        )
                    } finally {
                        if (!graded.isRecycled) graded.recycle()
                    }
                } else {
                    graded
                }

                val saved = try {
                    mediaStoreSaver.saveBitmap(
                        bitmap = finalBitmap,
                        format = resolveExportFormat(settings),
                        exifMetadata = exifMeta,
                        preserveExif = !settings.stripExifByDefault,
                        quality = settings.jpegQualityPreset.quality
                    ).getOrThrow()
                } catch (t: Throwable) {
                    if (!finalBitmap.isRecycled) finalBitmap.recycle()
                    throw t
                }

                val reviewBitmap = createDownsampledPreview(finalBitmap, maxDim = 1440)
                if (!finalBitmap.isRecycled) finalBitmap.recycle()

                LastCapturedShot(
                    uri = saved.uri,
                    previewBitmap = reviewBitmap,
                    exif = exifMeta,
                    lutName = lutName,
                    savedDng = savedDng
                )
            }

            _uiState.update { state ->
                state.lastShot?.previewBitmap?.let { old -> if (!old.isRecycled) old.recycle() }
                state.copy(isCapturing = false, lastShot = resultShot)
            }
        } catch (t: Throwable) {
            _uiState.update { it.copy(isCapturing = false) }
            _events.tryEmit(ViewfinderEvent.ShowMessage("Save failed: ${t.message ?: "error"}"))
        }
    }

    private fun loadLatestGalleryThumbnail() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val proj = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME)
                    val sel = "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?"
                    val args = arrayOf("RETICLE%")
                    context.contentResolver.query(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        proj, sel, args,
                        "${MediaStore.Images.Media.DATE_ADDED} DESC"
                    )?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val id = cursor.getLong(0)
                            val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                            val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                context.contentResolver.loadThumbnail(uri, Size(240, 240), null)
                            } else {
                                context.contentResolver.openInputStream(uri)?.use { stream ->
                                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                                    BitmapFactory.decodeStream(stream, null, opts)
                                }
                            }
                            if (bmp != null) {
                                LastCapturedShot(uri = uri, previewBitmap = bmp, exif = ExifMetadata(), lutName = "", savedDng = false)
                            } else null
                        } else null
                    }
                }.getOrNull()
            }
            if (loaded != null && _uiState.value.lastShot == null) {
                _uiState.update { it.copy(lastShot = loaded) }
            }
        }
    }

    private fun startCameraSession() {
        val st = activeSurfaceTexture ?: return
        val config = _uiState.value.lensConfig ?: return
        val lens = _uiState.value.activeLens ?: return
        cameraController.start(
            surfaceTexture = st,
            lens = lens,
            fallbackRearId = config.primaryRearId,
            captureFormat = _uiState.value.settings.captureFormat
        )
    }

    private fun loadAndUploadLut(preset: LutPreset) {
        scope.launch {
            runCatching { customLutStore.loadCubeLut(preset) }
                .onSuccess { lut ->
                    loadedCubeLut = lut
                    renderer.setLut(lut)
                    pushLookParametersToRenderer()
                }
        }
    }

    private fun pushLookParametersToRenderer() {
        val state = _uiState.value
        val settings = state.settings
        val peakingAllowed = settings.focusPeakingEnabled &&
            state.entitlements.canUseFocusPeaking &&
            state.activeCapabilities?.supportsManualFocus == true

        val photonicOn = settings.photonicEngineEnabled
        val logVideoOn = settings.logVideoProfileEnabled && state.entitlements.canUseLogVideo
        renderer.setLookParameters(
            LookParameters(
                lutIntensity = if (settings.selectedLutId == BuiltInLuts.NONE.id) 0f else settings.lutIntensity,
                sharpening = if (photonicOn) 0.28f else 0.0f,
                photonicStrength = if (photonicOn) 0.68f else 0.0f,
                clarity = if (photonicOn) 0.24f else 0.0f,
                halationAmount = settings.halationAmount,
                grainAmount = settings.grainAmount,
                vignetteAmount = settings.vignetteAmount,
                focusPeakingEnabled = peakingAllowed,
                focusPeakingRgb = settings.focusPeakingColor.glRgb,
                zebraEnabled = settings.zebraEnabled,
                falseColorEnabled = settings.falseColorEnabled && state.entitlements.canUseFalseColor,
                logProfileEnabled = logVideoOn,
                splitPosition = state.splitComparePosition
            )
        )
    }

    private fun orientAndMirrorBitmap(src: Bitmap, exifOrientation: Int, mirrorHorizontal: Boolean): Bitmap {
        val matrix = Matrix()
        when (exifOrientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
        }
        if (mirrorHorizontal) matrix.postScale(-1f, 1f)
        if (matrix.isIdentity) return src.copy(Bitmap.Config.ARGB_8888, false)
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    private fun createDownsampledPreview(src: Bitmap, maxDim: Int): Bitmap {
        val longest = max(src.width, src.height)
        if (longest <= maxDim) return src.copy(Bitmap.Config.ARGB_8888, false)
        val scale = maxDim.toFloat() / longest.toFloat()
        return Bitmap.createScaledBitmap(
            src,
            (src.width * scale).roundToInt().coerceAtLeast(1),
            (src.height * scale).roundToInt().coerceAtLeast(1),
            true
        )
    }

    /** v2.0: memory-friendly review-thumbnail decode from raw JPEG bytes (pristine pipeline). */
    private fun decodeDownsampledForReview(jpegBytes: ByteArray, maxDim: Int = 1440): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, bounds)
        var sample = 1
        while (
            maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim &&
            bounds.outWidth / (sample * 2) > 0
        ) {
            sample *= 2
        }
        val decoded = BitmapFactory.decodeByteArray(
            jpegBytes,
            0,
            jpegBytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }
        )
        return decoded ?: Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
    }

    /** v2.0: maps the user's output-format preference onto the encoder (HEIF on API 28+). */
    private fun resolveExportFormat(settings: UserSettings): ExportImageFormat =
        if (settings.outputImageFormat == ProOutputFormat.HEIF && ProOutputFormat.HEIF.isSupportedOnDevice) {
            ExportImageFormat.HEIF
        } else {
            ExportImageFormat.JPEG
        }

    fun dispose() {
        spiritLevelSensor.stop()
        if (_uiState.value.isRecordingVideo) renderer.videoRecorder.stop()
        cameraController.stop()
        renderer.release()
        _uiState.value.lastShot?.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
        scope.cancel()
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
