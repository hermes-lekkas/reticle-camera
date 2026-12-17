package com.nokt.camera.ui.viewfinder

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.opengl.GLSurfaceView
import android.view.HapticFeedbackConstants
import android.view.OrientationEventListener
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.FilterFrames
import androidx.compose.material.icons.filled.FilterVintage
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nokt.camera.camera.AnamorphicLens
import com.nokt.camera.camera.AudioInputSource
import com.nokt.camera.camera.CameraUiExperience
import com.nokt.camera.camera.FlashMode
import com.nokt.camera.camera.GridOverlayMode
import com.nokt.camera.camera.LongExposureDuration
import com.nokt.camera.camera.LongExposureStyle
import com.nokt.camera.camera.TimerMode
import com.nokt.camera.gl.BuiltInLuts
import com.nokt.camera.ui.components.GlassPill
import com.nokt.camera.ui.components.LiquidGlassCircleButton
import com.nokt.camera.ui.components.OpticalHudBanner
import com.nokt.camera.ui.components.RangefinderCard
import com.nokt.camera.ui.theme.NoktColors
import com.nokt.camera.ui.theme.NoktTextStyles
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import java.util.Locale
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import kotlin.math.abs
import kotlin.math.roundToInt

enum class CameraDeckMode(val label: String, val simpleIncluded: Boolean) {
    TIMELAPSE("Time-Lapse", false),
    SLOMO("Slo-Mo", true),
    VIDEO("Video", true),
    PHOTO("Photo", true),
    PORTRAIT("Portrait", true),
    NIGHT("Night", true),
    LONG_EXP("Long Exp", false),
    PRO("Pro", false),
    FILTERS("Filters", false),
    LAB("Lab", false)
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ViewfinderScreen(
    viewModel: ViewfinderViewModel,
    initialMode: CameraDeckMode = CameraDeckMode.PHOTO,
    volumeShutterEvents: SharedFlow<Unit>,
    onOpenGallery: () -> Unit,
    onOpenLab: (Uri?) -> Unit,
    onOpenSettings: () -> Unit,
    onRequestProUnlock: (String) -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by viewModel.uiState.collectAsState()

    var glSurfaceViewRef by remember { mutableStateOf<GLSurfaceView?>(null) }
    var viewportSize by remember { mutableStateOf(IntSize(1, 1)) }
    var activeMode by remember(initialMode) { mutableStateOf(initialMode) }
    var filterDrawerOpenInSimple by remember { mutableStateOf(false) }
    var quickTrayExpanded by remember { mutableStateOf(false) }
    var askedAudioOnce by remember { mutableStateOf(false) }
    var showSaveRecipeSheet by remember { mutableStateOf(false) }
    var recipeNameDraft by remember { mutableStateOf("") }
    var hudMessage by remember { mutableStateOf<String?>(null) }
    var flipSpinCount by remember { mutableIntStateOf(0) }
    var lastShotPulseTrigger by remember { mutableIntStateOf(0) }

    val isProUi = state.settings.uiExperience == CameraUiExperience.PRO
    val visibleModes = remember(isProUi) {
        if (isProUi) CameraDeckMode.entries else CameraDeckMode.entries.filter { it.simpleIncluded }
    }

    LaunchedEffect(isProUi) {
        if (!isProUi && !activeMode.simpleIncluded) {
            if (activeMode == CameraDeckMode.TIMELAPSE) viewModel.resetTorchIfLeavingVideo()
            activeMode = CameraDeckMode.PHOTO
        }
        filterDrawerOpenInSimple = false
        quickTrayExpanded = false
    }

    // Pulse gallery thumbnail slightly when a new photo lands
    LaunchedEffect(state.lastShot?.uri) {
        if (state.lastShot != null) lastShotPulseTrigger++
    }
    var thumbPulse by remember { mutableStateOf(false) }
    LaunchedEffect(lastShotPulseTrigger) {
        if (lastShotPulseTrigger > 1) {
            thumbPulse = true
            delay(180L)
            thumbPulse = false
        }
    }

    // Auto-dismiss in-app Optical HUD Banner (replaces ugly grey Android Toast!)
    LaunchedEffect(hudMessage) {
        if (hudMessage != null) {
            delay(1800L)
            hudMessage = null
        }
    }

    val latestZoom = rememberUpdatedState(state.currentZoomRatio)
    val latestMinZoom = rememberUpdatedState(state.activeCapabilities?.zoomRatioRange?.start ?: 1.0f)
    val latestMaxZoom = rememberUpdatedState((state.activeCapabilities?.zoomRatioRange?.endInclusive ?: 5.0f).coerceAtMost(12f))
    val latestHaptics = rememberUpdatedState(state.settings.hapticsEnabled)
    val latestActiveMode = rememberUpdatedState(activeMode)
    val latestVisibleModes = rememberUpdatedState(visibleModes)
    val latestSplitPos = rememberUpdatedState(state.splitComparePosition)
    val latestTapShutter = rememberUpdatedState(state.settings.tapAnywhereShutter)
    val latestIsRecording = rememberUpdatedState(state.isRecordingVideo)
    val latestQuickTrayOpen = rememberUpdatedState(quickTrayExpanded)

    val selectDeckMode: (CameraDeckMode) -> Unit = { mode ->
        if (mode == CameraDeckMode.LAB) {
            viewModel.resetTorchIfLeavingVideo()
            onOpenLab(null)
        } else {
            val wasVid = activeMode == CameraDeckMode.VIDEO || activeMode == CameraDeckMode.TIMELAPSE || activeMode == CameraDeckMode.SLOMO
            val nowVid = mode == CameraDeckMode.VIDEO || mode == CameraDeckMode.TIMELAPSE || mode == CameraDeckMode.SLOMO
            if (wasVid && !nowVid) viewModel.resetTorchIfLeavingVideo()
            if (!wasVid && nowVid) viewModel.onEnterVideoMode()
            activeMode = mode
            filterDrawerOpenInSimple = false
            quickTrayExpanded = false
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        askedAudioOnce = true
        viewModel.toggleVideoRecording(
            hasAudioPermission = granted,
            isTimelapse = latestActiveMode.value == CameraDeckMode.TIMELAPSE,
            isSlowMo = latestActiveMode.value == CameraDeckMode.SLOMO
        )
    }

    val triggerRecordToggle: () -> Unit = {
        val isTl = latestActiveMode.value == CameraDeckMode.TIMELAPSE
        val isSlo = latestActiveMode.value == CameraDeckMode.SLOMO
        if (state.isRecordingVideo) {
            viewModel.toggleVideoRecording(hasAudioPermission = false, isTimelapse = isTl, isSlowMo = isSlo)
        } else if (isTl || isSlo || state.settings.audioInputSource == AudioInputSource.MUTE) {
            viewModel.toggleVideoRecording(hasAudioPermission = false, isTimelapse = isTl, isSlowMo = isSlo)
        } else {
            val hasAudio = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (hasAudio || askedAudioOnce) {
                viewModel.toggleVideoRecording(hasAudioPermission = hasAudio, isTimelapse = false, isSlowMo = false)
            } else {
                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val triggerPrimaryShutter: () -> Unit = {
        quickTrayExpanded = false
        when (latestActiveMode.value) {
            CameraDeckMode.VIDEO, CameraDeckMode.TIMELAPSE, CameraDeckMode.SLOMO -> triggerRecordToggle()
            CameraDeckMode.LONG_EXP -> viewModel.toggleLongExposureCapture()
            CameraDeckMode.PORTRAIT -> viewModel.capturePhoto(isPortrait = true)
            CameraDeckMode.NIGHT -> viewModel.capturePhoto(isNight = true)
            else -> viewModel.capturePhoto()
        }
    }

    val cubePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importCustomLut(uri)
    }

    LaunchedEffect(Unit) {
        volumeShutterEvents.collect {
            if (latestHaptics.value) view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            triggerPrimaryShutter()
        }
    }

    var wasLevel by remember { mutableStateOf(false) }
    LaunchedEffect(state.horizonLevel.isLevel) {
        if (state.horizonLevel.isLevel && !wasLevel && state.settings.showSpiritLevel && state.settings.hapticsEnabled) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
        wasLevel = state.horizonLevel.isLevel
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is ViewfinderEvent.ShowMessage -> hudMessage = event.text
                is ViewfinderEvent.RequestProUnlock -> onRequestProUnlock(event.featureName)
                ViewfinderEvent.TimerTickHaptic -> {
                    if (latestHaptics.value) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    glSurfaceViewRef?.onResume()
                    viewModel.onResumeCamera()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    viewModel.onPauseCamera()
                    glSurfaceViewRef?.onPause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        val orientationListener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation != ORIENTATION_UNKNOWN) viewModel.setDeviceOrientation(orientation)
            }
        }
        if (orientationListener.canDetectOrientation()) orientationListener.enable()

        onDispose {
            orientationListener.disable()
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onPauseCamera()
        }
    }

    val isVideoLikeMode = activeMode == CameraDeckMode.VIDEO || activeMode == CameraDeckMode.TIMELAPSE || activeMode == CameraDeckMode.SLOMO
    val histogramShown = isProUi && state.settings.showHistogram &&
        (activeMode == CameraDeckMode.PRO || activeMode == CameraDeckMode.VIDEO || state.settings.zebraEnabled || state.settings.falseColorEnabled)

    LaunchedEffect(histogramShown) {
        viewModel.setHistogramActivelyShown(histogramShown)
    }

    LaunchedEffect(initialMode) {
        if (initialMode == CameraDeckMode.VIDEO || initialMode == CameraDeckMode.TIMELAPSE || initialMode == CameraDeckMode.SLOMO) {
            viewModel.onEnterVideoMode()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(NoktColors.BackgroundCamera)
            .safeDrawingPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. COLOROS 17 LIVING FLOW TOP BAR
            // Far-Left: compact single-tap Simple / Pro button + Flash
            // Far-Right: Front Mirror (front lens) + Settings + Dropdown Arrow (⌄) in top-right corner!
            LiquidGlassTopBar(
                state = state,
                isProUi = isProUi,
                isVideoMode = isVideoLikeMode,
                quickTrayExpanded = quickTrayExpanded,
                onToggleExperience = {
                    if (state.settings.hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    val next = if (isProUi) CameraUiExperience.SIMPLE else CameraUiExperience.PRO
                    viewModel.setUiExperience(next)
                },
                onToggleQuickTray = {
                    if (state.settings.hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    quickTrayExpanded = !quickTrayExpanded
                },
                onCycleFlash = {
                    if (state.settings.hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    if (isVideoLikeMode) viewModel.toggleVideoTorch() else viewModel.cyclePhotoFlashMode()
                },
                onToggleMirrorFront = {
                    if (state.settings.hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    viewModel.toggleMirrorFrontCamera()
                },
                onOpenSettings = onOpenSettings
            )

            // 2. ROUNDED OPTICAL GLASS VIEWFINDER CANVAS (18dp corners)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.Black)
                    .onSizeChanged { viewportSize = it }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { offset ->
                                if (latestQuickTrayOpen.value) {
                                    quickTrayExpanded = false
                                    return@detectTapGestures
                                }
                                if (latestHaptics.value) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                viewModel.onTapToFocus(
                                    xPx = offset.x,
                                    yPx = offset.y,
                                    viewWidth = viewportSize.width.toFloat(),
                                    viewHeight = viewportSize.height.toFloat()
                                )
                                if (latestTapShutter.value && !latestIsRecording.value &&
                                    latestActiveMode.value in setOf(CameraDeckMode.PHOTO, CameraDeckMode.PORTRAIT, CameraDeckMode.NIGHT)
                                ) {
                                    triggerPrimaryShutter()
                                }
                            },
                            onLongPress = { offset ->
                                if (latestQuickTrayOpen.value) return@detectTapGestures
                                if (latestHaptics.value) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                viewModel.onLongPressAeAfLock(
                                    xPx = offset.x,
                                    yPx = offset.y,
                                    viewWidth = viewportSize.width.toFloat(),
                                    viewHeight = viewportSize.height.toFloat()
                                )
                            }
                        )
                    }
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            if (latestQuickTrayOpen.value) return@awaitEachGesture
                            var evAccum = 0f
                            var swipeXAccum = 0f
                            var swipedMode = false
                            var pinchStarted = false
                            var pinchZoom = latestZoom.value
                            var lastPinchTickBucket = (pinchZoom * 4f).roundToInt()
                            while (true) {
                                val event = awaitPointerEvent()
                                if (latestQuickTrayOpen.value) break
                                val activePointers = event.changes.filter { it.pressed }
                                if (activePointers.isEmpty()) break

                                if (activePointers.size >= 2) {
                                    val zoomDelta = event.calculateZoom()
                                    if (!pinchStarted) {
                                        pinchStarted = true
                                        pinchZoom = latestZoom.value
                                        lastPinchTickBucket = (pinchZoom * 4f).roundToInt()
                                        viewModel.setZoomCaliberExpanded(true)
                                    }
                                    if (abs(zoomDelta - 1f) > 0.0015f) {
                                        pinchZoom = (pinchZoom * zoomDelta).coerceIn(latestMinZoom.value, latestMaxZoom.value)
                                        viewModel.setContinuousZoom(pinchZoom)
                                        val bucket = (pinchZoom * 4f).roundToInt()
                                        if (bucket != lastPinchTickBucket) {
                                            lastPinchTickBucket = bucket
                                            if (latestHaptics.value) {
                                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            }
                                        }
                                    }
                                    activePointers.forEach { it.consume() }
                                } else if (!pinchStarted && activePointers.size == 1) {
                                    val change = activePointers.first()
                                    if (change.isConsumed) continue
                                    val dx = change.position.x - change.previousPosition.x
                                    val dy = change.position.y - change.previousPosition.y
                                    if (latestSplitPos.value > 0.01f && abs(dx) > abs(dy) * 1.3f && viewportSize.width > 0) {
                                        viewModel.setSplitComparePosition(change.position.x / viewportSize.width.toFloat())
                                    } else if (!swipedMode && !latestIsRecording.value && abs(dx) > abs(dy) * 1.5f) {
                                        swipeXAccum += dx
                                        if (abs(swipeXAccum) > 130f) {
                                            val list = latestVisibleModes.value
                                            val curIdx = list.indexOf(latestActiveMode.value).coerceAtLeast(0)
                                            val deltaIdx = if (swipeXAccum < 0f) 1 else -1
                                            val nextIdx = (curIdx + deltaIdx).coerceIn(0, list.lastIndex)
                                            if (nextIdx != curIdx && list[nextIdx] != CameraDeckMode.LAB) {
                                                swipedMode = true
                                                if (latestHaptics.value) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                selectDeckMode(list[nextIdx])
                                            }
                                        }
                                    } else if (abs(dy) > abs(dx) * 1.4f) {
                                        evAccum -= dy
                                        val stepPx = 44f
                                        val delta = (evAccum / stepPx).toInt()
                                        if (delta != 0) {
                                            evAccum -= delta * stepPx
                                            if (latestHaptics.value) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            viewModel.adjustEvByDelta(delta)
                                        }
                                    }
                                }
                            }
                        }
                    }
            ) {
                AndroidView(
                    factory = { ctx ->
                        GLSurfaceView(ctx).apply {
                            setEGLContextClientVersion(3)
                            setEGLConfigChooser(RecordableEs3ConfigChooser())
                            preserveEGLContextOnPause = true
                            setRenderer(viewModel.renderer)
                            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                            viewModel.renderer.bindRequestRender { requestRender() }
                            glSurfaceViewRef = this
                        }
                    },
                    onRelease = { viewModel.renderer.bindRequestRender(null) },
                    modifier = Modifier.fillMaxSize()
                )

                // Subtle top & bottom optical depth scrims (lets floating text read effortlessly without harsh boxes)
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(54.dp)
                        .background(Brush.verticalGradient(listOf(Color(0x55000000), Color.Transparent)))
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(82.dp)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x66000000))))
                )

                CompositionGridOverlay(mode = state.settings.gridMode, modifier = Modifier.fillMaxSize())

                if (state.settings.faceTrackingEnabled) {
                    FaceTrackingOverlay(faces = state.detectedFaces, modifier = Modifier.fillMaxSize())
                }

                if (state.settings.showSpiritLevel && (isProUi || activeMode == CameraDeckMode.PHOTO)) {
                    SpiritLevelOverlay(level = state.horizonLevel, modifier = Modifier.fillMaxSize())
                }

                FocusReticleOverlay(reticle = state.focusReticle, modifier = Modifier.fillMaxSize())

                // Split-screen Before/After subtle floating badges
                if (state.splitComparePosition > 0.01f) {
                    Text(
                        text = "Original",
                        style = NoktTextStyles.TelemetrySmall,
                        color = Color.White.copy(alpha = 0.88f),
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 12.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.50f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                    Text(
                        text = "LUT",
                        style = NoktTextStyles.TelemetrySmall,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 12.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.50f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }

                // Floating Top-Center Status (Recording Crimson Timer OR Clean Borderless Pro Telemetry)
                if (state.isRecordingVideo) {
                    val mins = state.recordingElapsedSec / 60
                    val secs = state.recordingElapsedSec % 60
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0xD9FF3B30))
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (state.isRecordingPaused) Color.White.copy(alpha = 0.45f) else Color.White)
                            )
                            Text(
                                text = when {
                                    state.isTimelapseRecording -> "TL "
                                    state.isSlowMoRecording -> "Slo "
                                    else -> ""
                                } + String.format(Locale.US, "%02d:%02d", mins, secs) +
                                    (if (state.isRecordingPaused) " Paused" else ""),
                                style = NoktTextStyles.DialValue.copy(fontSize = 12.5.sp),
                                color = Color.White
                            )
                        }
                        if (!state.isTimelapseRecording && !state.isSlowMoRecording) {
                            AudioLevelMeterPill(
                                level = state.audioLevel,
                                isMuted = state.settings.audioInputSource == AudioInputSource.MUTE
                            )
                        }
                    }
                } else if (!quickTrayExpanded && isProUi) {
                    // Clean borderless single-line optical telemetry readout (no heavy stacked pills!)
                    val t = state.telemetry
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "ISO %d · %s · f/%.1f · %dmm",
                                t.iso, formatShutterShort(t.shutterNs), t.aperture, t.focalLength35mm
                            ),
                            style = NoktTextStyles.TelemetrySmall.copy(fontWeight = FontWeight.Medium),
                            color = Color.White.copy(alpha = 0.88f)
                        )
                        if (state.settings.photonicEngineEnabled) {
                            Text(
                                text = "HDR",
                                style = NoktTextStyles.TelemetrySmall.copy(fontWeight = FontWeight.Bold),
                                color = Color.White
                            )
                        }
                        if (state.settings.logVideoProfileEnabled && isVideoLikeMode) {
                            Text(
                                text = "LOG",
                                style = NoktTextStyles.TelemetrySmall.copy(fontWeight = FontWeight.Bold),
                                color = NoktColors.AccentManualAmber
                            )
                        }
                        if (t.shakeWarning) {
                            Icon(
                                Icons.Filled.WarningAmber,
                                contentDescription = "Hold steady",
                                tint = NoktColors.AccentManualAmber,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                } else if (!quickTrayExpanded && activeMode == CameraDeckMode.NIGHT) {
                    Text(
                        text = "Night · 6-Frame",
                        style = NoktTextStyles.TelemetrySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 12.dp)
                    )
                } else if (!quickTrayExpanded && activeMode == CameraDeckMode.SLOMO) {
                    val sloFps = (state.activeCapabilities?.maxSlowMoFps ?: 60).coerceAtMost(120)
                    Text(
                        text = "Slo-Mo · ${sloFps}fps",
                        style = NoktTextStyles.TelemetrySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 12.dp)
                    )
                }

                // In-App Floating Optical HUD Status Banner
                OpticalHudBanner(
                    message = hudMessage,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 38.dp)
                )

                // Zero-Clutter Live QR Code Liquid Glass Pill
                state.detectedQr?.let { qr ->
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 42.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(NoktColors.LiquidGlassActiveFill)
                            .border(0.65.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(999.dp))
                            .clickable {
                                if (qr.isUrl) {
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(qr.rawValue))) }
                                } else {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("QR Code", qr.rawValue))
                                    hudMessage = "Copied QR text"
                                }
                                viewModel.dismissQrBanner()
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.QrCode2, contentDescription = "QR", tint = Color.White, modifier = Modifier.size(16.dp))
                        Text(qr.displayLabel, style = NoktTextStyles.TelemetrySmall, color = Color.White, maxLines = 1)
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Dismiss",
                            tint = NoktColors.TextSecondary,
                            modifier = Modifier.size(14.dp).clickable { viewModel.dismissQrBanner() }
                        )
                    }
                }

                // Live Pro Exposure Scope (Luma / RGB / Waveform)
                if (histogramShown && !quickTrayExpanded) {
                    LiveHistogramWidget(
                        data = state.histogram,
                        mode = state.settings.histogramMode,
                        onToggleMode = { viewModel.cycleHistogramMode() },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 12.dp, top = 36.dp)
                    )
                }

                // Subtle Night / Long-Exposure Status Caption (progress arc is drawn cleanly on the shutter ring!)
                if (state.isNightCapturing || state.isLongExposureRunning) {
                    GlassPill(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 42.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (state.isLongExposureRunning) {
                                "${state.settings.longExposureStyle.label} · ${(state.longExposureProgress * 100).toInt()}%"
                            } else {
                                "Hold steady · Night capture"
                            },
                            style = NoktTextStyles.TelemetrySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White
                        )
                    }
                }

                // Bottom-of-viewfinder Floating Controls (Portrait f-stop / Long Exp / Rack Focus + Caliber Zoom + LUT Trigger)
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (activeMode == CameraDeckMode.PORTRAIT && !state.zoomCaliberExpanded) {
                        val stops = listOf(1.4f, 2.0f, 2.8f, 4.0f, 5.6f, 8.0f)
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(NoktColors.LiquidGlassFill)
                                .border(0.6.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(999.dp))
                                .padding(horizontal = 5.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            stops.forEach { f ->
                                val selected = abs(state.settings.portraitApertureF - f) < 0.2f
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (selected) Color(0x8832323A) else Color.Transparent)
                                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                                            if (state.settings.hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            viewModel.setPortraitAperture(f)
                                        }
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = String.format(Locale.US, "f/%.1f", f),
                                        style = NoktTextStyles.TelemetrySmall.copy(
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                        ),
                                        color = if (selected) Color.White else Color.White.copy(alpha = 0.65f)
                                    )
                                }
                            }
                        }
                    } else if (activeMode == CameraDeckMode.LONG_EXP && !state.zoomCaliberExpanded && !state.isLongExposureRunning) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(NoktColors.LiquidGlassFill)
                                .border(0.6.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(999.dp))
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LongExposureStyle.entries.forEach { style ->
                                val sel = state.settings.longExposureStyle == style
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (sel) Color(0x8832323A) else Color.Transparent)
                                        .clickable { viewModel.setLongExposureStyle(style) }
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        style.label,
                                        style = NoktTextStyles.TelemetrySmall.copy(fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium),
                                        color = if (sel) Color.White else Color.White.copy(alpha = 0.68f)
                                    )
                                }
                            }
                            LongExposureDuration.entries.forEach { dur ->
                                val sel = state.settings.longExposureDuration == dur
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (sel) Color(0x8832323A) else Color.Transparent)
                                        .clickable { viewModel.setLongExposureDuration(dur) }
                                        .padding(horizontal = 7.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        dur.label,
                                        style = NoktTextStyles.TelemetrySmall.copy(fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal),
                                        color = if (sel) Color.White else NoktColors.TextSecondary
                                    )
                                }
                            }
                        }
                    } else if (isProUi && activeMode == CameraDeckMode.VIDEO && state.activeCapabilities?.supportsManualFocus == true && !state.zoomCaliberExpanded) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(NoktColors.LiquidGlassFill)
                                .border(0.6.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(999.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Rack", style = NoktTextStyles.TelemetrySmall, color = NoktColors.TextSecondary)
                            Text(
                                text = "A",
                                style = NoktTextStyles.TelemetrySmall.copy(fontWeight = FontWeight.Bold),
                                color = if (state.rackFocusA != null) NoktColors.AccentManualAmber else Color.White,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0x552E2E36))
                                    .clickable { viewModel.setRackFocusPointA() }
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                            Text(
                                text = "B",
                                style = NoktTextStyles.TelemetrySmall.copy(fontWeight = FontWeight.Bold),
                                color = if (state.rackFocusB != null) NoktColors.AccentManualAmber else Color.White,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color(0x552E2E36))
                                    .clickable { viewModel.setRackFocusPointB() }
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                            Text(
                                text = state.rackFocusDuration.label,
                                style = NoktTextStyles.TelemetrySmall,
                                color = NoktColors.TextSilver,
                                modifier = Modifier.clickable { viewModel.cycleRackFocusDuration() }.padding(horizontal = 4.dp)
                            )
                            if (state.rackFocusA != null && state.rackFocusB != null) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color.White)
                                        .clickable(enabled = !state.isPullingRackFocus) {
                                            val cur = state.manualState.manualFocusNormalized ?: 0f
                                            val closerToA = abs(cur - (state.rackFocusA ?: 0f)) <= abs(cur - (state.rackFocusB ?: 1f))
                                            viewModel.pullRackFocus(toPointB = closerToA)
                                        }
                                        .padding(horizontal = 9.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = if (state.isPullingRackFocus) "Pulling" else "A↔B",
                                        style = NoktTextStyles.TelemetrySmall.copy(fontWeight = FontWeight.Bold),
                                        color = Color.Black
                                    )
                                }
                            }
                        }
                    }

                    Box(modifier = Modifier.fillMaxWidth()) {
                        val rearPills = state.lensConfig?.rearPills.orEmpty()
                        if (rearPills.isNotEmpty() && state.activeLens?.isFront != true) {
                            val caps = state.activeCapabilities
                            CaliberZoomControl(
                                rearPills = rearPills,
                                activeLensId = state.activeLens?.id,
                                currentZoom = state.currentZoomRatio,
                                minZoom = caps?.zoomRatioRange?.start ?: 1.0f,
                                maxZoom = caps?.zoomRatioRange?.endInclusive ?: 5.0f,
                                baseFocal35mm = caps?.focalLength35mmEq ?: 26,
                                expanded = state.zoomCaliberExpanded,
                                hapticsEnabled = state.settings.hapticsEnabled,
                                onSelectPreset = { viewModel.selectLens(it) },
                                onContinuousZoom = { viewModel.setContinuousZoom(it) },
                                onSetExpanded = { viewModel.setZoomCaliberExpanded(it) },
                                modifier = Modifier.align(Alignment.BottomCenter)
                            )
                        }

                        if (!state.zoomCaliberExpanded && !state.isRecordingVideo) {
                            val hasActiveLut = state.settings.selectedLutId != BuiltInLuts.NONE.id
                            val isFilterDrawerOpen = activeMode == CameraDeckMode.FILTERS || filterDrawerOpenInSimple
                            LiquidGlassCircleButton(
                                onClick = {
                                    if (state.settings.hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    if (isProUi) {
                                        activeMode = if (activeMode == CameraDeckMode.FILTERS) CameraDeckMode.PHOTO else CameraDeckMode.FILTERS
                                    } else {
                                        filterDrawerOpenInSimple = !filterDrawerOpenInSimple
                                    }
                                },
                                size = 38.dp,
                                active = isFilterDrawerOpen || hasActiveLut,
                                modifier = Modifier.align(Alignment.CenterEnd)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.FilterVintage,
                                    contentDescription = "3D LUT Filters",
                                    tint = if (isFilterDrawerOpen || hasActiveLut) Color.White else Color.White.copy(alpha = 0.78f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                SelfTimerCountdownOverlay(secondsRemaining = state.timerCountdownSec, modifier = Modifier.fillMaxSize())

                // Subtle frosted optical transition pulse during discrete physical lens switch
                // (paired with real-time GPU optical scale glide inside ViewfinderRenderer!)
                androidx.compose.animation.AnimatedVisibility(
                    visible = state.lensSwitchVeilVisible,
                    enter = fadeIn(tween(55)),
                    exit = fadeOut(tween(150)),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0x52070709))
                    )
                }

                // Crisp 60ms leaf-shutter curtain flash
                androidx.compose.animation.AnimatedVisibility(
                    visible = state.shutterBlinkVisible,
                    enter = fadeIn(tween(15)),
                    exit = fadeOut(tween(45)),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(modifier = Modifier.fillMaxSize().background(Color.Black))
                }

                state.cameraError?.let { errorMsg ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(NoktColors.ScrimDark)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        RangefinderCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(22.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text("Camera Unavailable", style = MaterialTheme.typography.titleMedium, color = Color.White)
                                Text(errorMsg, style = MaterialTheme.typography.bodySmall, color = NoktColors.TextSecondary)
                                Button(
                                    onClick = { viewModel.retryCamera() },
                                    shape = RoundedCornerShape(999.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
                                ) {
                                    Text("Retry Camera", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }

            // 3. CONTEXTUAL DRAWERS (Pro Dial Bar / Film LUT Vault)
            ProDialBar(
                visible = isProUi && activeMode == CameraDeckMode.PRO && !state.isRecordingVideo,
                capabilities = state.activeCapabilities,
                manualState = state.manualState,
                hapticsEnabled = state.settings.hapticsEnabled,
                onUpdateManual = { viewModel.updateManualState(it) }
            )

            LutStripBar(
                visible = (activeMode == CameraDeckMode.FILTERS || filterDrawerOpenInSimple) && !state.isRecordingVideo,
                presets = state.presets,
                recipes = state.recipes,
                selectedLutId = state.settings.selectedLutId,
                isProUnlocked = state.entitlements.canUseAllLuts,
                lutIntensity = state.settings.lutIntensity,
                halationAmount = state.settings.halationAmount,
                grainAmount = state.settings.grainAmount,
                vignetteAmount = state.settings.vignetteAmount,
                splitCompareActive = state.splitComparePosition > 0.01f,
                hapticsEnabled = state.settings.hapticsEnabled,
                onSelectLut = { viewModel.selectLut(it) },
                onApplyRecipe = { viewModel.applyRecipe(it) },
                onRequestSaveRecipe = {
                    recipeNameDraft = ""
                    showSaveRecipeSheet = true
                },
                onToggleSplitCompare = { viewModel.toggleSplitCompare() },
                onImportCustomLut = {
                    if (viewModel.requestCustomLutImport()) cubePickerLauncher.launch(arrayOf("*/*"))
                },
                onChangeLutIntensity = { viewModel.setLutIntensity(it) },
                onChangeHalation = { viewModel.setHalation(it) },
                onChangeGrain = { viewModel.setGrain(it) },
                onChangeVignette = { viewModel.setVignette(it) }
            )

            // 4 & 5. DIRECTLY DRAGGABLE MODE CAROUSEL + MECHANICAL LIQUID GLASS SHUTTER DECK
            // Extracted as its own @Composable so Android ART JIT-compiles ViewfinderScreen at 120fps!
            ViewfinderBottomDeck(
                state = state,
                activeMode = activeMode,
                visibleModes = visibleModes,
                isVideoLikeMode = isVideoLikeMode,
                thumbPulse = thumbPulse,
                flipSpinCount = flipSpinCount,
                onSelectMode = selectDeckMode,
                onToggleVideoPause = { viewModel.toggleVideoPause() },
                onOpenGallery = onOpenGallery,
                onPrimaryShutter = triggerPrimaryShutter,
                onBurstCapture = { viewModel.captureBurstThreeShots() },
                onVideoSnapshot = { viewModel.captureVideoSnapshot() },
                onFlipCamera = {
                    flipSpinCount++
                    viewModel.toggleFrontRearCamera()
                }
            )
        }

        // OVERLAY SIBLING (COMPLETELY OUTSIDE VIEWFINDER GESTURE CONTAINER!):
        // Tapping outside dismisses; scrolling/tapping inside can NEVER trigger viewfinder mode swipe!
        AnimatedVisibility(
            visible = quickTrayExpanded && !state.isRecordingVideo,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(120)),
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 52.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.34f))
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { quickTrayExpanded = false })
                    }
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .pointerInput(Unit) {
                            // Absorb all touch/drag events inside the tray so nothing leaks beneath
                            detectTapGestures(onTap = {})
                        }
                ) {
                    LiquidGlassQuickTray(
                        state = state,
                        isProUi = isProUi,
                        isVideoMode = isVideoLikeMode,
                        isTimelapse = activeMode == CameraDeckMode.TIMELAPSE,
                        isSlowMo = activeMode == CameraDeckMode.SLOMO,
                        onToggleHdr = { viewModel.togglePhotonicEngine() },
                        onCycleTimer = { viewModel.cycleTimerMode() },
                        onCyclePhotoQuality = { viewModel.cyclePhotoQualityTier() },
                        onCycleAspectRatio = { viewModel.cycleCaptureAspectRatio() },
                        onCycleVideoQuality = { viewModel.cycleVideoQuality() },
                        onCycleFormat = { viewModel.cycleCaptureFormat() },
                        onToggleAutoFrame = { viewModel.toggleAutoFrame() },
                        onCycleGrid = { viewModel.cycleGridMode() },
                        onTogglePeaking = { viewModel.toggleFocusPeaking() },
                        onCycleAnamorphic = { viewModel.cycleAnamorphicLens() },
                        onToggleLog = { viewModel.toggleLogVideoProfile() },
                        onRecallBank = { viewModel.recallMemoryBank(it) },
                        onSaveBank = { viewModel.saveCurrentToMemoryBank(it) }
                    )
                }
            }
        }

        // Front-Camera Warm AMOLED Screen Fill-Flash Overlay
        AnimatedVisibility(
            visible = state.frontScreenFlashActive,
            enter = fadeIn(tween(45)),
            exit = fadeOut(tween(120)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize().background(Color(0xFFFFF4E6)))
        }
    }

    // iOS 26 Liquid Glass Bottom Sheet for Saving Film Recipes (replaces chunky AlertDialog!)
    if (showSaveRecipeSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSaveRecipeSheet = false },
            containerColor = NoktColors.SurfaceElevated,
            contentColor = Color.White
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Save Film Recipe", style = MaterialTheme.typography.titleMedium, color = Color.White)
                Text(
                    "Saves your active 3D LUT, intensity, halation, grain, and vignette for instant one-tap recall.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NoktColors.TextSecondary
                )
                OutlinedTextField(
                    value = recipeNameDraft,
                    onValueChange = { recipeNameDraft = it },
                    placeholder = { Text("e.g. Rainy Night 400", color = NoktColors.TextTertiary) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.White,
                        unfocusedBorderColor = NoktColors.BorderHairline,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
                Button(
                    onClick = {
                        viewModel.saveCurrentAsRecipe(recipeNameDraft)
                        showSaveRecipeSheet = false
                    },
                    enabled = recipeNameDraft.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
                ) {
                    Text("Save Recipe", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold))
                }
            }
        }
    }
}

