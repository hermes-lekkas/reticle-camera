package com.nokt.camera.camera

import android.os.Build

/**
 * Reticle Pro-Grade Image Quality options (v2.0 overhaul).
 *
 * These models drive the "Image Quality Engine" stack:
 *  - [ProOutputFormat] selects the container used when a captured still is re-encoded
 *    (look / bokeh / frame / crop pipeline). Untouched "pristine" captures always keep
 *    the device ISP's original JPEG container.
 *  - [JpegQualityPreset] controls BOTH the on-sensor JPEG quality requested from the
 *    Camera2 HAL ([android.hardware.camera2.CaptureRequest#JPEG_QUALITY]) and the
 *    re-encode quality used by the export path.
 *  - [NightStackDepth] selects how many zero-EV burst frames feed the Deep Fusion
 *    low-light temporal stack (more frames = cleaner shadows, longer capture).
 *  - [PristineCapturePolicy] decides — deterministically and without touching pixels —
 *    whether a capture can be saved bit-for-bit exactly as the ISP produced it
 *    (zero decode/re-encode generation loss).
 */
enum class ProOutputFormat(
    val label: String,
    val mimeType: String,
    val extension: String,
    val minApi: Int
) {
    JPEG("JPEG", "image/jpeg", "jpg", 26),
    HEIF("HEIF", "image/heif", "heic", 28);

    val isSupportedOnDevice: Boolean
        get() = Build.VERSION.SDK_INT >= minApi

    companion object {
        fun supportedEntries(): List<ProOutputFormat> = entries.filter { it.isSupportedOnDevice }
    }
}

enum class JpegQualityPreset(val quality: Int, val label: String) {
    STANDARD(92, "92"),
    HIGH(96, "96"),
    MAX(100, "100")
}

enum class NightStackDepth(val frames: Int, val label: String) {
    STANDARD(6, "6f"),
    DEEP(8, "8f")
}

/**
 * Pure decision function for the Pristine Pipeline.
 *
 * A capture qualifies for bit-perfect (untouched) saving when the user enabled it AND
 * no pixel-modifying look or transform is active. Subtle "enhancement" layers that the
 * user never explicitly requested (auto vignette / auto sharpening) are intentionally
 * treated as non-blocking: in pristine mode they are skipped so the file keeps the
 * sensor's full fidelity — this mirrors how first-party pro camera pipelines behave
 * when no look is engaged.
 */
object PristineCapturePolicy {

    data class Inputs(
        val pristineEnabled: Boolean,
        val hasLut: Boolean,
        val grainAmount: Float,
        val halationAmount: Float,
        val applyBokeh: Boolean,
        val anamorphicFactor: Float,
        val aspectIsNative: Boolean,
        val frameTemplateEnabled: Boolean,
        val needsMirror: Boolean,
        val stripExif: Boolean
    )

    fun shouldSaveUntouched(inputs: Inputs): Boolean {
        if (!inputs.pristineEnabled) return false
        if (inputs.stripExif) return false // metadata stripping requires a rewrite pass
        if (inputs.hasLut) return false
        if (inputs.grainAmount > 0.001f) return false
        if (inputs.halationAmount > 0.001f) return false
        if (inputs.applyBokeh) return false
        if (inputs.anamorphicFactor > 1.001f) return false
        if (!inputs.aspectIsNative) return false
        if (inputs.frameTemplateEnabled) return false
        if (inputs.needsMirror) return false
        return true
    }
}
