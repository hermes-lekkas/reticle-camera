package com.nokt.camera.frame

import android.graphics.Bitmap
import android.graphics.Matrix
import com.nokt.camera.camera.CaptureAspectRatio
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

object BitmapTransformUtils {

    /**
     * Crops a bitmap to the requested capture aspect ratio (4:3 native, 16:9, 1:1, or 65:24 XPAN)
     * preserving the source's portrait/landscape orientation.
     */
    fun cropToCaptureAspect(source: Bitmap, ratio: CaptureAspectRatio): Bitmap {
        val targetLongOverShort = ratio.aspectFloat ?: return source
        return cropToNumericAspect(source, targetLongOverShort, preserveOrientation = true)
    }

    fun applyAnamorphicDesqueeze(source: Bitmap, factor: Float): Bitmap {
        if (factor <= 1.01f) return source
        val newW = (source.width * factor).roundToInt().coerceAtMost(8192)
        val newH = source.height
        return Bitmap.createScaledBitmap(source, newW, newH, true)
    }

    /**
     * Applies fine straighten rotation (-45°..+45°), 90° quarter-turns, horizontal/vertical flip,
     * and optional aspect crop without leaving black corners.
     */
    fun applyStraightenAndCrop(
        source: Bitmap,
        straightenDegrees: Float,
        quarterTurns: Int,
        targetAspect: Float?, // null = keep free/current aspect
        flipHorizontal: Boolean = false,
        flipVertical: Boolean = false
    ): Bitmap {
        var current = source
        var ownsCurrent = false

        val normalizedQuarter = ((quarterTurns % 4) + 4) % 4
        if (normalizedQuarter != 0 || flipHorizontal || flipVertical) {
            val mat = Matrix().apply {
                if (normalizedQuarter != 0) postRotate(normalizedQuarter * 90f)
                if (flipHorizontal || flipVertical) {
                    postScale(if (flipHorizontal) -1f else 1f, if (flipVertical) -1f else 1f)
                }
            }
            val transformed = Bitmap.createBitmap(current, 0, 0, current.width, current.height, mat, true)
            if (ownsCurrent && !current.isRecycled) current.recycle()
            current = transformed
            ownsCurrent = true
        }

        if (abs(straightenDegrees) > 0.05f) {
            val rad = Math.toRadians(abs(straightenDegrees.toDouble()))
            val w = current.width.toDouble()
            val h = current.height.toDouble()
            // Compute largest inscribed rectangle scale so straightened photo has zero black triangles
            val sinA = sin(rad)
            val cosA = cos(rad)
            val scaleW = (w * cosA + h * sinA) / w
            val scaleH = (w * sinA + h * cosA) / h
            val zoomFactor = maxOf(scaleW, scaleH).toFloat()

            val mat = Matrix().apply {
                postRotate(straightenDegrees, current.width / 2f, current.height / 2f)
            }
            val rotated = Bitmap.createBitmap(current, 0, 0, current.width, current.height, mat, true)
            val cropW = (current.width / zoomFactor).roundToInt().coerceIn(1, rotated.width)
            val cropH = (current.height / zoomFactor).roundToInt().coerceIn(1, rotated.height)
            val left = ((rotated.width - cropW) / 2).coerceAtLeast(0)
            val top = ((rotated.height - cropH) / 2).coerceAtLeast(0)
            val inscribed = Bitmap.createBitmap(rotated, left, top, cropW, cropH)
            rotated.recycle()
            if (ownsCurrent && !current.isRecycled) current.recycle()
            current = inscribed
            ownsCurrent = true
        }

        if (targetAspect != null && targetAspect > 0.1f) {
            val cropped = cropToNumericAspect(current, targetAspect, preserveOrientation = false)
            if (ownsCurrent && cropped !== current && !current.isRecycled) current.recycle()
            current = cropped
        }

        return current
    }

    private fun cropToNumericAspect(
        source: Bitmap,
        targetAspect: Float,
        preserveOrientation: Boolean
    ): Bitmap {
        val w = source.width
        val h = source.height
        val desiredRatio = if (preserveOrientation) {
            // For XPAN (65:24), always produce wide panoramic crop regardless of portrait holding
            if (targetAspect > 2.2f) {
                targetAspect
            } else if (h > w) {
                1f / targetAspect
            } else {
                targetAspect
            }
        } else {
            targetAspect
        }

        val currentRatio = w.toFloat() / h.coerceAtLeast(1).toFloat()
        if (abs(currentRatio - desiredRatio) < 0.015f) return source

        val cropW: Int
        val cropH: Int
        if (currentRatio > desiredRatio) {
            cropH = h
            cropW = (h * desiredRatio).roundToInt().coerceIn(1, w)
        } else {
            cropW = w
            cropH = (w / desiredRatio).roundToInt().coerceIn(1, h)
        }
        val left = ((w - cropW) / 2).coerceAtLeast(0)
        val top = ((h - cropH) / 2).coerceAtLeast(0)
        return Bitmap.createBitmap(source, left, top, min(cropW, w - left), min(cropH, h - top))
    }
}
