package com.nokt.camera.storage

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import androidx.heifwriter.HeifWriter
import com.nokt.camera.frame.ExifMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ExportImageFormat(
    val label: String,
    val mimeType: String,
    val extension: String,
    val minApi: Int = 1
) {
    JPEG("JPEG 95%", "image/jpeg", "jpg"),
    HEIF("HEIF", "image/heif", "heic", 28),
    WEBP("WebP", "image/webp", "webp"),
    PNG("PNG", "image/png", "png");

    val isSupportedOnDevice: Boolean get() = Build.VERSION.SDK_INT >= minApi
}

data class SavedMediaResult(
    val uri: Uri,
    val displayName: String,
    val mimeType: String
)

class MediaStoreSaver(private val context: Context) {

    suspend fun saveBitmap(
        bitmap: Bitmap,
        format: ExportImageFormat = ExportImageFormat.JPEG,
        exifMetadata: ExifMetadata? = null,
        preserveExif: Boolean = true,
        prefix: String = "RETICLE",
        quality: Int = 95
    ): Result<SavedMediaResult> = withContext(Dispatchers.IO) {
        runCatching {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

            // v2.0: HEIF requires API 28+ (HeifWriter); silently encode as JPEG on older
            // devices so every caller (camera pipeline + Lab) stays safe end-to-end.
            val effectiveFormat = if (format == ExportImageFormat.HEIF && !format.isSupportedOnDevice) {
                ExportImageFormat.JPEG
            } else format
            val fileName = "${prefix}_$timestamp.${effectiveFormat.extension}"

            // Encode to temp cache file first so we can write authentic EXIF tags reliably on all APIs
            val tempFile = File(context.cacheDir, "export_$fileName")
            try {
                if (effectiveFormat == ExportImageFormat.HEIF) {
                    encodeHeif(tempFile, bitmap, quality)
                } else {
                    FileOutputStream(tempFile).use { out ->
                        val compressFormat = when (effectiveFormat) {
                            ExportImageFormat.JPEG -> Bitmap.CompressFormat.JPEG
                            ExportImageFormat.PNG -> Bitmap.CompressFormat.PNG
                            ExportImageFormat.HEIF -> Bitmap.CompressFormat.JPEG // unreachable, guarded above
                            ExportImageFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                Bitmap.CompressFormat.WEBP_LOSSY
                            } else {
                                @Suppress("DEPRECATION")
                                Bitmap.CompressFormat.WEBP
                            }
                        }
                        val effectiveQuality = if (effectiveFormat == ExportImageFormat.PNG) 100 else quality.coerceIn(60, 100)
                        check(bitmap.compress(compressFormat, effectiveQuality, out)) {
                            "Bitmap compression failed"
                        }
                    }
                }

                if (effectiveFormat == ExportImageFormat.JPEG && preserveExif && exifMetadata != null) {
                    writeExifToFile(tempFile, exifMetadata)
                }

                val savedUri = commitToDcimNokt(tempFile, fileName, effectiveFormat.mimeType)
                SavedMediaResult(uri = savedUri, displayName = fileName, mimeType = effectiveFormat.mimeType)
            } finally {
                tempFile.delete()
            }
        }
    }

    /**
     * v2.0 Pristine Pipeline: persists the device ISP's original JPEG payload byte-for-byte
     * with zero decode / re-encode generation loss. Optionally appends GPS + software tags
     * (a metadata-only edit that never touches the JPEG bitstream). Works for standard JPEG
     * and Ultra HDR (JPEG_R) payloads alike.
     */
    suspend fun saveJpegBytes(
        jpegBytes: ByteArray,
        exifMetadata: ExifMetadata? = null,
        prefix: String = "RETICLE"
    ): Result<SavedMediaResult> = withContext(Dispatchers.IO) {
        runCatching {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
            val fileName = "${prefix}_$timestamp.jpg"
            val tempFile = File(context.cacheDir, "export_$fileName")
            try {
                tempFile.writeBytes(jpegBytes)
                if (exifMetadata != null && exifMetadata.latitude != null && exifMetadata.longitude != null) {
                    writeExifToFile(tempFile, exifMetadata)
                }
                val savedUri = commitToDcimNokt(tempFile, fileName, "image/jpeg")
                SavedMediaResult(uri = savedUri, displayName = fileName, mimeType = "image/jpeg")
            } finally {
                tempFile.delete()
            }
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
    private fun encodeHeif(tempFile: File, bitmap: Bitmap, quality: Int) {
        val writer = HeifWriter.Builder(
            tempFile.absolutePath,
            bitmap.width,
            bitmap.height,
            HeifWriter.INPUT_MODE_BITMAP
        )
            .setQuality(quality.coerceIn(60, 100))
            .build()
        try {
            writer.addBitmap(bitmap)
            writer.stop(10_000L)
        } finally {
            writer.close()
        }
    }

    suspend fun saveRawDng(
        dngBytes: ByteArray,
        prefix: String = "RETICLE"
    ): Result<SavedMediaResult> = withContext(Dispatchers.IO) {
        runCatching {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
            val fileName = "${prefix}_$timestamp.dng"
            val tempFile = File(context.cacheDir, "export_$fileName")
            try {
                tempFile.writeBytes(dngBytes)
                val savedUri = commitToDcimNokt(tempFile, fileName, "image/x-adobe-dng")
                SavedMediaResult(uri = savedUri, displayName = fileName, mimeType = "image/x-adobe-dng")
            } finally {
                tempFile.delete()
            }
        }
    }

    suspend fun saveVideoFile(
        sourceMp4: File,
        prefix: String = "RETICLE_VID"
    ): Result<SavedMediaResult> = withContext(Dispatchers.IO) {
        runCatching {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "${prefix}_$timestamp.mp4"
            val savedUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/Reticle")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val uri = resolver.insert(collection, values)
                    ?: error("MediaStore video insert returned null")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        sourceMp4.inputStream().use { it.copyTo(out) }
                    } ?: error("Unable to open MediaStore video stream")
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    uri
                } catch (t: Throwable) {
                    resolver.delete(uri, null, null)
                    throw t
                }
            } else {
                @Suppress("DEPRECATION")
                val dcimDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                    "Reticle"
                ).apply { mkdirs() }
                val destFile = File(dcimDir, fileName)
                sourceMp4.copyTo(destFile, overwrite = true)
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(destFile.absolutePath),
                    arrayOf("video/mp4"),
                    null
                )
                Uri.fromFile(destFile)
            }
            SavedMediaResult(uri = savedUri, displayName = fileName, mimeType = "video/mp4")
        }
    }

    private fun commitToDcimNokt(sourceFile: File, displayName: String, mimeType: String): Uri {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/Reticle")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values)
                ?: error("MediaStore insert returned null for $displayName")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { it.copyTo(out) }
                } ?: error("Unable to open MediaStore output stream")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
        } else {
            @Suppress("DEPRECATION")
            val dcimDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                "Reticle"
            ).apply { mkdirs() }
            val destFile = File(dcimDir, displayName)
            sourceFile.copyTo(destFile, overwrite = true)
            MediaScannerConnection.scanFile(
                context,
                arrayOf(destFile.absolutePath),
                arrayOf(mimeType),
                null
            )
            Uri.fromFile(destFile)
        }
    }

    private fun writeExifToFile(file: File, meta: ExifMetadata) {
        runCatching {
            val exif = ExifInterface(file.absolutePath)
            meta.deviceMake?.let { exif.setAttribute(ExifInterface.TAG_MAKE, it) }
            meta.deviceModel?.let { exif.setAttribute(ExifInterface.TAG_MODEL, it) }
            meta.iso?.let { exif.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, it.toString()) }
            meta.exposureTimeSec?.let {
                exif.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, it.toString())
            }
            meta.aperture?.let {
                exif.setAttribute(ExifInterface.TAG_F_NUMBER, String.format(Locale.US, "%.2f", it))
            }
            meta.focalLength35mm?.let {
                exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, it.toString())
            }
            meta.dateTimeOriginal?.let {
                exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, it)
                exif.setAttribute(ExifInterface.TAG_DATETIME, it)
            }
            if (meta.latitude != null && meta.longitude != null) {
                exif.setLatLong(meta.latitude, meta.longitude)
            }
            exif.setAttribute(ExifInterface.TAG_SOFTWARE, "Reticle Pro Camera")
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            exif.saveAttributes()
        }
    }
}
