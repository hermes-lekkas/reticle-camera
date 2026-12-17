package com.nokt.camera.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nokt.camera.ui.theme.NoktColors
import com.nokt.camera.ui.theme.NoktTextStyles
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * iOS 26 Liquid Glass + ColorOS 17 Flexible Feedback translucent pill:
 * Subtle specular top-edge highlight, smoked translucent depth, and elastic press compression.
 */
@Composable
fun GlassPill(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    selected: Boolean = false,
    accentColor: Color = NoktColors.AccentPrimary,
    backgroundColor: Color = if (selected) NoktColors.GlassSurfaceActive else NoktColors.GlassSurface,
    borderColor: Color = if (selected) accentColor.copy(alpha = 0.42f) else Color.Transparent,
    shape: Shape = RoundedCornerShape(999.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    content: @Composable RowScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.93f else 1f,
        animationSpec = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium),
        label = "glassPillScale"
    )
    val animatedBg by animateColorAsState(
        targetValue = backgroundColor,
        animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
        label = "pillBg"
    )

    val pillModifier = modifier
        .scale(scale)
        .clip(shape)
        .background(animatedBg)
        .border(
            width = 0.65.dp,
            brush = if (selected && borderColor != Color.Transparent) {
                Brush.verticalGradient(listOf(borderColor, borderColor.copy(alpha = 0.25f)))
            } else {
                NoktColors.LiquidGlassSpecularBorder
            },
            shape = shape
        )
        .let { base ->
            if (onClick != null) {
                base.clickable(interactionSource = interaction, indication = null, onClick = onClick)
            } else base
        }

    Row(
        modifier = pillModifier.padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        content = content
    )
}

/**
 * Compact circular Liquid Glass icon button with ColorOS 17 Condensed Light press glow & bounce.
 */
@Composable
fun LiquidGlassCircleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    active: Boolean = false,
    activeTint: Color = NoktColors.AccentPrimary,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium),
        label = "circleGlassScale"
    )
    val bgBrush = if (active) {
        Brush.verticalGradient(listOf(Color(0xD6363642), Color(0xC024242D)))
    } else if (pressed) {
        Brush.radialGradient(listOf(Color(0x40FFFFFF), Color(0x901A1A22)))
    } else {
        NoktColors.LiquidGlassFill
    }

    Box(
        modifier = modifier
            .size(size)
            .scale(scale)
            .clip(CircleShape)
            .background(bgBrush)
            .border(
                width = 0.65.dp,
                brush = if (active) {
                    Brush.verticalGradient(listOf(activeTint.copy(alpha = 0.58f), activeTint.copy(alpha = 0.18f)))
                } else {
                    NoktColors.LiquidGlassSpecularBorder
                },
                shape = CircleShape
            )
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
fun RangefinderCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    backgroundColor: Color = NoktColors.SurfaceElevated,
    borderColor: Color = NoktColors.BorderHairline,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(cornerRadius),
        color = backgroundColor,
        border = BorderStroke(0.6.dp, borderColor)
    ) {
        Box { content() }
    }
}

/**
 * Slim Apple iOS 26 / ColorOS 17 spring-animated pill switch (replaces chunky Material 3 Switch).
 */
@Composable
fun ReticleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val trackColor by animateColorAsState(
        targetValue = if (checked) NoktColors.AccentColorOsBlue else Color(0xFF2C2C34),
        animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
        label = "switchTrack"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 2.dp,
        animationSpec = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium),
        label = "switchThumb"
    )

    Box(
        modifier = modifier
            .width(46.dp)
            .height(26.dp)
            .clip(CircleShape)
            .background(trackColor)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(22.dp)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

/**
 * Floating iOS 26 / ColorOS 17 Liquid Glass HUD banner (replaces ugly grey Android Toast bubbles).
 */
@Composable
fun OpticalHudBanner(
    message: String?,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = !message.isNullOrBlank(),
        enter = fadeIn(spring(stiffness = Spring.StiffnessMedium)) +
            slideInVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)) { -it / 2 },
        exit = fadeOut(spring(stiffness = Spring.StiffnessMedium)) +
            slideOutVertically { -it / 2 },
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(Brush.verticalGradient(listOf(Color(0xD61F1F26), Color(0xCC121216))))
                .border(0.65.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(999.dp))
                .padding(horizontal = 14.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = message.orEmpty(),
                style = NoktTextStyles.TelemetrySmall.copy(
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = Color.White,
                maxLines = 1
            )
        }
    }
}

/**
 * Precision Darkroom / ColorOS 17 Hairline Tick Scrubber (replaces bulky Material 3 Sliders).
 * Supports bipolar zero-centered tracks, haptic detents, and double-tap to reset to default!
 */
@Composable
fun PrecisionTickScrubber(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    defaultValue: Float = 0f,
    hapticsEnabled: Boolean = true,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val onChangeState = rememberUpdatedState(onValueChange)
    val minVal = valueRange.start
    val maxVal = valueRange.endInclusive
    val span = (maxVal - minVal).coerceAtLeast(0.0001f)
    val norm = ((value - minVal) / span).coerceIn(0f, 1f)
    val zeroNorm = ((defaultValue - minVal) / span).coerceIn(0f, 1f)
    var lastBucket by remember { mutableIntStateOf(-1) }

    Box(
        modifier = modifier
            .height(26.dp)
            .pointerInput(minVal, maxVal, defaultValue) {
                detectTapGestures(
                    onDoubleTap = {
                        if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        onChangeState.value(defaultValue)
                    },
                    onTap = { offset ->
                        val ratio = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val mapped = minVal + ratio * span
                        if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onChangeState.value(mapped)
                    }
                )
            }
            .pointerInput(minVal, maxVal, defaultValue) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val ratio = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    var mapped = minVal + ratio * span
                    // Gentle magnetic snap at default zero point
                    if (abs(mapped - defaultValue) < span * 0.025f) {
                        mapped = defaultValue
                    }
                    val bucket = (ratio * 24f).roundToInt()
                    if (bucket != lastBucket) {
                        lastBucket = bucket
                        if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    onChangeState.value(mapped)
                }
            }
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val cy = size.height / 2f
            val startX = 6.dp.toPx()
            val endX = size.width - 6.dp.toPx()
            val trackLen = (endX - startX).coerceAtLeast(1f)
            val thumbX = startX + norm * trackLen
            val anchorX = startX + zeroNorm * trackLen

            for (i in 0..24) {
                val tx = startX + (i / 24f) * trackLen
                val isMajor = i % 6 == 0
                val half = if (isMajor) 3.5.dp.toPx() else 1.8.dp.toPx()
                drawLine(
                    color = Color.White.copy(alpha = if (isMajor) 0.24f else 0.11f),
                    start = Offset(tx, cy - half),
                    end = Offset(tx, cy + half),
                    strokeWidth = 0.75.dp.toPx()
                )
            }

            // Base hairline rail
            drawLine(
                color = Color(0xFF2B2B32),
                start = Offset(startX, cy),
                end = Offset(endX, cy),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round
            )

            // Active fill from default anchor -> current value
            drawLine(
                color = Color.White,
                start = Offset(anchorX, cy),
                end = Offset(thumbX, cy),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )

            // Precision vertical needle thumb
            drawLine(
                color = Color.White,
                start = Offset(thumbX, cy - 7.dp.toPx()),
                end = Offset(thumbX, cy + 7.dp.toPx()),
                strokeWidth = 2.2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}
