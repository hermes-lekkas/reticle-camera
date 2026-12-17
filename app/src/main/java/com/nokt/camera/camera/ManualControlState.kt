package com.nokt.camera.camera

import androidx.compose.ui.graphics.Color

enum class CameraUiExperience(val label: String) {
    SIMPLE("SIMPLE"),
    PRO("PRO")
}

enum class AnamorphicLens(val factor: Float, val label: String) {
    OFF(1.0f, "OFF"),
    X1_33(1.33f, "1.33×"),
    X1_55(1.55f, "1.55×"),
    X2_00(2.0f, "2.0×")
}

enum class LongExposureStyle(val label: String) {
    MOTION_BLUR("ND Blur"),
    LIGHT_TRAILS("Light Trails")
}

enum class LongExposureDuration(val seconds: Int, val label: String) {
    SEC_2(2, "2s"),
    SEC_4(4, "4s"),
    SEC_8(8, "8s"),
    SEC_16(16, "16s")
}

enum class RackFocusDuration(val durationMs: Long, val label: String) {
    FAST(1500L, "1.5s"),
    MEDIUM(3000L, "3.0s"),
    SLOW(5000L, "5.0s")
}

data class DetectedFaceBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

data class QrScanResult(
    val rawValue: String,
    val displayLabel: String,
    val isUrl: Boolean
)

enum class ManualDialTab(val label: String) {
    EV("EV"),
    ISO("ISO"),
    SHUTTER("SS"),
    WB("WB"),
    FOCUS("MF")
}

enum class CaptureFormat(val label: String, val requiresPro: Boolean) {
    JPEG("JPG", false),
    RAW("DNG", true),
    RAW_PLUS_JPEG("RAW+J", true)
}

enum class PhotoQualityTier(val label: String) {
    MIN("MIN"),
    STD("STD"),
    HIGH("HIGH"),
    MAX("MAX")
}

enum class CaptureAspectRatio(val label: String, val aspectFloat: Float?) {
    NATIVE_4_3("4:3", null),
    WIDE_16_9("16:9", 16f / 9f),
    SQUARE_1_1("1:1", 1f),
    XPAN_65_24("XPAN", 65f / 24f)
}

enum class HistogramMode(val label: String) {
    OFF("Off"),
    LUMA("Luma"),
    RGB("RGB"),
    WAVEFORM("Wave")
}

enum class FlashMode(val label: String) {
    OFF("OFF"),
    AUTO("AUTO"),
    ON("ON"),
    TORCH("TORCH")
}

enum class TimerMode(val seconds: Int, val label: String) {
    OFF(0, "OFF"),
    THREE_SEC(3, "3s"),
    TEN_SEC(10, "10s")
}

enum class VideoQualityPreset(
    val profileId: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val label: String
) {
    HD_720_30("720p_30", 720, 1280, 30, "720p·30"),
    FHD_24("1080p_24", 1080, 1920, 24, "1080p·24"),
    FHD_30("1080p_30", 1080, 1920, 30, "1080p·30"),
    FHD_60("1080p_60", 1080, 1920, 60, "1080p·60"),
    UHD_4K_30("4k_30", 2160, 3840, 30, "4K·30"),
    UHD_4K_60("4k_60", 2160, 3840, 60, "4K·60"),
    UHD_8K_30("8k_30", 4320, 7680, 30, "8K·30")
}

enum class VideoCodecChoice(val mimeType: String, val label: String) {
    H264("video/avc", "H.264"),
    HEVC("video/hevc", "HEVC")
}

enum class VideoBitrateTier(val fhdMbps: Int, val uhdMbps: Int, val label: String) {
    STANDARD(14, 28, "STD"),
    HIGH(24, 40, "HIGH"),
    PRO(36, 50, "PRO 50M")
}

enum class AudioInputSource(val label: String) {
    INTERNAL("INT MIC"),
    EXTERNAL("EXT MIC"),
    MUTE("MUTE")
}

enum class TimelapseInterval(val seconds: Int, val label: String) {
    SEC_1(1, "1s"),
    SEC_2(2, "2s"),
    SEC_5(5, "5s"),
    SEC_10(10, "10s")
}

enum class GridOverlayMode(val label: String) {
    OFF("Off"),
    RULE_OF_THIRDS("3×3"),
    GOLDEN_RATIO("Phi"),
    SQUARE_1_1("1:1"),
    XPAN_65_24("XPAN"),
    CINEMA_239("2.39:1"),
    SOCIAL_9_16("9:16")
}

enum class FocusPeakingColor(
    val label: String,
    val composeColor: Color,
    val glRgb: FloatArray
) {
    RED("Red", Color(0xFFE53935), floatArrayOf(0.898f, 0.224f, 0.208f)),
    AMBER("Amber", Color(0xFFFFB300), floatArrayOf(1.0f, 0.702f, 0.0f)),
    MINT("Mint", Color(0xFF22C55E), floatArrayOf(0.133f, 0.773f, 0.369f))
}

data class CameraLensOption(
    val id: String,
    val label: String,
    val cameraId: String,
    val physicalCameraId: String? = null,
    val zoomRatio: Float,
    val displayZoomFactor: Float = zoomRatio,
    val equivalentFocalMm: Int,
    val isFront: Boolean = false,
    val isOpticalLens: Boolean = true
)

data class ManualControlState(
    val evSteps: Int = 0,
    val manualIso: Int? = null,
    val manualShutterNs: Long? = null,
    val manualWbKelvin: Int? = null,
    val manualFocusNormalized: Float? = null
) {
    val isManualExposure: Boolean
        get() = manualIso != null || manualShutterNs != null

    val hasAnyOverride: Boolean
        get() = evSteps != 0 || manualIso != null || manualShutterNs != null ||
            manualWbKelvin != null || manualFocusNormalized != null
}

data class LiveTelemetry(
    val iso: Int = 100,
    val shutterNs: Long = 8_000_000L,
    val aperture: Float = 1.8f,
    val focalLength35mm: Int = 26,
    val focusDistanceDiopters: Float = 0f,
    val shakeWarning: Boolean = false,
    val aeLocked: Boolean = false
)
