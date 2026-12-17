package com.nokt.camera.ui.components

import android.graphics.Paint
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nokt.camera.ui.theme.NoktColors
import com.nokt.camera.ui.theme.NoktTextStyles
import kotlin.math.abs

/**
 * ColorOS 17 Hasselblad Master borderless engraved optical ruler wheel:
 * - Zero boxy borders; floats seamlessly over a dark gradient scrim
 * - Engraved numeric scale labels above major ticks (e.g. 100 · 400 · 1600)
 * - Optical warm amber center needle + tactile CLOCK_TICK haptics & limit feedback
 */
@Composable
fun HapticWheelDial(
    label: String,
    valueLabel: String,
    steps: List<String>,
    selectedIndex: Int,
    isAuto: Boolean,
    hapticsEnabled: Boolean,
    onSelectIndex: (Int) -> Unit,
    onResetAuto: () -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val currentIndexState = rememberUpdatedState(selectedIndex)
    val stepsState = rememberUpdatedState(steps)
    val onSelectState = rememberUpdatedState(onSelectIndex)
    var dragAccumPx by remember { mutableFloatStateOf(0f) }

    val tickLabelPaint = remember(density) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(175, 220, 220, 226)
            textAlign = Paint.Align.CENTER
            textSize = with(density) { 9.sp.toPx() }
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.NORMAL)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = label,
                    style = NoktTextStyles.TelemetrySmall,
                    color = NoktColors.TextSecondary
                )
                Text(
                    text = valueLabel,
                    style = NoktTextStyles.DialValue.copy(fontWeight = FontWeight.SemiBold),
                    color = if (isAuto) Color.White else NoktColors.AccentManualAmber
                )
            }

            GlassPill(
                onClick = {
                    if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    onResetAuto()
                },
                selected = isAuto,
                accentColor = Color.White,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "Auto",
                    style = NoktTextStyles.TelemetrySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (isAuto) Color.White else NoktColors.TextSecondary
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .pointerInput(steps.size) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragAccumPx = 0f },
                        onDragEnd = { dragAccumPx = 0f },
                        onHorizontalDrag = { _, dragAmount ->
                            val stepPx = 24f
                            dragAccumPx -= dragAmount
                            val deltaSteps = (dragAccumPx / stepPx).toInt()
                            if (deltaSteps != 0) {
                                dragAccumPx -= deltaSteps * stepPx
                                val maxIdx = (stepsState.value.size - 1).coerceAtLeast(0)
                                val nextIdx = (currentIndexState.value + deltaSteps).coerceIn(0, maxIdx)
                                if (nextIdx != currentIndexState.value) {
                                    if (hapticsEnabled) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                    onSelectState.value(nextIdx)
                                }
                            }
                        }
                    )
                }
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val centerX = size.width / 2f
                val spacing = 16.dp.toPx()
                val bottomY = size.height - 6.dp.toPx()
                val activeIdx = selectedIndex.coerceIn(0, (steps.size - 1).coerceAtLeast(0))

                for (i in steps.indices) {
                    val x = centerX + (i - activeIdx) * spacing
                    if (x < -spacing * 2 || x > size.width + spacing * 2) continue
                    val distFromCenter = (abs(x - centerX) / (size.width / 2f)).coerceIn(0f, 1f)
                    val falloff = (1f - distFromCenter * distFromCenter).coerceIn(0.06f, 1f)
                    val isMajor = i % 3 == 0
                    val tickHeight = if (isMajor) 14.dp.toPx() else 7.5.dp.toPx()

                    drawLine(
                        color = if (isMajor) {
                            Color.White.copy(alpha = falloff * 0.85f)
                        } else {
                            NoktColors.TextSecondary.copy(alpha = falloff * 0.50f)
                        },
                        start = Offset(x, bottomY - tickHeight),
                        end = Offset(x, bottomY),
                        strokeWidth = if (isMajor) 1.3.dp.toPx() else 0.85.dp.toPx(),
                        cap = StrokeCap.Round
                    )

                    if (isMajor && distFromCenter < 0.78f && abs(x - centerX) > 20.dp.toPx()) {
                        drawIntoCanvas { canvas ->
                            tickLabelPaint.alpha = (falloff * 180f).toInt().coerceIn(20, 190)
                            canvas.nativeCanvas.drawText(
                                steps[i],
                                x,
                                bottomY - tickHeight - 5.dp.toPx(),
                                tickLabelPaint
                            )
                        }
                    }
                }

                // Precision Hasselblad / Apple Optical Amber center needle
                val needleColor = if (isAuto) Color.White else NoktColors.AccentManualAmber
                drawLine(
                    color = needleColor,
                    start = Offset(centerX, 12.dp.toPx()),
                    end = Offset(centerX, size.height - 4.dp.toPx()),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }

            // Smooth Living-Flow edge fade vignette
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to NoktColors.BackgroundPure.copy(alpha = 0.94f),
                            0.16f to Color.Transparent,
                            0.84f to Color.Transparent,
                            1.0f to NoktColors.BackgroundPure.copy(alpha = 0.94f)
                        )
                    )
            )
        }
    }
}