/**
 * Extracted Bottom Mode Carousel + Liquid Glass Shutter Deck (keeps ViewfinderScreen below ART's JIT limit
 * so the entire viewfinder UI compiles to native code and runs smoothly at 60–120fps!).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ViewfinderBottomDeck(
    state: ViewfinderUiState,
    activeMode: CameraDeckMode,
    visibleModes: List<CameraDeckMode>,
    isVideoLikeMode: Boolean,
    thumbPulse: Boolean,
    flipSpinCount: Int,
    onSelectMode: (CameraDeckMode) -> Unit,
    onToggleVideoPause: () -> Unit,
    onOpenGallery: () -> Unit,
    onPrimaryShutter: () -> Unit,
    onBurstCapture: () -> Unit,
    onVideoSnapshot: () -> Unit,
    onFlipCamera: () -> Unit
) {
    val view = LocalView.current
    val latestActiveMode = rememberUpdatedState(activeMode)
    val latestHaptics = rememberUpdatedState(state.settings.hapticsEnabled)
    val latestOnSelectMode = rememberUpdatedState(onSelectMode)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(NoktColors.BackgroundCamera)
            .padding(top = 12.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        val activeIdx = visibleModes.indexOf(activeMode).coerceAtLeast(0)
        val slotWidth = 84.dp
        var carouselDragAccum by remember { mutableFloatStateOf(0f) }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .pointerInput(visibleModes, state.isRecordingVideo) {
                    if (state.isRecordingVideo) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { carouselDragAccum = 0f },
                        onDragEnd = { carouselDragAccum = 0f },
                        onHorizontalDrag = { _, dragAmount ->
                            carouselDragAccum += dragAmount
                            val threshold = 76f
                            if (abs(carouselDragAccum) >= threshold) {
                                val delta = if (carouselDragAccum < 0f) 1 else -1
                                carouselDragAccum = 0f
                                val cur = visibleModes.indexOf(latestActiveMode.value).coerceAtLeast(0)
                                val nextIdx = (cur + delta).coerceIn(0, visibleModes.lastIndex)
                                if (nextIdx != cur) {
                                    if (latestHaptics.value) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    latestOnSelectMode.value(visibleModes[nextIdx])
                                }
                            }
                        }
                    )
                }
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(78.dp)
                    .height(28.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0x1FFFFFFF))
                    .border(0.5.dp, Color(0x24FFFFFF), RoundedCornerShape(999.dp))
            )

            val targetOffsetX = (maxWidth / 2f) - (slotWidth * activeIdx) - (slotWidth / 2f)
            val animatedOffsetX by animateDpAsState(
                targetValue = targetOffsetX,
                animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
                label = "modeCarouselOffset"
            )

            Row(
                modifier = Modifier
                    .wrapContentWidth(unbounded = true, align = Alignment.Start)
                    .offset(x = animatedOffsetX)
                    .align(Alignment.CenterStart),
                verticalAlignment = Alignment.CenterVertically
            ) {
                visibleModes.forEach { mode ->
                    val selected = mode == activeMode
                    val labelColor by animateColorAsState(
                        targetValue = when {
                            selected -> Color.White
                            state.isRecordingVideo -> NoktColors.TextTertiary
                            else -> Color.White.copy(alpha = 0.54f)
                        },
                        animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
                        label = "modeLabelColor"
                    )
                    Box(
                        modifier = Modifier
                            .width(slotWidth)
                            .height(28.dp)
                            .clickable(
                                enabled = !state.isRecordingVideo,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                if (state.settings.hapticsEnabled) {
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                                onSelectMode(mode)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = if (selected) 12.5.sp else 11.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                letterSpacing = 0.1.sp
                            ),
                            color = labelColor,
                            maxLines = 1
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to NoktColors.BackgroundCamera,
                            0.15f to Color.Transparent,
                            0.85f to Color.Transparent,
                            1.0f to NoktColors.BackgroundCamera
                        )
                    )
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 36.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (state.isRecordingVideo) {
                LiquidGlassCircleButton(
                    onClick = {
                        if (state.settings.hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onToggleVideoPause()
                    },
                    size = 50.dp
                ) {
                    Icon(
                        imageVector = if (state.isRecordingPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                        contentDescription = "Pause / Resume",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
            } else {
                val thumbScale by animateFloatAsState(
                    targetValue = if (thumbPulse) 1.12f else 1f,
                    animationSpec = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium),
                    label = "galleryThumbPulse"
                )
                Box(
                    modifier = Modifier
                        .size(50.dp)
                        .scale(thumbScale)
                        .clip(RoundedCornerShape(14.dp))
                        .background(NoktColors.SurfaceInteractive)
                        .border(0.75.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(14.dp))
                        .clickable {
                            if (state.settings.hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            onOpenGallery()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val shot = state.lastShot
                    if (shot != null && !shot.previewBitmap.isRecycled) {
                        Image(
                            bitmap = shot.previewBitmap.asImageBitmap(),
                            contentDescription = "Open Reticle Gallery",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.PhotoLibrary,
                            contentDescription = "Open Reticle Gallery",
                            tint = NoktColors.TextSilver,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            val shutterInteraction = remember { MutableInteractionSource() }
            val shutterPressed by shutterInteraction.collectIsPressedAsState()
            val shutterScale by animateFloatAsState(
                targetValue = when {
                    shutterPressed -> 0.89f
                    state.isCapturing -> 0.93f
                    else -> 1f
                },
                animationSpec = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium),
                label = "shutterScale"
            )
            val innerSize by animateDpAsState(
                targetValue = when {
                    (isVideoLikeMode && state.isRecordingVideo) || state.isLongExposureRunning -> 28.dp
                    isVideoLikeMode -> 58.dp
                    else -> 60.dp
                },
                animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
                label = "innerShutterSize"
            )
            val innerRadius by animateDpAsState(
                targetValue = if ((isVideoLikeMode && state.isRecordingVideo) || state.isLongExposureRunning) 8.dp else 32.dp,
                animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
                label = "innerShutterRadius"
            )
            val innerColor by animateColorAsState(
                targetValue = when {
                    isVideoLikeMode -> NoktColors.AccentOpticalRed
                    state.isLongExposureRunning -> NoktColors.AccentManualAmber
                    else -> Color.White
                },
                animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
                label = "innerShutterColor"
            )

            Box(
                modifier = Modifier
                    .size(76.dp)
                    .scale(shutterScale)
                    .combinedClickable(
                        enabled = !state.isCapturing || state.isLongExposureRunning,
                        interactionSource = shutterInteraction,
                        indication = null,
                        onClick = {
                            if (state.settings.hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                            onPrimaryShutter()
                        },
                        onLongClick = {
                            if (!isVideoLikeMode && activeMode != CameraDeckMode.LONG_EXP) {
                                if (state.settings.hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                onBurstCapture()
                            }
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokeW = 3.2.dp.toPx()
                    val inset = strokeW / 2f
                    val arcSize = androidx.compose.ui.geometry.Size(size.width - strokeW, size.height - strokeW)
                    drawArc(
                        brush = Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = 0.88f), Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.72f))
                        ),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokeW)
                    )
                    val progress = when {
                        state.isLongExposureRunning -> state.longExposureProgress
                        state.isNightCapturing -> 0.75f
                        state.isCapturing -> 0.45f
                        else -> 0f
                    }
                    if (progress > 0.01f) {
                        drawArc(
                            color = NoktColors.AccentManualAmber,
                            startAngle = -90f,
                            sweepAngle = progress * 360f,
                            useCenter = false,
                            topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = strokeW + 0.8.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(innerSize)
                        .clip(RoundedCornerShape(innerRadius))
                        .background(innerColor)
                )
            }

            if (state.isRecordingVideo) {
                LiquidGlassCircleButton(
                    onClick = {
                        if (state.settings.hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        onVideoSnapshot()
                    },
                    size = 50.dp
                ) {
                    Icon(Icons.Filled.CameraAlt, contentDescription = "Video Snapshot", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            } else {
                val hasFront = state.lensConfig?.frontLens != null
                val flipRotation by animateFloatAsState(
                    targetValue = flipSpinCount * 180f,
                    animationSpec = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow),
                    label = "cameraFlipSpin"
                )
                LiquidGlassCircleButton(
                    onClick = {
                        if (state.settings.hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        onFlipCamera()
                    },
                    size = 50.dp,
                    enabled = hasFront
                ) {
                    Icon(
                        imageVector = Icons.Filled.Cameraswitch,
                        contentDescription = "Switch Front/Rear Camera",
                        tint = if (hasFront) Color.White else NoktColors.TextTertiary,
                        modifier = Modifier
                            .size(22.dp)
                            .rotate(flipRotation)
                    )
                }
            }
        }
    }
}

/**
 * ColorOS 17 Living Flow Top Bar:
 * - Far Left: compact 36dp Simple / Pro toggle button (`S` / `PRO`) + Flash button
 * - Far Right: Mirror (when front lens active) + Settings + Dropdown Arrow (`⌄`) in top-right corner!
 */
