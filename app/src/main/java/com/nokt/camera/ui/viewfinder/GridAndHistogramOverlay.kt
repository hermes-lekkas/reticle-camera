package com.nokt.camera.ui.viewfinder

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.nokt.camera.camera.GridOverlayMode
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import com.nokt.camera.camera.DetectedFaceBox
import com.nokt.camera.camera.HistogramMode
import com.nokt.camera.camera.HorizonLevelState
import com.nokt.camera.gl.HistogramData
import com.nokt.camera.ui.theme.NoktTextStyles
import kotlin.math.roundToInt

import com.nokt.camera.ui.theme.NoktColors

data class FocusReticleState(
    val xPx: Float,
    val yPx: Float,
    val triggerId: Long,
    val evOffsetLabel: String? = null,
    val evNormalized: Float = 0f, // -1f..+1f for visual attached Sun EV rail
    val isLocked: Boolean = false
)

@Composable
fun CompositionGridOverlay(
    mode: GridOverlayMode,
    modifier: Modifier = Modifier
) {
    if (mode == GridOverlayMode.OFF) return

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val lineColor = Color.White.copy(alpha = 0.24f)
        val stroke = 0.75.dp.toPx()

        when (mode) {
            GridOverlayMode.OFF -> Unit
            GridOverlayMode.RULE_OF_THIRDS -> {
                for (i in 1..2) {
                    val x = w * i / 3f
                    val y = h * i / 3f
                    drawLine(lineColor, Offset(x, 0f), Offset(x, h), stroke)
                    drawLine(lineColor, Offset(0f, y), Offset(w, y), stroke)
                }
            }
            GridOverlayMode.GOLDEN_RATIO -> {
                val phi = 0.381966f
                val inv = 1f - phi
                drawLine(lineColor, Offset(w * phi, 0f), Offset(w * phi, h), stroke)
                drawLine(lineColor, Offset(w * inv, 0f), Offset(w * inv, h), stroke)
                drawLine(lineColor, Offset(0f, h * phi), Offset(w, h * phi), stroke)
                drawLine(lineColor, Offset(0f, h * inv), Offset(w, h * inv), stroke)
            }
            GridOverlayMode.SQUARE_1_1 -> {
                val side = minOf(w, h)
                val top = (h - side) / 2f
                val left = (w - side) / 2f
                val mask = Color.Black.copy(alpha = 0.68f)
                if (top > 0f) {
                    drawRect(mask, Offset.Zero, Size(w, top))
                    drawRect(mask, Offset(0f, top + side), Size(w, h - top - side))
                }
                if (left > 0f) {
                    drawRect(mask, Offset.Zero, Size(left, h))
                    drawRect(mask, Offset(left + side, 0f), Size(w - left - side, h))
                }
                drawRect(
                    color = Color.White.copy(alpha = 0.40f),
                    topLeft = Offset(left, top),
                    size = Size(side, side),
                    style = Stroke(width = 0.75.dp.toPx())
                )
            }
            GridOverlayMode.XPAN_65_24 -> {
                val targetHeight = (w * (24f / 65f)).coerceAtMost(h)
                val top = (h - targetHeight) / 2f
                val mask = Color.Black.copy(alpha = 0.78f)
                drawRect(mask, Offset.Zero, Size(w, top))
                drawRect(mask, Offset(0f, top + targetHeight), Size(w, h - top - targetHeight))
                drawLine(Color.White.copy(alpha = 0.45f), Offset(0f, top), Offset(w, top), 0.75.dp.toPx())
                drawLine(
                    Color.White.copy(alpha = 0.45f),
                    Offset(0f, top + targetHeight),
                    Offset(w, top + targetHeight),
                    0.75.dp.toPx()
                )
            }
            GridOverlayMode.CINEMA_239 -> {
                val targetHeight = (w / 2.39f).coerceAtMost(h)
                val top = (h - targetHeight) / 2f
                val mask = Color.Black.copy(alpha = 0.72f)
                drawRect(mask, Offset.Zero, Size(w, top))
                drawRect(mask, Offset(0f, top + targetHeight), Size(w, h - top - targetHeight))
                drawLine(Color.White.copy(alpha = 0.42f), Offset(0f, top), Offset(w, top), 0.75.dp.toPx())
                drawLine(Color.White.copy(alpha = 0.42f), Offset(0f, top + targetHeight), Offset(w, top + targetHeight), 0.75.dp.toPx())
            }
            GridOverlayMode.SOCIAL_9_16 -> {
                // Title-safe & Reels/TikTok 9:16 social framing safe zone
                val safeLeft = w * 0.06f
                val safeRight = w * 0.84f
                val safeTop = h * 0.14f
                val safeBottom = h * 0.80f
                drawRect(
                    color = Color.White.copy(alpha = 0.34f),
                    topLeft = Offset(safeLeft, safeTop),
                    size = Size(safeRight - safeLeft, safeBottom - safeTop),
                    style = Stroke(width = 0.75.dp.toPx())
                )
                // Crosshair center
                drawLine(lineColor, Offset(w * 0.5f - 10.dp.toPx(), h * 0.5f), Offset(w * 0.5f + 10.dp.toPx(), h * 0.5f), stroke)
                drawLine(lineColor, Offset(w * 0.5f, h * 0.5f - 10.dp.toPx()), Offset(w * 0.5f, h * 0.5f + 10.dp.toPx()), stroke)
            }
        }
    }
}

