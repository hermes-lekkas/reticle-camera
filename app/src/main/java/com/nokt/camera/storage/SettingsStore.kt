package com.nokt.camera.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.nokt.camera.camera.AnamorphicLens
import com.nokt.camera.camera.AudioInputSource
import com.nokt.camera.camera.CameraUiExperience
import com.nokt.camera.camera.CaptureAspectRatio
import com.nokt.camera.camera.CaptureFormat
import com.nokt.camera.camera.FocusPeakingColor
import com.nokt.camera.camera.GridOverlayMode
import com.nokt.camera.camera.HistogramMode
import com.nokt.camera.camera.JpegQualityPreset
import com.nokt.camera.camera.LongExposureDuration
import com.nokt.camera.camera.LongExposureStyle
import com.nokt.camera.camera.NightStackDepth
import com.nokt.camera.camera.PhotoQualityTier
import com.nokt.camera.camera.ProOutputFormat
import com.nokt.camera.camera.TimelapseInterval
import com.nokt.camera.camera.VideoBitrateTier
import com.nokt.camera.camera.VideoCodecChoice
import com.nokt.camera.camera.VideoQualityPreset
import com.nokt.camera.frame.FrameTemplate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "nokt_settings")

data class UserSettings(
    val uiExperience: CameraUiExperience = CameraUiExperience.SIMPLE,
    val selectedLutId: String = "nokt_authentic",
    val lutIntensity: Float = 0.85f,
    val grainAmount: Float = 0.0f,
    val halationAmount: Float = 0.0f,
    val vignetteAmount: Float = 0.15f,
    val gridMode: GridOverlayMode = GridOverlayMode.RULE_OF_THIRDS,
    val captureAspectRatio: CaptureAspectRatio = CaptureAspectRatio.NATIVE_4_3,
    val histogramMode: HistogramMode = HistogramMode.LUMA,
    val showSpiritLevel: Boolean = true,
    val focusPeakingEnabled: Boolean = false,
    val focusPeakingColor: FocusPeakingColor = FocusPeakingColor.RED,
    val zebraEnabled: Boolean = false,
    val falseColorEnabled: Boolean = false,
    val aebBracketingEnabled: Boolean = false,
    val captureFormat: CaptureFormat = CaptureFormat.JPEG,
    val photoQualityTier: PhotoQualityTier = PhotoQualityTier.HIGH,
    // v2.0 Pro-grade image quality engine
    val pristineCaptureEnabled: Boolean = true,
    val ultraHdrEnabled: Boolean = true,
    val outputImageFormat: ProOutputFormat = ProOutputFormat.JPEG,
    val jpegQualityPreset: JpegQualityPreset = JpegQualityPreset.MAX,
    val nightStackDepth: NightStackDepth = NightStackDepth.STANDARD,
    val postRawBoostEnabled: Boolean = true,
    val distortionCorrectionEnabled: Boolean = true,
    val photonicEngineEnabled: Boolean = true,
    val mirrorFrontCamera: Boolean = true,
    val portraitApertureF: Float = 2.0f,
    val faceTrackingEnabled: Boolean = true,
    val qrScannerEnabled: Boolean = true,
    val gpsGeotaggingEnabled: Boolean = false,
    val tapAnywhereShutter: Boolean = false,
    val anamorphicLens: AnamorphicLens = AnamorphicLens.OFF,
    val longExposureStyle: LongExposureStyle = LongExposureStyle.MOTION_BLUR,
    val longExposureDuration: LongExposureDuration = LongExposureDuration.SEC_4,
    val logVideoProfileEnabled: Boolean = false,
    val autoApplyFrameOnCapture: Boolean = false,
    val captureFrameTemplate: FrameTemplate = FrameTemplate.CLASSIC_WHITE,
    val photographerSignature: String = "",
    val hapticsEnabled: Boolean = true,
    val shutterSoundEnabled: Boolean = false,
    val keepScreenOn: Boolean = true,
    val outdoorBrightnessBoost: Boolean = false,
    val stripExifByDefault: Boolean = false,
    // Cinema Video & Time-Lapse Preferences
    val videoQuality: VideoQualityPreset = VideoQualityPreset.FHD_30,
    val videoCodec: VideoCodecChoice = VideoCodecChoice.H264,
    val videoBitrateTier: VideoBitrateTier = VideoBitrateTier.HIGH,
    val videoStabilizationEnabled: Boolean = true,
    val shutterAngle180Lock: Boolean = false,
    val audioInputSource: AudioInputSource = AudioInputSource.INTERNAL,
    val timelapseInterval: TimelapseInterval = TimelapseInterval.SEC_2,
    // Reticle Gallery favorites
    val favoriteMediaUris: Set<String> = emptySet()
) {
    val showHistogram: Boolean get() = histogramMode != HistogramMode.OFF
}

