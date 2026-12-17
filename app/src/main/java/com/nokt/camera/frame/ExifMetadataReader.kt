package com.nokt.camera.frame

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.math.roundToInt

object ExifMetadataReader {

    fun readFromBytes(
        jpegBytes: ByteArray,
        fallbackFocal35mm: Int? = null,
        fallbackAperture: Float? = null,
        fallbackIso: Int? = null,
        fallbackExposureNs: Long? = null
    ): ExifMetadata {
        val parsed = runCatching {
            ByteArrayInputStream(jpegBytes).use { parseStream(it) }
        }.getOrNull()

        return mergeWithFallbacks(
            parsed = parsed,
            fallbackFocal35mm = fallbackFocal35mm,
            fallbackAperture = fallbackAperture,
            fallbackIso = fallbackIso,
            fallbackExposureSec = fallbackExposureNs?.let { it / 1_000_000_000.0 }
        )
    }

    fun readFromUri(context: Context, uri: Uri): ExifMetadata {
        val parsed = runCatching {
            context.contentResolver.openInputStream(uri)?.use { parseStream(it) }
        }.getOrNull()

        return ExifMetadata(
            deviceMake = parsed?.deviceMake,
            deviceModel = parsed?.deviceModel,
            focalLength35mm = parsed?.focalLength35mm,
            aperture = parsed?.aperture,
            exposureTimeSec = parsed?.exposureTimeSec,
            iso = parsed?.iso,
            dateTimeOriginal = parsed?.dateTimeOriginal
        )
    }

    fun readOrientationFromBytes(jpegBytes: ByteArray): Int {
        return runCatching {
            ByteArrayInputStream(jpegBytes).use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }

    fun readOrientationFromUri(context: Context, uri: Uri): Int {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }

    private fun parseStream(stream: InputStream): ExifMetadata {
        val exif = ExifInterface(stream)
        val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim()?.takeIf { it.isNotEmpty() }
        val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()?.takeIf { it.isNotEmpty() }

        val focal35 = exif.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)
            .takeIf { it > 0 }
            ?: exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)
                .takeIf { it > 0.0 }
                ?.let { (it * 5.2).roundToInt().coerceIn(12, 300) }

        val aperture = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
            .takeIf { it > 0.0 }
            ?.toFloat()

        val expSec = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
            .takeIf { it > 0.0 }

        val iso = exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0)
            .takeIf { it > 0 }
            ?: exif.getAttributeInt(ExifInterface.TAG_ISO_SPEED, 0).takeIf { it > 0 }

        val dateOriginal = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            ?: exif.getAttribute(ExifInterface.TAG_DATETIME)

        return ExifMetadata(
            deviceMake = make,
            deviceModel = model,
            focalLength35mm = focal35,
            aperture = aperture,
            exposureTimeSec = expSec,
            iso = iso,
            dateTimeOriginal = dateOriginal
        )
    }

    private fun mergeWithFallbacks(
        parsed: ExifMetadata?,
        fallbackFocal35mm: Int?,
        fallbackAperture: Float?,
        fallbackIso: Int?,
        fallbackExposureSec: Double?
    ): ExifMetadata {
        return ExifMetadata(
            deviceMake = parsed?.deviceMake ?: Build.MANUFACTURER,
            deviceModel = parsed?.deviceModel ?: Build.MODEL,
            focalLength35mm = parsed?.focalLength35mm ?: fallbackFocal35mm,
            aperture = parsed?.aperture ?: fallbackAperture,
            exposureTimeSec = parsed?.exposureTimeSec ?: fallbackExposureSec,
            iso = parsed?.iso ?: fallbackIso,
            dateTimeOriginal = parsed?.dateTimeOriginal ?: ExifMetadata.nowExifDateString()
        )
    }
}