/**
 * Hardware Face & Eye Autofocus Tracking Brackets (Leica / Sony rangefinder style).
 */
@Composable
fun FaceTrackingOverlay(
    faces: List<DetectedFaceBox>,
    modifier: Modifier = Modifier
) {
    if (faces.isEmpty()) return
    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val stroke = 1.3.dp.toPx()
        val shadow = 2.4.dp.toPx()

        faces.forEachIndexed { idx, box ->
            val l = (box.left * w).coerceIn(0f, w)
            val t = (box.top * h).coerceIn(0f, h)
            val r = (box.right * w).coerceIn(0f, w)
            val b = (box.bottom * h).coerceIn(0f, h)
            val bw = (r - l).coerceAtLeast(18f)
            val bh = (b - t).coerceAtLeast(18f)
            val corner = (minOf(bw, bh) * 0.22f).coerceIn(7.dp.toPx(), 16.dp.toPx())
            val col = if (idx == 0) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.55f)
            val shCol = Color.Black.copy(alpha = 0.42f)

            fun drawBracket(c: Color, sw: Float) {
                drawLine(c, Offset(l, t), Offset(l + corner, t), sw, StrokeCap.Round)
                drawLine(c, Offset(l, t), Offset(l, t + corner), sw, StrokeCap.Round)
                drawLine(c, Offset(r, t), Offset(r - corner, t), sw, StrokeCap.Round)
                drawLine(c, Offset(r, t), Offset(r, t + corner), sw, StrokeCap.Round)
                drawLine(c, Offset(l, b), Offset(l + corner, b), sw, StrokeCap.Round)
                drawLine(c, Offset(l, b), Offset(l, b - corner), sw, StrokeCap.Round)
                drawLine(c, Offset(r, b), Offset(r - corner, b), sw, StrokeCap.Round)
                drawLine(c, Offset(r, b), Offset(r, b - corner), sw, StrokeCap.Round)
            }
            drawBracket(shCol, shadow)
            drawBracket(col, stroke)
        }
    }
}

@Composable
fun LiveHistogramWidget(
    data: HistogramData,
    mode: HistogramMode,
    onToggleMode: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (mode == HistogramMode.OFF) return

    Box(
        modifier = modifier
            .width(106.dp)
            .height(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(NoktColors.GlassSurface)
            .border(0.75.dp, NoktColors.GlassBorder, RoundedCornerShape(8.dp))
            .let { base -> if (onToggleMode != null) base.clickable(onClick = onToggleMode) else base }
            .padding(horizontal = 5.dp, vertical = 4.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            for (q in 1..3) {
                val qx = w * q / 4f
                drawLine(
                    color = Color.White.copy(alpha = 0.10f),
                    start = Offset(qx, 0f),
                    end = Offset(qx, h),
                    strokeWidth = 0.5.dp.toPx()
                )
            }

            fun drawChannel(bins: FloatArray, fillTop: Color, strokeCol: Color) {
                if (bins.isEmpty()) return
                val stepX = w / (bins.size - 1).coerceAtLeast(1)
                val fillPath = Path().apply {
                    moveTo(0f, h)
                    for (i in bins.indices) {
                        lineTo(i * stepX, h - (bins[i].coerceIn(0f, 1f) * h))
                    }
                    lineTo(w, h)
                    close()
                }
                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(listOf(fillTop, Color.Transparent))
                )
                val strokePath = Path().apply {
                    for (i in bins.indices) {
                        val x = i * stepX
                        val y = h - (bins[i].coerceIn(0f, 1f) * h)
                        if (i == 0) moveTo(x, y) else lineTo(x, y)
                    }
                }
                drawPath(strokePath, color = strokeCol, style = Stroke(0.85.dp.toPx()))
            }

            if (mode == HistogramMode.WAVEFORM) {
                // Pro Cinema 32x16 Luma Waveform Scope (IRE 0..100 left-to-right across frame)
                val cols = 32
                val rows = 16
                val cellW = w / cols.toFloat()
                val cellH = h / rows.toFloat()
                // 50% IRE reference line
                drawLine(
                    color = Color.White.copy(alpha = 0.18f),
                    start = Offset(0f, h * 0.5f),
                    end = Offset(w, h * 0.5f),
                    strokeWidth = 0.5.dp.toPx()
                )
                for (c in 0 until cols) {
                    for (r in 0 until rows) {
                        val intensity = data.waveform.getOrElse(c * rows + r) { 0f }
                        if (intensity > 0.08f) {
                            val topY = h - ((r + 1) * cellH)
                            drawRect(
                                color = Color(0xFF34D399).copy(alpha = (intensity * 0.92f).coerceIn(0.12f, 0.95f)),
                                topLeft = Offset(c * cellW, topY),
                                size = Size(cellW.coerceAtLeast(1.2f), cellH.coerceAtLeast(1.2f))
                            )
                        }
                    }
                }
            } else if (mode == HistogramMode.RGB) {
                drawChannel(data.red, Color(0x55FF453A), Color(0xCCFF453A))
                drawChannel(data.green, Color(0x5532D74B), Color(0xCC32D74B))
                drawChannel(data.blue, Color(0x550A84FF), Color(0xCC0A84FF))
            } else {
                drawChannel(data.luma, Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.88f))
            }
        }
    }
}