class SettingsStore(private val context: Context) {

    private object Keys {
        val UI_EXPERIENCE = stringPreferencesKey("ui_experience")
        val SELECTED_LUT = stringPreferencesKey("selected_lut_id")
        val LUT_INTENSITY = floatPreferencesKey("lut_intensity")
        val GRAIN = floatPreferencesKey("grain_amount")
        val HALATION = floatPreferencesKey("halation_amount")
        val VIGNETTE = floatPreferencesKey("vignette_amount")
        val GRID_MODE = stringPreferencesKey("grid_mode")
        val ASPECT_RATIO = stringPreferencesKey("capture_aspect_ratio")
        val HISTOGRAM_MODE = stringPreferencesKey("histogram_mode")
        val SHOW_SPIRIT_LEVEL = booleanPreferencesKey("show_spirit_level")
        val FOCUS_PEAKING = booleanPreferencesKey("focus_peaking_enabled")
        val FOCUS_PEAKING_COLOR = stringPreferencesKey("focus_peaking_color")
        val ZEBRA = booleanPreferencesKey("zebra_enabled")
        val FALSE_COLOR = booleanPreferencesKey("false_color_enabled")
        val AEB_BRACKET = booleanPreferencesKey("aeb_bracketing_enabled")
        val CAPTURE_FORMAT = stringPreferencesKey("capture_format")
        val PHOTO_QUALITY = stringPreferencesKey("photo_quality_tier")
        val PRISTINE_CAPTURE = booleanPreferencesKey("pristine_capture_enabled")
        val ULTRA_HDR = booleanPreferencesKey("ultra_hdr_enabled")
        val OUTPUT_IMAGE_FORMAT = stringPreferencesKey("output_image_format")
        val JPEG_QUALITY_PRESET = stringPreferencesKey("jpeg_quality_preset")
        val NIGHT_STACK_DEPTH = stringPreferencesKey("night_stack_depth")
        val POST_RAW_BOOST = booleanPreferencesKey("post_raw_boost_enabled")
        val DISTORTION_CORRECTION = booleanPreferencesKey("distortion_correction_enabled")
        val PHOTONIC_ENGINE = booleanPreferencesKey("photonic_engine_enabled")
        val MIRROR_FRONT = booleanPreferencesKey("mirror_front_camera")
        val PORTRAIT_APERTURE = floatPreferencesKey("portrait_aperture_f")
        val FACE_TRACKING = booleanPreferencesKey("face_tracking_enabled")
        val QR_SCANNER = booleanPreferencesKey("qr_scanner_enabled")
        val GPS_GEOTAG = booleanPreferencesKey("gps_geotagging_enabled")
        val TAP_ANYWHERE = booleanPreferencesKey("tap_anywhere_shutter")
        val ANAMORPHIC = stringPreferencesKey("anamorphic_lens")
        val LONG_EXP_STYLE = stringPreferencesKey("long_exp_style")
        val LONG_EXP_DURATION = stringPreferencesKey("long_exp_duration")
        val LOG_VIDEO = booleanPreferencesKey("log_video_profile")
        val AUTO_FRAME = booleanPreferencesKey("auto_apply_frame")
        val FRAME_TEMPLATE = stringPreferencesKey("frame_template")
        val SIGNATURE = stringPreferencesKey("photographer_signature")
        val HAPTICS = booleanPreferencesKey("haptics_enabled")
        val SHUTTER_SOUND = booleanPreferencesKey("shutter_sound_enabled")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val BRIGHTNESS_BOOST = booleanPreferencesKey("outdoor_brightness_boost")
        val STRIP_EXIF = booleanPreferencesKey("strip_exif_default")

        val VIDEO_QUALITY = stringPreferencesKey("video_quality")
        val VIDEO_CODEC = stringPreferencesKey("video_codec")
        val VIDEO_BITRATE = stringPreferencesKey("video_bitrate")
        val VIDEO_EIS = booleanPreferencesKey("video_eis")
        val SHUTTER_180 = booleanPreferencesKey("shutter_angle_180")
        val AUDIO_SOURCE = stringPreferencesKey("audio_input_source")
        val TIMELAPSE_INTERVAL = stringPreferencesKey("timelapse_interval")
        val FAVORITES = stringSetPreferencesKey("favorite_media_uris")
    }