@Composable
private fun LiquidGlassTopBar(
    state: ViewfinderUiState,
    isProUi: Boolean,
    isVideoMode: Boolean,
    quickTrayExpanded: Boolean,
    onToggleExperience: () -> Unit,
    onToggleQuickTray: () -> Unit,
    onCycleFlash: () -> Unit,
    onToggleMirrorFront: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val chevronRot by animateFloatAsState(
        targetValue = if (quickTrayExpanded) 180f else 0f,
        animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium),
        label = "quickTrayChevron"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .background(NoktColors.BackgroundCamera)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // FAR LEFT: Small compact Simple / Pro Mode Button + Flash
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            LiquidGlassCircleButton(
                onClick = onToggleExperience,
                size = 36.dp,
                active = isProUi,
                activeTint = Color.White,
                enabled = !state.isRecordingVideo
            ) {
                Text(
                    text = if (isProUi) "PRO" else "S",
                    style = NoktTextStyles.TelemetrySmall.copy(
                        fontSize = if (isProUi) 9.5.sp else 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.2.sp
                    ),
                    color = Color.White
                )
            }

            if (state.activeCapabilities?.hasFlash == true || state.activeLens?.isFront == true) {
                LiquidGlassCircleButton(
                    onClick = onCycleFlash,
                    size = 34.dp,
                    active = state.flashMode != FlashMode.OFF
                ) {
                    val icon = when {
                        isVideoMode && state.flashMode == FlashMode.TORCH -> Icons.Filled.FlashlightOn
                        state.flashMode == FlashMode.AUTO -> Icons.Filled.FlashAuto
                        state.flashMode == FlashMode.ON || state.flashMode == FlashMode.TORCH -> Icons.Filled.FlashOn
                        else -> Icons.Filled.FlashOff
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = "Flash",
                        tint = if (state.flashMode != FlashMode.OFF) Color.White else Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // FAR RIGHT: Front Mirror (front lens) + Settings + Dropdown Menu Arrow (⌄) in TOP-RIGHT CORNER!
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (state.activeLens?.isFront == true) {
                LiquidGlassCircleButton(
                    onClick = onToggleMirrorFront,
                    size = 34.dp,
                    active = state.settings.mirrorFrontCamera
                ) {
                    Icon(
                        imageVector = Icons.Filled.Flip,
                        contentDescription = "Mirror Front Camera",
                        tint = if (state.settings.mirrorFrontCamera) Color.White else Color.White.copy(alpha = 0.68f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            LiquidGlassCircleButton(
                onClick = onOpenSettings,
                size = 34.dp,
                enabled = !state.isRecordingVideo
            ) {
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = "Settings",
                    tint = if (state.isRecordingVideo) NoktColors.TextTertiary else Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(16.dp)
                )
            }
            LiquidGlassCircleButton(
                onClick = onToggleQuickTray,
                size = 34.dp,
                active = quickTrayExpanded,
                enabled = !state.isRecordingVideo
            ) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = "Quick Controls",
                    tint = Color.White,
                    modifier = Modifier
                        .size(19.dp)
                        .rotate(chevronRot)
                )
            }
        }
    }
}

/**
 * ColorOS 17 Liquid Glass Quick-Settings Tray (2-Row Icon Tile Grid — Zero Accidental Swipes!):
 * Renders clean, spacious glass tiles in a structured grid so every quick setting is 1 tap away.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LiquidGlassQuickTray(
    state: ViewfinderUiState,
    isProUi: Boolean,
    isVideoMode: Boolean,
    isTimelapse: Boolean,
    isSlowMo: Boolean,
    onToggleHdr: () -> Unit,
    onCycleTimer: () -> Unit,
    onCyclePhotoQuality: () -> Unit,
    onCycleAspectRatio: () -> Unit,
    onCycleVideoQuality: () -> Unit,
    onCycleFormat: () -> Unit,
    onToggleAutoFrame: () -> Unit,
    onCycleGrid: () -> Unit,
    onTogglePeaking: () -> Unit,
    onCycleAnamorphic: () -> Unit,
    onToggleLog: () -> Unit,
    onRecallBank: (Int) -> Unit,
    onSaveBank: (Int) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.verticalGradient(listOf(Color(0xEB1D1D25), Color(0xE6131319))))
            .border(0.65.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(22.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Row 1: Primary Quick Tiles (4 equal columns)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!isVideoMode) {
                QuickTileButton(
                    label = "HDR",
                    value = if (state.settings.photonicEngineEnabled) "On" else "Off",
                    active = state.settings.photonicEngineEnabled,
                    onClick = onToggleHdr,
                    modifier = Modifier.weight(1f)
                )
                QuickTileButton(
                    label = "Timer",
                    value = if (state.timerMode == TimerMode.OFF) "Off" else state.timerMode.label,
                    active = state.timerMode != TimerMode.OFF,
                    onClick = onCycleTimer,
                    modifier = Modifier.weight(1f)
                )
                val caps = state.activeCapabilities
                val mpLabel = if (caps != null) caps.formatMegapixels(caps.resolveJpegSize(state.settings.photoQualityTier)) else state.settings.photoQualityTier.label
                QuickTileButton(
                    label = "Quality",
                    value = mpLabel,
                    active = state.settings.photoQualityTier == com.nokt.camera.camera.PhotoQualityTier.MAX,
                    onClick = onCyclePhotoQuality,
                    modifier = Modifier.weight(1f)
                )
            } else {
                val vidLabel = when {
                    isTimelapse -> "TL ${state.settings.timelapseInterval.label}"
                    isSlowMo -> "Slo-Mo"
                    else -> state.settings.videoQuality.label
                }
                QuickTileButton(
                    label = "Video",
                    value = vidLabel,
                    active = true,
                    onClick = { if (!isSlowMo) onCycleVideoQuality() },
                    modifier = Modifier.weight(1f)
                )
                if (isProUi) {
                    QuickTileButton(
                        label = "Flat Log",
                        value = if (state.settings.logVideoProfileEnabled) "On" else "Off",
                        active = state.settings.logVideoProfileEnabled,
                        onClick = onToggleLog,
                        modifier = Modifier.weight(1f)
                    )
                    QuickTileButton(
                        label = "Peaking",
                        value = if (state.settings.focusPeakingEnabled) "On" else "Off",
                        active = state.settings.focusPeakingEnabled,
                        onClick = onTogglePeaking,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            val gridActive = state.settings.gridMode != GridOverlayMode.OFF
            QuickTileButton(
                label = "Grid",
                value = if (gridActive) state.settings.gridMode.label else "Off",
                active = gridActive,
                onClick = onCycleGrid,
                modifier = Modifier.weight(1f)
            )
        }

        // Row 2 (Pro Mode): Format / EXIF Frame / Anamorphic
        if (isProUi) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!isVideoMode) {
                    val ratioActive = state.settings.captureAspectRatio != com.nokt.camera.camera.CaptureAspectRatio.NATIVE_4_3
                    QuickTileButton(
                        label = "Ratio",
                        value = state.settings.captureAspectRatio.label,
                        active = ratioActive,
                        onClick = onCycleAspectRatio,
                        modifier = Modifier.weight(1f)
                    )
                    QuickTileButton(
                        label = "Format",
                        value = state.settings.captureFormat.label,
                        active = state.settings.captureFormat.requiresPro,
                        onClick = onCycleFormat,
                        modifier = Modifier.weight(1f)
                    )
                    QuickTileButton(
                        label = "Frame",
                        value = if (state.settings.autoApplyFrameOnCapture) "On" else "Off",
                        active = state.settings.autoApplyFrameOnCapture,
                        onClick = onToggleAutoFrame,
                        modifier = Modifier.weight(1f)
                    )
                }
                val anaOn = state.settings.anamorphicLens != AnamorphicLens.OFF
                QuickTileButton(
                    label = "Anamorphic",
                    value = if (anaOn) state.settings.anamorphicLens.label else "Off",
                    active = anaOn,
                    onClick = onCycleAnamorphic,
                    modifier = Modifier.weight(1f)
                )
            }

            // Custom Memory Banks C1 / C2 / C3
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Memory Banks · Hold to save",
                    style = NoktTextStyles.TelemetrySmall.copy(fontSize = 10.5.sp),
                    color = NoktColors.TextSecondary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (slot in 1..3) {
                        val saved = state.memoryBanks.containsKey(slot)
                        val active = state.activeMemoryBankSlot == slot
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) Color.White else Color(0xFF262630))
                                .combinedClickable(
                                    onClick = { onRecallBank(slot) },
                                    onLongClick = { onSaveBank(slot) }
                                )
                                .padding(horizontal = 11.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "C$slot",
                                style = NoktTextStyles.TelemetrySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = when {
                                    active -> Color.Black
                                    saved -> Color.White
                                    else -> NoktColors.TextSecondary
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickTileButton(
    label: String,
    value: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) Color(0x38FFFFFF) else Color(0xFF21212A))
            .border(
                width = 0.6.dp,
                color = if (active) Color(0x52FFFFFF) else Color(0x14FFFFFF),
                shape = RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = NoktTextStyles.TelemetrySmall.copy(fontSize = 10.sp),
            color = if (active) Color.White.copy(alpha = 0.80f) else NoktColors.TextSecondary,
            maxLines = 1
        )
        Text(
            text = value,
            style = NoktTextStyles.Telemetry.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
            color = Color.White,
            maxLines = 1
        )
    }
}

private class RecordableEs3ConfigChooser : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        val recordableAttribs = intArrayOf(
            EGL10.EGL_RED_SIZE, 8,
            EGL10.EGL_GREEN_SIZE, 8,
            EGL10.EGL_BLUE_SIZE, 8,
            EGL10.EGL_ALPHA_SIZE, 8,
            EGL10.EGL_RENDERABLE_TYPE, 0x0040,
            0x3142, 1,
            EGL10.EGL_NONE
        )
        val fallbackAttribs = intArrayOf(
            EGL10.EGL_RED_SIZE, 8,
            EGL10.EGL_GREEN_SIZE, 8,
            EGL10.EGL_BLUE_SIZE, 8,
            EGL10.EGL_ALPHA_SIZE, 8,
            EGL10.EGL_RENDERABLE_TYPE, 0x0040,
            EGL10.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        if (egl.eglChooseConfig(display, recordableAttribs, configs, 1, num) && num[0] > 0 && configs[0] != null) {
            return configs[0]!!
        }
        egl.eglChooseConfig(display, fallbackAttribs, configs, 1, num)
        return configs[0] ?: error("No OpenGL ES 3.0 EGLConfig available")
    }
}
