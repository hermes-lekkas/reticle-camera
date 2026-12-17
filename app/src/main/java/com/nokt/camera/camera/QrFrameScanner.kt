package com.nokt.camera.camera

import android.graphics.Bitmap
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Zero-clutter offline QR & Barcode detector fed from lightweight downsampled GL viewfinder frames.
 * Adds zero Camera2 stream combinations so it never destabilizes OEM HALs.
 */
class QrFrameScanner {

    private val scanner by lazy {
        val opts = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(
                Barcode.FORMAT_QR_CODE,
                Barcode.FORMAT_AZTEC,
                Barcode.FORMAT_DATA_MATRIX,
                Barcode.FORMAT_EAN_13,
                Barcode.FORMAT_UPC_A
            )
            .build()
        BarcodeScanning.getClient(opts)
    }

    suspend fun scanBitmap(frame: Bitmap): QrScanResult? {
        return try {
            suspendCancellableCoroutine { cont ->
                val img = InputImage.fromBitmap(frame, 0)
                scanner.process(img)
                    .addOnSuccessListener { barcodes ->
                        val first = barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }
                        val result = first?.rawValue?.trim()?.let { raw ->
                            val isUrl = first.valueType == Barcode.TYPE_URL ||
                                raw.startsWith("http://", ignoreCase = true) ||
                                raw.startsWith("https://", ignoreCase = true)
                            val label = if (isUrl) {
                                raw.removePrefix("https://").removePrefix("http://").take(32)
                            } else {
                                raw.take(32)
                            }
                            QrScanResult(rawValue = raw, displayLabel = label, isUrl = isUrl)
                        }
                        if (cont.isActive) cont.resume(result)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(null)
                    }
            }
        } catch (_: Throwable) {
            null
        }
    }
}