    val settingsFlow: Flow<UserSettings> = context.settingsDataStore.data.map { prefs ->
        UserSettings(
            uiExperience = enumOrDefault(prefs[Keys.UI_EXPERIENCE], CameraUiExperience.SIMPLE),
            selectedLutId = prefs[Keys.SELECTED_LUT] ?: "nokt_authentic",
            lutIntensity = (prefs[Keys.LUT_INTENSITY] ?: 0.85f).coerceIn(0f, 1f),
            grainAmount = (prefs[Keys.GRAIN] ?: 0f).coerceIn(0f, 1f),
            halationAmount = (prefs[Keys.HALATION] ?: 0f).coerceIn(0f, 1f),
            vignetteAmount = (prefs[Keys.VIGNETTE] ?: 0.15f).coerceIn(0f, 1f),
            gridMode = enumOrDefault(prefs[Keys.GRID_MODE], GridOverlayMode.RULE_OF_THIRDS),
            captureAspectRatio = enumOrDefault(prefs[Keys.ASPECT_RATIO], CaptureAspectRatio.NATIVE_4_3),
            histogramMode = enumOrDefault(prefs[Keys.HISTOGRAM_MODE], HistogramMode.LUMA),
            showSpiritLevel = prefs[Keys.SHOW_SPIRIT_LEVEL] ?: true,
            focusPeakingEnabled = prefs[Keys.FOCUS_PEAKING] ?: false,
            focusPeakingColor = enumOrDefault(prefs[Keys.FOCUS_PEAKING_COLOR], FocusPeakingColor.RED),
            zebraEnabled = prefs[Keys.ZEBRA] ?: false,
            falseColorEnabled = prefs[Keys.FALSE_COLOR] ?: false,
            aebBracketingEnabled = prefs[Keys.AEB_BRACKET] ?: false,
            captureFormat = enumOrDefault(prefs[Keys.CAPTURE_FORMAT], CaptureFormat.JPEG),
            photoQualityTier = enumOrDefault(prefs[Keys.PHOTO_QUALITY], PhotoQualityTier.HIGH),
            pristineCaptureEnabled = prefs[Keys.PRISTINE_CAPTURE] ?: true,
            ultraHdrEnabled = prefs[Keys.ULTRA_HDR] ?: true,
            outputImageFormat = enumOrDefault(prefs[Keys.OUTPUT_IMAGE_FORMAT], ProOutputFormat.JPEG),
            jpegQualityPreset = enumOrDefault(prefs[Keys.JPEG_QUALITY_PRESET], JpegQualityPreset.MAX),
            nightStackDepth = enumOrDefault(prefs[Keys.NIGHT_STACK_DEPTH], NightStackDepth.STANDARD),
            postRawBoostEnabled = prefs[Keys.POST_RAW_BOOST] ?: true,
            distortionCorrectionEnabled = prefs[Keys.DISTORTION_CORRECTION] ?: true,
            photonicEngineEnabled = prefs[Keys.PHOTONIC_ENGINE] ?: true,
            mirrorFrontCamera = prefs[Keys.MIRROR_FRONT] ?: true,
            portraitApertureF = (prefs[Keys.PORTRAIT_APERTURE] ?: 2.0f).coerceIn(1.4f, 8.0f),
            faceTrackingEnabled = prefs[Keys.FACE_TRACKING] ?: true,
            qrScannerEnabled = prefs[Keys.QR_SCANNER] ?: true,
            gpsGeotaggingEnabled = prefs[Keys.GPS_GEOTAG] ?: false,
            tapAnywhereShutter = prefs[Keys.TAP_ANYWHERE] ?: false,
            anamorphicLens = enumOrDefault(prefs[Keys.ANAMORPHIC], AnamorphicLens.OFF),
            longExposureStyle = enumOrDefault(prefs[Keys.LONG_EXP_STYLE], LongExposureStyle.MOTION_BLUR),
            longExposureDuration = enumOrDefault(prefs[Keys.LONG_EXP_DURATION], LongExposureDuration.SEC_4),
            logVideoProfileEnabled = prefs[Keys.LOG_VIDEO] ?: false,
            autoApplyFrameOnCapture = prefs[Keys.AUTO_FRAME] ?: false,
            captureFrameTemplate = enumOrDefault(prefs[Keys.FRAME_TEMPLATE], FrameTemplate.CLASSIC_WHITE),
            photographerSignature = prefs[Keys.SIGNATURE] ?: "",
            hapticsEnabled = prefs[Keys.HAPTICS] ?: true,
            shutterSoundEnabled = prefs[Keys.SHUTTER_SOUND] ?: false,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
            outdoorBrightnessBoost = prefs[Keys.BRIGHTNESS_BOOST] ?: false,
            stripExifByDefault = prefs[Keys.STRIP_EXIF] ?: false,
            videoQuality = enumOrDefault(prefs[Keys.VIDEO_QUALITY], VideoQualityPreset.FHD_30),
            videoCodec = enumOrDefault(prefs[Keys.VIDEO_CODEC], VideoCodecChoice.H264),
            videoBitrateTier = enumOrDefault(prefs[Keys.VIDEO_BITRATE], VideoBitrateTier.HIGH),
            videoStabilizationEnabled = prefs[Keys.VIDEO_EIS] ?: true,
            shutterAngle180Lock = prefs[Keys.SHUTTER_180] ?: false,
            audioInputSource = enumOrDefault(prefs[Keys.AUDIO_SOURCE], AudioInputSource.INTERNAL),
            timelapseInterval = enumOrDefault(prefs[Keys.TIMELAPSE_INTERVAL], TimelapseInterval.SEC_2),
            favoriteMediaUris = prefs[Keys.FAVORITES] ?: emptySet()
        )
    }