@Composable
fun AudioLevelMeterPill(
    level: Float,
    isMuted: Boolean,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color.Black.copy(alpha = 0.58f))
            .border(0.75.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = if (isMuted) "MUTE" else "dB",
            style = NoktTextStyles.TelemetrySmall.copy(fontSize = 8.sp),
            color = NoktColors.TextSecondary
        )
        if (!isMuted) {
            val segments = 10
            val lit = (level.coerceIn(0f, 1f) * segments).roundToInt()
            for (i in 0 until segments) {
                val active = i < lit
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(if (i >= 8) 9.dp else 7.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            when {
                                !active -> Color.White.copy(alpha = 0.14f)
                                i >= 8 -> Color.White
                                else -> Color.White.copy(alpha = 0.78f)
                            }
                        )
                )
            }
        }
    }
}

@Composable
fun FocusReticleOverlay(
    reticle: FocusReticleState?,
    modifier: Modifier = Modifier
) {
    if (reticle == null) return

    val scaleAnim = remember(reticle.triggerId) { Animatable(1.38f) }
    LaunchedEffect(reticle.triggerId) {
        scaleAnim.animateTo(
            targetValue = 1.0f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        )
    }

    val boxDp = 64.dp
    val halfPx = 32f * LocalDensity.current.density

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (reticle.xPx - halfPx).roundToInt(),
                        (reticle.yPx - halfPx).roundToInt()
                    )
                }
                .size(boxDp)
        ) {
            val s = scaleAnim.value
            val inset = (size.width * (1f - 1f / s) * 0.5f).coerceAtLeast(0f)
            val corner = 11.dp.toPx()
            val stroke = 1.35.dp.toPx()
            val shadowStroke = 2.6.dp.toPx()
            val shadowColor = Color.Black.copy(alpha = 0.45f)
            val color = if (reticle.isLocked) NoktColors.AccentManualAmber else Color.White.copy(alpha = 0.94f)

            val left = inset
            val top = inset
            val right = size.width - inset
            val bottom = size.height - inset

            fun drawCorners(c: Color, w: Float) {
                drawLine(c, Offset(left, top), Offset(left + corner, top), w, StrokeCap.Round)
                drawLine(c, Offset(left, top), Offset(left, top + corner), w, StrokeCap.Round)
                drawLine(c, Offset(right, top), Offset(right - corner, top), w, StrokeCap.Round)
                drawLine(c, Offset(right, top), Offset(right, top + corner), w, StrokeCap.Round)
                drawLine(c, Offset(left, bottom), Offset(left + corner, bottom), w, StrokeCap.Round)
                drawLine(c, Offset(left, bottom), Offset(left, bottom - corner), w, StrokeCap.Round)
                drawLine(c, Offset(right, bottom), Offset(right - corner, bottom), w, StrokeCap.Round)
                drawLine(c, Offset(right, bottom), Offset(right, bottom - corner), w, StrokeCap.Round)
            }

            drawCorners(shadowColor, shadowStroke)
            drawCorners(color, stroke)

            drawCircle(
                color = color.copy(alpha = 0.92f),
                radius = 1.75.dp.toPx(),
                center = Offset(size.width / 2f, size.height / 2f)
            )
        }

        // Attached iOS / ColorOS vertical Sun (☀) EV exposure slider rail beside the focus square!
        Canvas(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (reticle.xPx + halfPx + 8f).roundToInt(),
                        (reticle.yPx - halfPx).roundToInt()
                    )
                }
                .width(18.dp)
                .height(boxDp)
        ) {
            val railX = size.width / 2f
            val topY = 6.dp.toPx()
            val botY = size.height - 6.dp.toPx()
            val sunY = ((botY + topY) * 0.5f) - (reticle.evNormalized.coerceIn(-1f, 1f) * ((botY - topY) * 0.44f))
            val railColor = if (reticle.isLocked) NoktColors.AccentManualAmber else Color.White.copy(alpha = 0.94f)

            // Vertical hairline rail split cleanly around the sun icon
            drawLine(
                color = railColor.copy(alpha = 0.45f),
                start = Offset(railX, topY),
                end = Offset(railX, (sunY - 6.dp.toPx()).coerceAtLeast(topY)),
                strokeWidth = 1.1.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawLine(
                color = railColor.copy(alpha = 0.45f),
                start = Offset(railX, (sunY + 6.dp.toPx()).coerceAtMost(botY)),
                end = Offset(railX, botY),
                strokeWidth = 1.1.dp.toPx(),
                cap = StrokeCap.Round
            )
            // Crisp miniature optical Sun glyph
            drawCircle(color = railColor, radius = 2.6.dp.toPx(), center = Offset(railX, sunY))
            for (a in 0 until 8) {
                val rad = a * (Math.PI / 4.0)
                val r1 = 3.8.dp.toPx()
                val r2 = 5.2.dp.toPx()
                drawLine(
                    color = railColor,
                    start = Offset(railX + (r1 * kotlin.math.cos(rad)).toFloat(), sunY + (r1 * kotlin.math.sin(rad)).toFloat()),
                    end = Offset(railX + (r2 * kotlin.math.cos(rad)).toFloat(), sunY + (r2 * kotlin.math.sin(rad)).toFloat()),
                    strokeWidth = 1.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }

        // Optional live EV or AE/AF Lock tag directly below the focus reticle
        val tag = when {
            reticle.isLocked -> "AE/AF Lock"
            !reticle.evOffsetLabel.isNullOrBlank() -> reticle.evOffsetLabel
            else -> null
        }
        if (tag != null) {
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (reticle.xPx - halfPx).roundToInt(),
                            (reticle.yPx + halfPx + 6f).roundToInt()
                        )
                    }
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = tag,
                    style = NoktTextStyles.TelemetrySmall.copy(fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold),
                    color = if (reticle.isLocked) NoktColors.AccentManualAmber else Color.White
                )
            }
        }
    }
}

