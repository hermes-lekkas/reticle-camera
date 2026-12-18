package com.nokt.camera.ui.settings

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.FilterFrames
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.HdrOn
import androidx.compose.material.icons.filled.Lens
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.vector.ImageVector
import com.nokt.camera.ui.components.ReticleSwitch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nokt.camera.BuildConfig
import com.nokt.camera.camera.AnamorphicLens
import com.nokt.camera.camera.AudioInputSource
import com.nokt.camera.camera.CameraUiExperience
import com.nokt.camera.camera.CaptureAspectRatio
import com.nokt.camera.camera.FocusPeakingColor
import com.nokt.camera.camera.HistogramMode
import com.nokt.camera.camera.JpegQualityPreset
import com.nokt.camera.camera.NightStackDepth
import com.nokt.camera.camera.PhotoQualityTier
import com.nokt.camera.camera.ProOutputFormat
import com.nokt.camera.camera.TimelapseInterval
import com.nokt.camera.camera.VideoBitrateTier
import com.nokt.camera.camera.VideoCodecChoice
import com.nokt.camera.camera.VideoQualityPreset
import com.nokt.camera.frame.FrameTemplate
import com.nokt.camera.gl.LutSource
import com.nokt.camera.licensing.LicenseRepository
import com.nokt.camera.storage.CustomLutStore
import com.nokt.camera.storage.FilmRecipeStore
import com.nokt.camera.storage.LocationHelper
import com.nokt.camera.storage.SettingsStore
import com.nokt.camera.storage.UserSettings
import com.nokt.camera.ui.theme.NoktColors
import com.nokt.camera.ui.theme.NoktTextStyles
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    settingsStore: SettingsStore,
    licenseRepository: LicenseRepository,
    customLutStore: CustomLutStore,
    filmRecipeStore: FilmRecipeStore,
    onOpenProSheet: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by settingsStore.settingsFlow.collectAsState(initial = UserSettings())
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants.values.any { it }
        scope.launch { settingsStore.updateGpsGeotagging(granted) }
    }
    val entitlements by licenseRepository.entitlements.collectAsState()
    val presets by customLutStore.presets.collectAsState()
    val recipes by filmRecipeStore.recipesFlow.collectAsState(initial = emptyList())
    val customPresets = presets.filter { it.source == LutSource.CUSTOM_FILE }
    val customRecipes = recipes.filter { !it.isBuiltIn }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NoktColors.BackgroundPure)
            .safeDrawingPadding()
    ) {
        // Sleek Apple / ColorOS Settings Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = NoktColors.TextPrimary
                    )
                }
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 21.sp
                    ),
                    color = NoktColors.TextPrimary
                )
            }
            Text(
                text = "RETICLE",
                style = NoktTextStyles.TelemetrySmall.copy(letterSpacing = 2.2.sp),
                color = NoktColors.TextTertiary,
                modifier = Modifier.padding(end = 14.dp)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Spacer(modifier = Modifier.height(2.dp))

            // 0. HERO RETICLE PRO CARD (Machined Obsidian Metallic)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        Brush.linearGradient(listOf(Color(0xFF1D1D22), Color(0xFF0E0E11), Color(0xFF141418)))
                    )
                    .border(
                        BorderStroke(
                            0.75.dp,
                            Brush.linearGradient(listOf(Color(0x55FFFFFF), Color(0x18FFFFFF)))
                        ),
                        RoundedCornerShape(20.dp)
                    )
                    .clickable(onClick = onOpenProSheet)
                    .padding(18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (entitlements.isPro) "Reticle Pro" else "Unlock Reticle Pro",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = Color.White
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (entitlements.isPro) Color.White else Color(0xFF28282F))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = if (entitlements.isPro) "ACTIVE" else "€3.99",
                                    style = NoktTextStyles.TelemetrySmall.copy(
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = if (entitlements.isPro) Color.Black else Color.White
                                )
                            }
                        }
                        Text(
                            text = if (entitlements.isPro) {
                                "All 14 LUTs, RAW, Long Exp, Rack Focus, Log & Frames unlocked · Manage key"
                            } else if (BuildConfig.ALLOW_EXTERNAL_CHECKOUT) {
                                "One-time purchase · 14 LUTs, RAW, Long Exp, Rack Focus, Anamorphic & Frames"
                            } else {
                                "Activate your Reticle Pro license key"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = NoktColors.TextSecondary
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = NoktColors.TextSilver,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // 1. CAPTURE & OPTICS
            SettingsGroup(title = "Capture & Optics") {
                SegmentedSettingRow(
                    title = "Camera Interface Mode",
                    subtitle = "Simple (clean everyday iOS-style) or Pro (full cinema & manual studio)",
                    options = CameraUiExperience.entries,
                    selected = settings.uiExperience,
                    labelOf = { it.label },
                    onSelect = { scope.launch { settingsStore.updateUiExperience(it) } }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Photonic Engine (Smart HDR)",
                    subtitle = "Multi-frame HDR highlight fusion, 3-frame low-light stack & CAS detail",
                    icon = Icons.Filled.AutoAwesome,
                    checked = settings.photonicEngineEnabled,
                    onCheckedChange = { scope.launch { settingsStore.updatePhotonicEngine(it) } }
                )
                SettingsRowDivider()
                SegmentedSettingRow(
                    title = "Photo Resolution Quality",
                    subtitle = "Hardware-probed from minimum size up to full sensor maximum",
                    options = PhotoQualityTier.entries,
                    selected = settings.photoQualityTier,
                    labelOf = { it.label },
                    onSelect = { scope.launch { settingsStore.updatePhotoQualityTier(it) } }
                )
                SettingsRowDivider()
                SegmentedSettingRow(
                    title = "Capture Aspect Ratio",
                    subtitle = "Crops saved photos to match selected framing",
                    options = CaptureAspectRatio.entries,
                    selected = settings.captureAspectRatio,
                    labelOf = { it.label },
                    onSelect = { scope.launch { settingsStore.updateCaptureAspectRatio(it) } }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Mirror Front Camera",
                    subtitle = "Flip selfie preview, photos & video like a natural mirror",
                    icon = Icons.Filled.Flip,
                    checked = settings.mirrorFrontCamera,
                    onCheckedChange = { scope.launch { settingsStore.updateMirrorFrontCamera(it) } }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Exposure Bracketing (AEB)",
                    subtitle = "Captures -1, 0, and +1 EV frames automatically",
                    icon = Icons.Filled.CameraAlt,
                    checked = settings.aebBracketingEnabled,
                    onCheckedChange = { scope.launch { settingsStore.updateAebBracketing(it) } }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Mechanical Shutter Sound",
                    subtitle = "Subtle leaf-shutter click (off = Silent Street Mode)",
                    icon = Icons.Filled.Tune,
                    checked = settings.shutterSoundEnabled,
                    onCheckedChange = { scope.launch { settingsStore.updateShutterSound(it) } }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Tactile Dial Haptics",
                    subtitle = "Precision detent clicks on caliber zoom, dials & shutter",
                    icon = Icons.Filled.Vibration,
                    checked = settings.hapticsEnabled,
                    onCheckedChange = { scope.launch { settingsStore.updateHaptics(it) } }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Face & Eye AF Tracking",
                    subtitle = "Hardware face detection brackets in Photo, Portrait & Video",
                    icon = Icons.Filled.Face,
                    checked = settings.faceTrackingEnabled,
                    onCheckedChange = { scope.launch { settingsStore.updateFaceTracking(it) } }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Live QR & Barcode Scanner",
                    subtitle = "Floating zero-clutter pill when a QR code enters the frame",
                    icon = Icons.Filled.QrCode2,
                    checked = settings.qrScannerEnabled,
                    onCheckedChange = { scope.launch { settingsStore.updateQrScanner(it) } }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Tap-Anywhere Shutter",
                    subtitle = "Capture immediately on viewfinder tap in Photo / Portrait / Night",
                    icon = Icons.Filled.CameraAlt,
                    checked = settings.tapAnywhereShutter,
                    onCheckedChange = { scope.launch { settingsStore.updateTapAnywhereShutter(it) } }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "GPS Geotagging",
                    subtitle = "Embed GPS coordinates so photos appear on gallery maps",
                    icon = Icons.Filled.GpsFixed,
                    checked = settings.gpsGeotaggingEnabled,
                    onCheckedChange = { wantOn ->
                        if (wantOn && !LocationHelper.hasLocationPermission(context)) {
                            locationPermissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                    Manifest.permission.ACCESS_FINE_LOCATION
                                )
                            )
                        } else {
                            scope.launch { settingsStore.updateGpsGeotagging(wantOn) }
                        }
                    }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Strip EXIF Metadata (Privacy)",
                    subtitle = "Omit camera model, location & lens tags on saved photos",
                    icon = Icons.Filled.Shield,
                    checked = settings.stripExifByDefault,
                    onCheckedChange = { scope.launch { settingsStore.updateStripExifDefault(it) } }
                )
            }

            // 2. IMAGE QUALITY ENGINE (v2.0 Pro-Grade Overhaul)
            SettingsGroup(title = "IMAGE QUALITY ENGINE") {
                SettingsToggleRow(
                    title = "Pristine Pipeline (Bit-Perfect)",
                    subtitle = "Saves the sensor's original file untouched when no look or effect is active — zero re-encode generation loss",
                    icon = Icons.Filled.Verified,
                    checked = settings.pristineCaptureEnabled,
                    onCheckedChange = { scope.launch { settingsStore.updatePristineCapture(it) } }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Ultra HDR Stills (10-bit)",
                    subtitle = "Gainmap HDR capture on supported hardware (Android 14+) — auto-falls back to JPEG",
                    icon = Icons.Filled.HdrOn,
                    checked = settings.ultraHdrEnabled,
                    onCheckedChange = { scope.launch { settingsStore.updateUltraHdr(it) } }
                )
                SettingsRowDivider()
                SegmentedSettingRow(
                    title = "Output Format (Processed)",
                    subtitle = "Container used whenever a look, bokeh, crop or frame requires re-encoding",
                    options = ProOutputFormat.supportedEntries(),
                    selected = settings.outputImageFormat,
                    labelOf = { it.label },
                    onSelect = { scope.launch { settingsStore.updateOutputImageFormat(it) } }
                )
                SettingsRowDivider()
                SegmentedSettingRow(
                    title = "JPEG Quality",
                    subtitle = "On-sensor capture quality + re-encode quality for processed shots",
                    options = JpegQualityPreset.entries,
                    selected = settings.jpegQualityPreset,
                    labelOf = { it.label },
                    onSelect = { scope.launch { settingsStore.updateJpegQualityPreset(it) } }
                )
                SettingsRowDivider()
                SegmentedSettingRow(
                    title = "Night Stack Depth",
                    subtitle = "Deep Fusion low-light burst depth — deeper stacks lift shadows further",
                    options = NightStackDepth.entries,
                    selected = settings.nightStackDepth,
                    labelOf = { it.label },
                    onSelect = { scope.launch { settingsStore.updateNightStackDepth(it) } }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Night ISO Boost (Post-RAW)",
                    subtitle = "EV-matched digital gain applied after on-sensor noise reduction",
                    icon = Icons.Filled.NightsStay,
                    checked = settings.postRawBoostEnabled,
                    onCheckedChange = { scope.launch { settingsStore.updatePostRawBoost(it) } }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Lens Distortion Correction",
                    subtitle = "ISP HIGH_QUALITY geometry fix (Android 9+) for ultra-wide & RAW work",
                    icon = Icons.Filled.Lens,
                    checked = settings.distortionCorrectionEnabled,
                    onCheckedChange = { scope.launch { settingsStore.updateDistortionCorrection(it) } }
                )
            }

            // 3. VIEWFINDER ASSISTS
            SettingsGroup(title = "VIEWFINDER ASSISTS") {
                SegmentedSettingRow(
                    title = "Live Exposure Scope",
                    subtitle = "Tap scope in Pro mode to cycle Luma / RGB / Luma Waveform (Pro)",
                    options = HistogramMode.entries,
                    selected = settings.histogramMode,
                    labelOf = { it.label.uppercase() },
                    onSelect = { mode ->
                        if (mode == HistogramMode.WAVEFORM && !entitlements.canUseWaveformScope) {
                            onOpenProSheet()
                        } else {
                            scope.launch { settingsStore.updateHistogramMode(mode) }
                        }
                    }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Digital Spirit Level",
                    subtitle = "Precision horizon hairline with level snap feedback",
                    checked = settings.showSpiritLevel,
                    onCheckedChange = { scope.launch { settingsStore.updateShowSpiritLevel(it) } }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Zebra Clipping Stripes",
                    subtitle = "Highlight overexposed (>95%) & crushed shadow areas",
                    checked = settings.zebraEnabled,
                    onCheckedChange = { scope.launch { settingsStore.updateZebra(it) } }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "False Color IRE Exposure",
                    subtitle = if (entitlements.isPro) "7-band cinema IRE exposure heatmap" else "Pro feature · Tap to unlock",
                    checked = settings.falseColorEnabled && entitlements.isPro,
                    locked = !entitlements.isPro,
                    onCheckedChange = {
                        if (entitlements.isPro) scope.launch { settingsStore.updateFalseColor(it) }
                        else onOpenProSheet()
                    }
                )
                SettingsRowDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Focus Peaking Color",
                        style = MaterialTheme.typography.bodyMedium,
                        color = NoktColors.TextPrimary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(NoktColors.BackgroundPure)
                            .border(0.75.dp, NoktColors.BorderHairline, RoundedCornerShape(12.dp))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        FocusPeakingColor.entries.forEach { pc ->
                            val selected = settings.focusPeakingColor == pc
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (selected) NoktColors.SurfaceActive else Color.Transparent)
                                    .clickable { scope.launch { settingsStore.updateFocusPeakingColor(pc) } }
                                    .padding(vertical = 7.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(pc.composeColor)
                                )
                                Spacer(modifier = Modifier.size(6.dp))
                                Text(
                                    text = pc.label.uppercase(),
                                    style = NoktTextStyles.TelemetrySmall,
                                    color = if (selected) Color.White else NoktColors.TextSecondary
                                )
                            }
                        }
                    }
                }
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Keep Screen Awake",
                    subtitle = "Prevent OLED dimming while composing",
                    checked = settings.keepScreenOn,
                    onCheckedChange = { scope.launch { settingsStore.updateKeepScreenOn(it) } }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Outdoor Brightness Boost",
                    subtitle = "Automatically boost viewfinder brightness in sunlight",
                    checked = settings.outdoorBrightnessBoost,
                    onCheckedChange = { scope.launch { settingsStore.updateOutdoorBrightnessBoost(it) } }
                )
            }

            // 3. CINEMA VIDEO & TIME-LAPSE
            SettingsGroup(title = "CINEMA VIDEO & TIME-LAPSE") {
                SegmentedSettingRow(
                    title = "Resolution & Frame Rate",
                    subtitle = "Automatically adapts to your hardware encoder (720p up to 4K·60 / 8K)",
                    options = listOf(
                        VideoQualityPreset.HD_720_30,
                        VideoQualityPreset.FHD_30,
                        VideoQualityPreset.FHD_60,
                        VideoQualityPreset.UHD_4K_30,
                        VideoQualityPreset.UHD_4K_60
                    ),
                    selected = settings.videoQuality,
                    labelOf = { it.label },
                    onSelect = { scope.launch { settingsStore.updateVideoQuality(it) } }
                )
                SettingsRowDivider()
                SegmentedSettingRow(
                    title = "Video Codec",
                    subtitle = "HEVC (H.265) saves ~40% storage; H.264 maximizes compatibility",
                    options = VideoCodecChoice.entries,
                    selected = settings.videoCodec,
                    labelOf = { it.label },
                    onSelect = { scope.launch { settingsStore.updateVideoCodec(it) } }
                )
                SettingsRowDivider()
                SegmentedSettingRow(
                    title = "Video Bitrate",
                    subtitle = "Higher bitrates preserve fine 3D LUT grain & shadows",
                    options = VideoBitrateTier.entries,
                    selected = settings.videoBitrateTier,
                    labelOf = { it.label },
                    onSelect = { scope.launch { settingsStore.updateVideoBitrateTier(it) } }
                )
                SettingsRowDivider()
                SegmentedSettingRow(
                    title = "Microphone Source",
                    subtitle = "Choose internal mic, USB-C/external input, or mute",
                    options = AudioInputSource.entries,
                    selected = settings.audioInputSource,
                    labelOf = { it.label },
                    onSelect = { scope.launch { settingsStore.updateAudioInputSource(it) } }
                )
                SettingsRowDivider()
                SegmentedSettingRow(
                    title = "Time-Lapse Interval",
                    subtitle = "Encoded at smooth 30fps with active 3D LUT",
                    options = TimelapseInterval.entries,
                    selected = settings.timelapseInterval,
                    labelOf = { it.label },
                    onSelect = { scope.launch { settingsStore.updateTimelapseInterval(it) } }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "180° Cinema Shutter Lock",
                    subtitle = "Locks shutter to 1/(2×FPS) in Video mode for natural motion blur",
                    checked = settings.shutterAngle180Lock,
                    onCheckedChange = { scope.launch { settingsStore.updateShutterAngle180(it) } }
                )
                SettingsRowDivider()
                SegmentedSettingRow(
                    title = "Anamorphic Lens De-Squeeze",
                    subtitle = if (entitlements.canUseAnamorphic) "Live viewfinder, photo & video de-squeeze for mobile cinema lenses" else "Pro feature · Tap to unlock",
                    options = AnamorphicLens.entries,
                    selected = settings.anamorphicLens,
                    labelOf = { it.label },
                    onSelect = { lens ->
                        if (lens != AnamorphicLens.OFF && !entitlements.canUseAnamorphic) {
                            onOpenProSheet()
                        } else {
                            scope.launch { settingsStore.updateAnamorphicLens(lens) }
                        }
                    }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Flat Log Cinema Profile + Monitor LUT",
                    subtitle = if (entitlements.canUseLogVideo) "Records flat grading-ready Log MP4 while previewing active 3D LUT" else "Pro feature · Tap to unlock",
                    checked = settings.logVideoProfileEnabled && entitlements.canUseLogVideo,
                    locked = !entitlements.canUseLogVideo,
                    onCheckedChange = {
                        if (entitlements.canUseLogVideo) scope.launch { settingsStore.updateLogVideoProfile(it) }
                        else onOpenProSheet()
                    }
                )
                SettingsRowDivider()
                SettingsToggleRow(
                    title = "Video Stabilization (EIS)",
                    subtitle = "Hardware electronic stabilization when supported",
                    checked = settings.videoStabilizationEnabled,
                    onCheckedChange = { scope.launch { settingsStore.updateVideoStabilization(it) } }
                )
            }

            // 4. OPTICAL EXIF FRAMES
            SettingsGroup(title = "OPTICAL EXIF FRAMES") {
                SettingsToggleRow(
                    title = "Auto-Frame Live Captures",
                    subtitle = "Print EXIF border automatically on every photo",
                    checked = settings.autoApplyFrameOnCapture,
                    onCheckedChange = { scope.launch { settingsStore.updateAutoApplyFrame(it) } }
                )
                SettingsRowDivider()
                SegmentedSettingRow(
                    title = "Default Frame Style",
                    subtitle = "Classic White is free; Darkroom, Polaroid & Stamp require Pro",
                    options = FrameTemplate.entries.filter { it != FrameTemplate.NONE },
                    selected = settings.captureFrameTemplate,
                    labelOf = { it.shortName },
                    onSelect = { tmpl ->
                        if (!tmpl.isPro || entitlements.canUseAllFrames) {
                            scope.launch { settingsStore.updateCaptureFrameTemplate(tmpl) }
                        } else {
                            onOpenProSheet()
                        }
                    }
                )
                SettingsRowDivider()
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    OutlinedTextField(
                        value = settings.photographerSignature,
                        onValueChange = {
                            if (entitlements.canUseCustomSignature) {
                                scope.launch { settingsStore.updatePhotographerSignature(it) }
                            } else {
                                onOpenProSheet()
                            }
                        },
                        label = { Text("Photographer Signature (Polaroid Frame)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = NoktColors.TextPrimary,
                            unfocusedBorderColor = NoktColors.BorderHairline,
                            focusedTextColor = NoktColors.TextPrimary,
                            unfocusedTextColor = NoktColors.TextPrimary
                        )
                    )
                }
            }

            // 5. SAVED RECIPES & CUSTOM .CUBE LUTS
            if (customRecipes.isNotEmpty() || customPresets.isNotEmpty()) {
                SettingsGroup(title = "LIBRARY & CUSTOM ASSETS") {
                    customRecipes.forEachIndexed { idx, recipe ->
                        if (idx > 0) SettingsRowDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(recipe.name, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                                Text("Saved Film Recipe", style = NoktTextStyles.TelemetrySmall, color = NoktColors.TextSecondary)
                            }
                            IconButton(onClick = { scope.launch { filmRecipeStore.deleteCustomRecipe(recipe.id) } }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete Recipe", tint = NoktColors.TextSecondary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    customPresets.forEachIndexed { idx, preset ->
                        if (idx > 0 || customRecipes.isNotEmpty()) SettingsRowDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(preset.name, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                                Text("Imported .cube 3D LUT", style = NoktTextStyles.TelemetrySmall, color = NoktColors.TextSecondary)
                            }
                            IconButton(onClick = { scope.launch { customLutStore.deleteCustomLut(preset) } }) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete LUT", tint = NoktColors.TextSecondary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            // 6. HARDWARE & SYSTEM
            SettingsGroup(title = "HARDWARE & DIAGNOSTICS") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenDiagnostics)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(NoktColors.SurfaceInteractive),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Filled.Memory, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Camera2 & GPU Diagnostics", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                            Text("Sensor capabilities, zoom ranges & OpenGL ES limits", style = MaterialTheme.typography.bodySmall, color = NoktColors.TextSecondary)
                        }
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = NoktColors.TextSecondary)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "RETICLE CAMERA v${BuildConfig.VERSION_NAME} · ${BuildConfig.DISTRIBUTION_CHANNEL.uppercase()}",
                    style = NoktTextStyles.TelemetrySmall,
                    color = NoktColors.TextTertiary
                )
                Text(
                    text = "100% On-Device OpenGL ES 3.0 & Camera2 Pipeline",
                    style = NoktTextStyles.TelemetrySmall.copy(fontSize = 9.sp),
                    color = NoktColors.TextTertiary
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
        }
    }
}