    suspend fun updateUiExperience(mode: CameraUiExperience) = edit { it[Keys.UI_EXPERIENCE] = mode.name }
    suspend fun updateSelectedLut(id: String) = edit { it[Keys.SELECTED_LUT] = id }
    suspend fun updateLutIntensity(value: Float) = edit { it[Keys.LUT_INTENSITY] = value.coerceIn(0f, 1f) }
    suspend fun updateGrain(value: Float) = edit { it[Keys.GRAIN] = value.coerceIn(0f, 1f) }
    suspend fun updateHalation(value: Float) = edit { it[Keys.HALATION] = value.coerceIn(0f, 1f) }
    suspend fun updateVignette(value: Float) = edit { it[Keys.VIGNETTE] = value.coerceIn(0f, 1f) }
    suspend fun updateGridMode(mode: GridOverlayMode) = edit { it[Keys.GRID_MODE] = mode.name }
    suspend fun updateCaptureAspectRatio(ratio: CaptureAspectRatio) = edit { it[Keys.ASPECT_RATIO] = ratio.name }
    suspend fun updateHistogramMode(mode: HistogramMode) = edit { it[Keys.HISTOGRAM_MODE] = mode.name }
    suspend fun updateShowSpiritLevel(show: Boolean) = edit { it[Keys.SHOW_SPIRIT_LEVEL] = show }
    suspend fun updateFocusPeaking(enabled: Boolean) = edit { it[Keys.FOCUS_PEAKING] = enabled }
    suspend fun updateFocusPeakingColor(color: FocusPeakingColor) = edit { it[Keys.FOCUS_PEAKING_COLOR] = color.name }
    suspend fun updateZebra(enabled: Boolean) = edit { it[Keys.ZEBRA] = enabled }
    suspend fun updateFalseColor(enabled: Boolean) = edit { it[Keys.FALSE_COLOR] = enabled }
    suspend fun updateAebBracketing(enabled: Boolean) = edit { it[Keys.AEB_BRACKET] = enabled }
    suspend fun updateCaptureFormat(format: CaptureFormat) = edit { it[Keys.CAPTURE_FORMAT] = format.name }
    suspend fun updatePhotoQualityTier(tier: PhotoQualityTier) = edit { it[Keys.PHOTO_QUALITY] = tier.name }
    suspend fun updatePristineCapture(enabled: Boolean) = edit { it[Keys.PRISTINE_CAPTURE] = enabled }
    suspend fun updateUltraHdr(enabled: Boolean) = edit { it[Keys.ULTRA_HDR] = enabled }
    suspend fun updateOutputImageFormat(format: ProOutputFormat) = edit { it[Keys.OUTPUT_IMAGE_FORMAT] = format.name }
    suspend fun updateJpegQualityPreset(preset: JpegQualityPreset) = edit { it[Keys.JPEG_QUALITY_PRESET] = preset.name }
    suspend fun updateNightStackDepth(depth: NightStackDepth) = edit { it[Keys.NIGHT_STACK_DEPTH] = depth.name }
    suspend fun updatePostRawBoost(enabled: Boolean) = edit { it[Keys.POST_RAW_BOOST] = enabled }
    suspend fun updateDistortionCorrection(enabled: Boolean) = edit { it[Keys.DISTORTION_CORRECTION] = enabled }
    suspend fun updatePhotonicEngine(enabled: Boolean) = edit { it[Keys.PHOTONIC_ENGINE] = enabled }
    suspend fun updateMirrorFrontCamera(mirror: Boolean) = edit { it[Keys.MIRROR_FRONT] = mirror }
    suspend fun updatePortraitAperture(fStop: Float) = edit { it[Keys.PORTRAIT_APERTURE] = fStop.coerceIn(1.4f, 8.0f) }
    suspend fun updateFaceTracking(enabled: Boolean) = edit { it[Keys.FACE_TRACKING] = enabled }
    suspend fun updateQrScanner(enabled: Boolean) = edit { it[Keys.QR_SCANNER] = enabled }
    suspend fun updateGpsGeotagging(enabled: Boolean) = edit { it[Keys.GPS_GEOTAG] = enabled }
    suspend fun updateTapAnywhereShutter(enabled: Boolean) = edit { it[Keys.TAP_ANYWHERE] = enabled }
    suspend fun updateAnamorphicLens(lens: AnamorphicLens) = edit { it[Keys.ANAMORPHIC] = lens.name }
    suspend fun updateLongExposureStyle(style: LongExposureStyle) = edit { it[Keys.LONG_EXP_STYLE] = style.name }
    suspend fun updateLongExposureDuration(dur: LongExposureDuration) = edit { it[Keys.LONG_EXP_DURATION] = dur.name }
    suspend fun updateLogVideoProfile(enabled: Boolean) = edit { it[Keys.LOG_VIDEO] = enabled }
    suspend fun updateAutoApplyFrame(enabled: Boolean) = edit { it[Keys.AUTO_FRAME] = enabled }
    suspend fun updateCaptureFrameTemplate(template: FrameTemplate) = edit { it[Keys.FRAME_TEMPLATE] = template.name }
    suspend fun updatePhotographerSignature(sig: String) = edit { it[Keys.SIGNATURE] = sig.take(48) }
    suspend fun updateHaptics(enabled: Boolean) = edit { it[Keys.HAPTICS] = enabled }
    suspend fun updateShutterSound(enabled: Boolean) = edit { it[Keys.SHUTTER_SOUND] = enabled }
    suspend fun updateKeepScreenOn(enabled: Boolean) = edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    suspend fun updateOutdoorBrightnessBoost(enabled: Boolean) = edit { it[Keys.BRIGHTNESS_BOOST] = enabled }
    suspend fun updateStripExifDefault(strip: Boolean) = edit { it[Keys.STRIP_EXIF] = strip }

