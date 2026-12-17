package com.nokt.camera.ui.viewfinder

import android.graphics.Paint
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import com.nokt.camera.camera.CameraLensOption
import com.nokt.camera.ui.theme.NoktColors
import com.nokt.camera.ui.theme.NoktTextStyles
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

private val MAJOR_OPTICAL_STOPS = floatArrayOf(0.6f, 1.0f, 2.0f, 3.0f, 5.0f, 8.0f, 10.0f)

/**
 * ColorOS 17 Living Flow + Hasselblad Master Optical Zoom Control:
 * - Zero-jump continuous spring morph between compact Liquid Glass capsule and curved optical barrel.
 * - Single-gesture continuous drag directly from the compact pill (no dropped first drag!).
 * - 120fps logarithmic visual spring + physical fling inertia with optical stop detents.
 */
@Composable
fun CaliberZoomControl(
    rearPills: List<CameraLensOption>,
    activeLensId: String?,
    currentZoom: Float,
    minZoom: Float,
    maxZoom: Float,
    baseFocal35mm: Int,
    expanded: Boolean,
    hapticsEnabled: Boolean,
    onSelectPreset: (CameraLensOption) -> Unit,
    onContinuousZoom: (Float) -> Unit,
    onSetExpanded: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val minZ = minZoom.coerceAtLeast(0.5f)
    val maxZ = maxZoom.coerceAtLeast(minZ + 0.1f).coerceAtMost(12f)
    val logMin = remember(minZ) { ln(minZ.toDouble()).toFloat() }
    val logMax = remember(maxZ) { ln(maxZ.toDouble()).toFloat() }

    val onZoomState = rememberUpdatedState(onContinuousZoom)
    val onSetExpandedState = rememberUpdatedState(onSetExpanded)
    val hapticsState = rememberUpdatedState(hapticsEnabled)

    // Pre-allocated tick stops (zero per-frame allocations inside Canvas!)
    val tickStops = remember(minZ, maxZ) { buildZoomTicks(minZ, maxZ) }

    // Continuous 120fps visual log-zoom Animatable (tracks finger 1:1, coasts with inertia on fling)
    val visualLogZoom = remember { Animatable(ln(currentZoom.coerceIn(minZ, maxZ).toDouble()).toFloat()) }
    var isDragging by remember { mutableStateOf(false) }
    var interactionSeq by remember { mutableIntStateOf(0) }
    var flingJob by remember { mutableStateOf<Job?>(null) }
    var lastHapticBucket by remember { mutableIntStateOf(-1) }
    var lastMajorStopHit by remember { mutableIntStateOf(-1) }

    // Sync external zoom updates (pinch-to-zoom or 120Hz preset glide) smoothly into visual barrel
    LaunchedEffect(currentZoom, minZ, maxZ) {
        if (!isDragging && flingJob?.isActive != true) {
            val targetLog = ln(currentZoom.coerceIn(minZ, maxZ).toDouble()).toFloat()
            if (abs(visualLogZoom.value - targetLog) > 0.001f) {
                visualLogZoom.snapTo(targetLog)
            }
        }
    }

    // Smart auto-collapse: never collapses while finger is dragging or fling is coasting
    LaunchedEffect(expanded, isDragging, interactionSeq, currentZoom) {
        if (expanded && !isDragging) {
            delay(2000L)
            if (!isDragging && flingJob?.isActive != true) {
                onSetExpandedState.value(false)
            }
        }
    }

    // Continuous spring morph progress (0f = compact pill, 1f = expanded optical barrel)
    val expandProgress by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.86f,
            stiffness = 340f
        ),
        label = "caliberExpandProgress"
    )

    val focalTextPaint = remember(density) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(195, 238, 238, 244)
            textAlign = Paint.Align.CENTER
            textSize = with(density) { 8.5.sp.toPx() }
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, android.graphics.Typeface.NORMAL)
        }
    }

    fun emitZoomWithHaptics(logVal: Float) {
        val clampedLog = logVal.coerceIn(logMin, logMax)
        val z = exp(clampedLog.toDouble()).toFloat().coerceIn(minZ, maxZ)
        onZoomState.value(z)

        if (hapticsState.value) {
            val majorIdx = MAJOR_OPTICAL_STOPS.indexOfFirst { abs(it - z) < 0.032f }
            if (majorIdx >= 0 && majorIdx != lastMajorStopHit) {
                lastMajorStopHit = majorIdx
                view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            } else {
                if (majorIdx < 0) lastMajorStopHit = -1
                val bucket = (z * 10f).roundToInt()
                if (bucket != lastHapticBucket) {
                    lastHapticBucket = bucket
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            }
        }
    }

    // Unified smooth-height morph container (eliminates vertical layout snap/jerk!)
    val containerHeight = lerp(44.dp, 114.dp, expandProgress.coerceIn(0f, 1f))
    val dragSensitivityPx = with(density) { 210.dp.toPx() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(containerHeight)
            .pointerInput(logMin, logMax, dragSensitivityPx) {
                val velocityTracker = VelocityTracker()
                detectHorizontalDragGestures(
                    onDragStart = {
                        flingJob?.cancel()
                        velocityTracker.resetTracking()
                        isDragging = true
                        interactionSeq++
                        if (!expanded) {
                            if (hapticsState.value) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onSetExpandedState.value(true)
                        }
                    },
                    onDragEnd = {
                        isDragging = false
                        interactionSeq++
                        val velPxPerSec = velocityTracker.calculateVelocity().x
                        val logVel = -(velPxPerSec / dragSensitivityPx) * (logMax - logMin) * 0.55f
                        if (abs(logVel) > 0.14f) {
                            flingJob?.cancel()
                            flingJob = scope.launch {
                                visualLogZoom.updateBounds(lowerBound = logMin, upperBound = logMax)
                                visualLogZoom.animateDecay(
                                    initialVelocity = logVel,
                                    animationSpec = exponentialDecay(frictionMultiplier = 2.8f)
                                ) {
                                    emitZoomWithHaptics(value)
                                }
                                interactionSeq++
                            }
                        }
                    },
                    onDragCancel = {
                        isDragging = false
                        interactionSeq++
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        val deltaLog = -(dragAmount / dragSensitivityPx) * (logMax - logMin)
                        val nextLog = (visualLogZoom.value + deltaLog).coerceIn(logMin, logMax)
                        scope.launch { visualLogZoom.snapTo(nextLog) }
                        emitZoomWithHaptics(nextLog)
                    }
                )
            },
        contentAlignment = Alignment.BottomCenter
    ) {
        val visualZoom = exp(visualLogZoom.value.toDouble()).toFloat().coerceIn(minZ, maxZ)

        // 1. EXPANDED OPTICAL CALIBER BARREL (blooms smoothly out of the pill at 120fps)
        if (expandProgress > 0.02f) {
            val activeLensForReadout = rearPills.firstOrNull { it.id == activeLensId }
            val displayScale = if (activeLensForReadout != null) {
                activeLensForReadout.displayZoomFactor / activeLensForReadout.zoomRatio.coerceAtLeast(0.1f)
            } else 1f
            val displayZoom = visualZoom * displayScale
            val eqMm = (baseFocal35mm * visualZoom).roundToInt().coerceAtLeast(12)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .graphicsLayer {
                        alpha = expandProgress.coerceIn(0f, 1f)
                        val s = 0.88f + 0.12f * expandProgress
                        scaleX = s
                        scaleY = 0.84f + 0.16f * expandProgress
                        translationY = (1f - expandProgress) * 14.dp.toPx()
                    },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(NoktColors.LiquidGlassFill)
                        .border(0.65.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(999.dp))
                        .clickable { onSetExpanded(false) }
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = String.format(Locale.US, "%.1f×", displayZoom),
                        style = NoktTextStyles.DialValue.copy(fontSize = 13.sp),
                        color = Color.White
                    )
                    Text(
                        text = "${eqMm}mm",
                        style = NoktTextStyles.TelemetrySmall,
                        color = Color.White.copy(alpha = 0.82f)
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(82.dp)
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val radius = w * 0.92f
                        val cx = w / 2f
                        val cy = radius + 16.dp.toPx()

                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color.Black.copy(alpha = 0.56f), Color.Black.copy(alpha = 0.0f)),
                                center = Offset(cx, cy),
                                radius = radius + 14.dp.toPx()
                            ),
                            radius = radius + 4.dp.toPx(),
                            center = Offset(cx, cy)
                        )
                        drawCircle(
                            color = Color.White.copy(alpha = 0.14f),
                            radius = radius,
                            center = Offset(cx, cy),
                            style = Stroke(width = 0.75.dp.toPx())
                        )

                        val logCurrent = visualLogZoom.value.toDouble()
                        val radPerLogUnit = 0.34

                        for (tickZ in tickStops) {
                            val angleOffset = (ln(tickZ.toDouble()) - logCurrent) * radPerLogUnit
                            if (abs(angleOffset) > 0.36) continue

                            val theta = -PI / 2.0 + angleOffset
                            val fade = (1.0 - (abs(angleOffset) / 0.36)).toFloat().coerceIn(0f, 1f)
                            val isMajor = MAJOR_OPTICAL_STOPS.any { abs(it - tickZ) < 0.04f }
                            val isCentered = abs(angleOffset) < 0.018
                            val tickLen = when {
                                isMajor -> 13.5.dp.toPx()
                                else -> 6.5.dp.toPx()
                            }

                            val outerR = radius - 3.dp.toPx()
                            val innerR = outerR - tickLen

                            val sx = cx + (outerR * cos(theta)).toFloat()
                            val sy = cy + (outerR * sin(theta)).toFloat()
                            val ex = cx + (innerR * cos(theta)).toFloat()
                            val ey = cy + (innerR * sin(theta)).toFloat()

                            drawLine(
                                color = when {
                                    isMajor && isCentered -> Color.White
                                    isMajor -> Color.White.copy(alpha = fade * 0.92f)
                                    else -> Color.White.copy(alpha = fade * 0.38f)
                                },
                                start = Offset(sx, sy),
                                end = Offset(ex, ey),
                                strokeWidth = if (isMajor) 1.45.dp.toPx() else 0.85.dp.toPx(),
                                cap = StrokeCap.Round
                            )

                            if (isMajor && abs(angleOffset) > 0.045) {
                                val labelR = innerR - 11.dp.toPx()
                                val lx = cx + (labelR * cos(theta)).toFloat()
                                val ly = cy + (labelR * sin(theta)).toFloat() + 3.dp.toPx()
                                val mmVal = (baseFocal35mm * tickZ).roundToInt()
                                drawIntoCanvas { canvas ->
                                    focalTextPaint.alpha = (fade * 190f).toInt().coerceIn(10, 200)
                                    canvas.nativeCanvas.drawText("${mmVal}mm", lx, ly, focalTextPaint)
                                }
                            }
                        }

                        // Restrained Hasselblad Ember 12 o'clock optical index needle
                        val needleTop = cy - radius - 3.dp.toPx()
                        val needleBot = cy - radius + 19.dp.toPx()
                        drawLine(
                            color = NoktColors.AccentManualAmber,
                            start = Offset(cx, needleTop),
                            end = Offset(cx, needleBot),
                            strokeWidth = 2.2.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }
            }
        }

        // 2. COMPACT FLOATING LIQUID GLASS CAPSULE (melts cleanly out as arc blooms)
        val pillAlpha = (1f - expandProgress * 1.55f).coerceIn(0f, 1f)
        if (pillAlpha > 0.01f) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .graphicsLayer {
                        alpha = pillAlpha
                        val s = 1f - 0.08f * expandProgress
                        scaleX = s
                        scaleY = s
                    }
                    .clip(RoundedCornerShape(999.dp))
                    .background(NoktColors.LiquidGlassFill)
                    .border(0.6.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(999.dp))
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val activePreset = rearPills.firstOrNull { it.id == activeLensId }
                    ?: rearPills.minByOrNull { abs(it.zoomRatio - visualZoom) }
                rearPills.forEach { lens ->
                    val selected = activePreset?.id == lens.id
                    val pillSize by animateDpAsState(
                        targetValue = if (selected) 36.dp else 30.dp,
                        animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium),
                        label = "zoomCircleSize"
                    )
                    val bg by animateColorAsState(
                        targetValue = if (selected) Color(0xD6363642) else Color.Transparent,
                        animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium),
                        label = "zoomCircleBg"
                    )
                    Box(
                        modifier = Modifier
                            .size(pillSize)
                            .clip(CircleShape)
                            .background(bg)
                            .clickable(
                                enabled = !expanded,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                if (selected && abs(visualZoom - lens.zoomRatio) < 0.08f) {
                                    onSetExpanded(true)
                                } else {
                                    flingJob?.cancel()
                                    onSelectPreset(lens)
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        val label = when {
                            selected && abs(visualZoom - lens.zoomRatio) >= 0.12f ->
                                String.format(Locale.US, "%.1f×", visualZoom * lens.displayZoomFactor / lens.zoomRatio.coerceAtLeast(0.1f))
                            selected -> lens.label
                            else -> lens.label.removeSuffix("×")
                        }
                        Text(
                            text = label,
                            style = NoktTextStyles.TelemetrySmall.copy(
                                fontSize = if (selected) 11.sp else 10.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (selected) Color.White else Color.White.copy(alpha = 0.68f)
                        )
                    }
                }
            }
        }
    }
}

private fun buildZoomTicks(minZoom: Float, maxZoom: Float): List<Float> {
    val ticks = mutableListOf<Float>()
    var z = minZoom
    while (z <= maxZoom + 0.001f) {
        ticks.add(z)
        z += when {
            z < 1.0f -> 0.1f
            z < 3.0f -> 0.2f
            z < 6.0f -> 0.5f
            else -> 1.0f
        }
    }
    return ticks
}
