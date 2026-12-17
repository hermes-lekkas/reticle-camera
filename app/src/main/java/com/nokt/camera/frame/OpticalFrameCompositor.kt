package com.nokt.camera.frame

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * High-DPI optical EXIF frame & film watermark compositor.
 * Scales typography, borders, and margins proportionally to the source image dimensions so
 * preview renders and 12–16MP full-res exports look identically crisp.
 */
object OpticalFrameCompositor {

    private const val COLOR_OPTICAL_RED = 0xFFE53935.toInt()
    private const val COLOR_MUSEUM_WHITE = 0xFFFAFAFA.toInt()
    private const val COLOR_INK_DARK = 0xFF141414.toInt()
    private const val COLOR_INK_MUTED = 0xFF6B6B70.toInt()
    private const val COLOR_DARKROOM_BG = 0xFF000000.toInt()
    private const val COLOR_DARKROOM_TEXT = 0xFFFFFFFF.toInt()
    private const val COLOR_DARKROOM_MUTED = 0xFF9A9AA0.toInt()
    private const val COLOR_HAIRLINE_LIGHT = 0xFFE2E2E6.toInt()
    private const val COLOR_HAIRLINE_DARK = 0xFF262626.toInt()

    fun applyFrame(
        source: Bitmap,
        template: FrameTemplate,
        metadata: ExifMetadata,
        photographerSignature: String = ""
    ): Bitmap {
        if (template == FrameTemplate.NONE) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }
        return when (template) {
            FrameTemplate.NONE -> source.copy(Bitmap.Config.ARGB_8888, false)
            FrameTemplate.CLASSIC_WHITE -> renderBorderedFrame(
                source = source,
                metadata = metadata,
                bgColor = COLOR_MUSEUM_WHITE,
                primaryTextColor = COLOR_INK_DARK,
                secondaryTextColor = COLOR_INK_MUTED,
                hairlineColor = COLOR_HAIRLINE_LIGHT
            )
            FrameTemplate.DARKROOM_BLACK -> renderBorderedFrame(
                source = source,
                metadata = metadata,
                bgColor = COLOR_DARKROOM_BG,
                primaryTextColor = COLOR_DARKROOM_TEXT,
                secondaryTextColor = COLOR_DARKROOM_MUTED,
                hairlineColor = COLOR_HAIRLINE_DARK
            )
            FrameTemplate.ASYMMETRIC_POLAROID -> renderAsymmetricPolaroid(
                source = source,
                metadata = metadata,
                signature = photographerSignature
            )
            FrameTemplate.MINIMAL_CORNER_STAMP -> renderMinimalCornerStamp(
                source = source,
                metadata = metadata
            )
        }
    }

    private fun renderBorderedFrame(
        source: Bitmap,
        metadata: ExifMetadata,
        bgColor: Int,
        primaryTextColor: Int,
        secondaryTextColor: Int,
        hairlineColor: Int
    ): Bitmap {
        val w = source.width
        val h = source.height
        val shortEdge = min(w, h).toFloat()

        val sideBorder = (shortEdge * 0.042f).roundToInt().coerceAtLeast(14)
        val topBorder = sideBorder
        val bottomChin = (shortEdge * 0.145f).roundToInt().coerceAtLeast(56)

        val outW = w + sideBorder * 2
        val outH = h + topBorder + bottomChin

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(bgColor)

        canvas.drawBitmap(source, sideBorder.toFloat(), topBorder.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))

        // Subtle image hairline stroke
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = hairlineColor
            style = Paint.Style.STROKE
            strokeWidth = (shortEdge * 0.0012f).coerceAtLeast(1f)
        }
        canvas.drawRect(
            RectF(
                sideBorder.toFloat(),
                topBorder.toFloat(),
                (sideBorder + w).toFloat(),
                (topBorder + h).toFloat()
            ),
            borderPaint
        )

        val footerCenterY = topBorder + h + bottomChin * 0.54f
        val leftX = sideBorder.toFloat()
        val rightX = (sideBorder + w).toFloat()

        // Left: Device / Lens label
        val titleSize = (shortEdge * 0.028f).coerceIn(13f, 96f)
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryTextColor
            textSize = titleSize
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.06f
        }
        val deviceText = metadata.formatDeviceLabel().uppercase()
        val titleBaseline = footerCenterY - (titlePaint.descent() + titlePaint.ascent()) / 2f
        canvas.drawText(deviceText, leftX, titleBaseline, titlePaint)

        // Optical red rangefinder dot immediately after device label
        val titleWidth = titlePaint.measureText(deviceText)
        val dotRadius = (titleSize * 0.16f).coerceAtLeast(3f)
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_OPTICAL_RED
            style = Paint.Style.FILL
        }
        canvas.drawCircle(leftX + titleWidth + dotRadius * 3.4f, footerCenterY, dotRadius, dotPaint)

        // Right: Tabular monospace EXIF telemetry
        val exifSize = (shortEdge * 0.023f).coerceIn(11f, 80f)
        val exifPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = secondaryTextColor
            textSize = exifSize
            typeface = Typeface.MONOSPACE
            textAlign = Paint.Align.RIGHT
            fontFeatureSettings = "tnum"
        }
        val telemetry = metadata.formatTelemetryLine()
        val exifBaseline = footerCenterY - (exifPaint.descent() + exifPaint.ascent()) / 2f
        canvas.drawText(telemetry, rightX, exifBaseline, exifPaint)

        return out
    }

    private fun renderAsymmetricPolaroid(
        source: Bitmap,
        metadata: ExifMetadata,
        signature: String
    ): Bitmap {
        val w = source.width
        val h = source.height
        val shortEdge = min(w, h).toFloat()

        val sideBorder = (shortEdge * 0.055f).roundToInt().coerceAtLeast(18)
        val topBorder = (shortEdge * 0.058f).roundToInt().coerceAtLeast(18)
        val bottomChin = (shortEdge * 0.24f).roundToInt().coerceAtLeast(88)

        val outW = w + sideBorder * 2
        val outH = h + topBorder + bottomChin

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(0xFFF6F5F1.toInt()) // Warm cotton gallery paper

        canvas.drawBitmap(source, sideBorder.toFloat(), topBorder.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))

        val centerX = outW / 2f
        val chinTop = (topBorder + h).toFloat()

        // Small optical red dot centered above caption
        val dotRadius = (shortEdge * 0.0055f).coerceAtLeast(3f)
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_OPTICAL_RED
            style = Paint.Style.FILL
        }
        canvas.drawCircle(centerX, chinTop + bottomChin * 0.24f, dotRadius, dotPaint)

        // Primary device title
        val titleSize = (shortEdge * 0.027f).coerceIn(12f, 92f)
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_INK_DARK
            textSize = titleSize
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.12f
        }
        canvas.drawText(
            metadata.formatDeviceLabel().uppercase(),
            centerX,
            chinTop + bottomChin * 0.48f,
            titlePaint
        )

        // Monospace telemetry line
        val exifSize = (shortEdge * 0.021f).coerceIn(10f, 72f)
        val exifPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_INK_MUTED
            textSize = exifSize
            typeface = Typeface.MONOSPACE
            textAlign = Paint.Align.CENTER
            fontFeatureSettings = "tnum"
        }
        canvas.drawText(
            metadata.formatTelemetryLine(),
            centerX,
            chinTop + bottomChin * 0.68f,
            exifPaint
        )

        // Optional custom photographer signature
        val cleanSig = signature.trim()
        if (cleanSig.isNotEmpty()) {
            val sigSize = (shortEdge * 0.020f).coerceIn(10f, 68f)
            val sigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF3A3A3E.toInt()
                textSize = sigSize
                typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
                textAlign = Paint.Align.CENTER
                letterSpacing = 0.04f
            }
            val label = if (cleanSig.startsWith("Shot by", ignoreCase = true)) {
                cleanSig
            } else {
                "Shot by $cleanSig"
            }
            canvas.drawText(label, centerX, chinTop + bottomChin * 0.87f, sigPaint)
        }

        return out
    }

    private fun renderMinimalCornerStamp(
        source: Bitmap,
        metadata: ExifMetadata
    ): Bitmap {
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val w = out.width.toFloat()
        val h = out.height.toFloat()
        val shortEdge = min(w, h)

        val padX = shortEdge * 0.045f
        val padY = shortEdge * 0.042f

        val stampText = buildString {
            append(metadata.formatFilmStampDate())
            metadata.formatFocalLength()?.let { append("  ").append(it) }
            metadata.formatAperture()?.let { append(" ").append(it) }
        }

        val stampTextSize = (shortEdge * 0.026f).coerceIn(14f, 88f)
        val stampPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xEEFFB74D.toInt() // Warm vintage film-back quartz date amber
            textSize = stampTextSize
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
            letterSpacing = 0.08f
            fontFeatureSettings = "tnum"
            setShadowLayer(
                (stampTextSize * 0.22f).coerceAtLeast(2f),
                0f,
                (stampTextSize * 0.06f).coerceAtLeast(1f),
                Color.argb(185, 0, 0, 0)
            )
        }

        canvas.drawText(stampText, w - padX, h - padY, stampPaint)
        return out
    }
}