    suspend fun updateVideoQuality(quality: VideoQualityPreset) = edit { it[Keys.VIDEO_QUALITY] = quality.name }
    suspend fun updateVideoCodec(codec: VideoCodecChoice) = edit { it[Keys.VIDEO_CODEC] = codec.name }
    suspend fun updateVideoBitrateTier(tier: VideoBitrateTier) = edit { it[Keys.VIDEO_BITRATE] = tier.name }
    suspend fun updateVideoStabilization(enabled: Boolean) = edit { it[Keys.VIDEO_EIS] = enabled }
    suspend fun updateShutterAngle180(locked: Boolean) = edit { it[Keys.SHUTTER_180] = locked }
    suspend fun updateAudioInputSource(source: AudioInputSource) = edit { it[Keys.AUDIO_SOURCE] = source.name }
    suspend fun updateTimelapseInterval(interval: TimelapseInterval) = edit { it[Keys.TIMELAPSE_INTERVAL] = interval.name }

    suspend fun toggleFavoriteMedia(uriString: String) = edit { prefs ->
        val cur = prefs[Keys.FAVORITES] ?: emptySet()
        prefs[Keys.FAVORITES] = if (uriString in cur) cur - uriString else cur + uriString
    }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.settingsDataStore.edit(block)
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(raw: String?, default: T): T =
        if (raw == null) default else runCatching { enumValueOf<T>(raw) }.getOrDefault(default)
}