@Composable
private fun SettingsGroup(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = NoktTextStyles.SectionHeader.copy(fontSize = 10.5.sp, letterSpacing = 1.6.sp),
            color = NoktColors.TextSecondary,
            modifier = Modifier.padding(start = 6.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(NoktColors.SurfaceElevated)
                .border(0.75.dp, NoktColors.BorderHairline, RoundedCornerShape(18.dp)),
            content = content
        )
    }
}

@Composable
private fun SettingsRowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        thickness = 0.5.dp,
        color = Color(0xFF1E1E22)
    )
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    locked: Boolean = false,
    icon: ImageVector? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .padding(end = 12.dp)
                    .size(30.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(NoktColors.SurfaceInteractive),
                contentAlignment = Alignment.Center
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text = title, style = MaterialTheme.typography.bodyMedium, color = NoktColors.TextPrimary)
                if (locked) {
                    Icon(Icons.Filled.Lock, contentDescription = "Pro", tint = NoktColors.TextSilver, modifier = Modifier.size(12.dp))
                }
            }
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = NoktColors.TextSecondary)
        }
        ReticleSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun <T> SegmentedSettingRow(
    title: String,
    subtitle: String,
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, color = NoktColors.TextPrimary)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = NoktColors.TextSecondary)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(NoktColors.BackgroundPure)
                .border(0.75.dp, NoktColors.BorderHairline, RoundedCornerShape(12.dp))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            options.forEach { opt ->
                val isSelected = opt == selected
                val bg by animateColorAsState(
                    targetValue = if (isSelected) NoktColors.SurfaceActive else Color.Transparent,
                    animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
                    label = "segBg"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(bg)
                        .clickable { onSelect(opt) }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = labelOf(opt),
                        style = NoktTextStyles.TelemetrySmall.copy(
                            fontSize = 10.5.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = if (isSelected) Color.White else NoktColors.TextSecondary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