/**
 * Precision digital spirit level horizon hairline inspired by Leica / ColorOS Pro.
 * Snaps luminous white when level within ±1.1°.
 */
@Composable
fun SpiritLevelOverlay(
    level: HorizonLevelState,
    modifier: Modifier = Modifier
) {
    if (!level.isVisible) return

    Canvas(modifier = modifier.fillMaxSize()) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val flankGap = 34.dp.toPx()
        val flankLen = 14.dp.toPx()
        val barHalf = 28.dp.toPx()

        val color = if (level.isLevel) Color.White else Color.White.copy(alpha = 0.42f)
        val stroke = if (level.isLevel) 1.6.dp.toPx() else 1.0.dp.toPx()

        // Fixed outer reference ticks
        drawLine(
            color = Color.White.copy(alpha = 0.35f),
            start = Offset(cx - flankGap - flankLen, cy),
            end = Offset(cx - flankGap, cy),
            strokeWidth = 1.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            color = Color.White.copy(alpha = 0.35f),
            start = Offset(cx + flankGap, cy),
            end = Offset(cx + flankGap + flankLen, cy),
            strokeWidth = 1.dp.toPx(),
            cap = StrokeCap.Round
        )

        // Rotating inner horizon bar
        rotate(degrees = -level.rollDegrees, pivot = Offset(cx, cy)) {
            drawLine(
                color = Color.Black.copy(alpha = 0.38f),
                start = Offset(cx - barHalf, cy),
                end = Offset(cx + barHalf, cy),
                strokeWidth = stroke + 1.5.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawLine(
                color = color,
                start = Offset(cx - barHalf, cy),
                end = Offset(cx + barHalf, cy),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
fun SelfTimerCountdownOverlay(
    secondsRemaining: Int,
    modifier: Modifier = Modifier
) {
    if (secondsRemaining <= 0) return

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.25f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = secondsRemaining.toString(),
            style = NoktTextStyles.DialValue.copy(
                fontSize = 86.sp,
                fontWeight = FontWeight.Light
            ),
            color = Color.White.copy(alpha = 0.92f)
        )
    }
}
