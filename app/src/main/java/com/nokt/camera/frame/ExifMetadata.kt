package com.nokt.camera.frame

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class ExifMetadata(
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val focalLength35mm: Int? = null,
    val aperture: Float? = null,
    val exposureTimeSec: Double? = null,
    val iso: Int? = null,
    val dateTimeOriginal: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null
) {
    fun formatDeviceLabel(): String {
        val model = deviceModel?.trim().orEmpty()
        val make = deviceMake?.trim().orEmpty()
        return when {
            model.isNotEmpty() && make.isNotEmpty() && !model.startsWith(make, ignoreCase = true) ->
                "$make $model"
            model.isNotEmpty() -> model
            make.isNotEmpty() -> make
            else -> "RETICLE CAMERA"
        }
    }

    fun formatExposureTime(): String? {
        val sec = exposureTimeSec ?: return null
        if (sec <= 0.0) return null
        return if (sec >= 0.5) {
            if (sec >= 1.0 && abs(sec - sec.roundToInt()) < 0.05) {
                "${sec.roundToInt()}s"
            } else {
                String.format(Locale.US, "%.1fs", sec)
            }
        } else {
            val denom = (1.0 / sec).roundToInt().coerceAtLeast(1)
            "1/${denom}s"
        }
    }

    fun formatAperture(): String? {
        val f = aperture ?: return null
        if (f <= 0f) return null
        return String.format(Locale.US, "f/%.1f", f)
    }

    fun formatFocalLength(): String? {
        val mm = focalLength35mm ?: return null
        if (mm <= 0) return null
        return "${mm}mm"
    }

    fun formatIso(): String? {
        val value = iso ?: return null
        if (value <= 0) return null
        return "ISO $value"
    }

    fun formatTelemetryLine(): String {
        val parts = listOfNotNull(
            formatFocalLength(),
            formatAperture(),
            formatExposureTime(),
            formatIso()
        )
        return if (parts.isNotEmpty()) {
            parts.joinToString(" · ")
        } else {
            "RETICLE OPTICS · 3D LUT"
        }
    }

    fun formatFilmStampDate(): String {
        val raw = dateTimeOriginal?.trim()
        if (!raw.isNullOrEmpty() && raw.length >= 10) {
            // Typical EXIF format: "2026:12:11 00:15:42" -> "'26 12 11"
            val cleaned = raw.substring(0, 10).replace(':', ' ').replace('-', ' ')
            val parts = cleaned.split(' ').filter { it.isNotBlank() }
            if (parts.size == 3 && parts[0].length == 4) {
                return "'${parts[0].takeLast(2)} ${parts[1]} ${parts[2]}"
            }
        }
        return SimpleDateFormat("''yy MM dd", Locale.US).format(Date())
    }

    companion object {
        fun nowExifDateString(): String =
            SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date())
    }
}
