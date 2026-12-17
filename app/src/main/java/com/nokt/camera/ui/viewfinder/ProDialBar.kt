package com.nokt.camera.ui.viewfinder

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nokt.camera.camera.CameraCapabilities
import com.nokt.camera.camera.ManualControlState
import com.nokt.camera.camera.ManualDialTab
import com.nokt.camera.ui.components.HapticWheelDial
import com.nokt.camera.ui.theme.NoktColors
import com.nokt.camera.ui.theme.NoktTextStyles
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val STANDARD_ISO_STEPS = listOf(
    50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 6400
)

private val STANDARD_SHUTTER_NS_STEPS = listOf(
    125_000L,       // 1/8000s
    250_000L,       // 1/4000s
    500_000L,       // 1/2000s
    1_000_000L,     // 1/1000s
    2_000_000L,     // 1/500s
    4_000_000L,     // 1/250s
    8_000_000L,     // 1/125s
    16_666_667L,    // 1/60s
    33_333_333L,    // 1/30s
    66_666_667L,    // 1/15s
    125_000_000L,   // 1/8s
    250_000_000L,   // 1/4s
    500_000_000L,   // 1/2s
    1_000_000_000L, // 1s
    2_000_000_000L, // 2s
    4_000_000_000L  // 4s
)

private val WB_KELVIN_STEPS = (2500..8000 step 100).toList()

/**
 * ColorOS / Hasselblad Master Pro parameter strip:
 * Clean 5-column horizontal telemetry row (ISO | S | EV | WB | MF) with an expandable
 * precision ruler wheel directly above it when a parameter is tapped.
 */
@Composable
fun ProDialBar(
    visible: Boolean,
    capabilities: CameraCapabilities?,
    manualState: ManualControlState,
    hapticsEnabled: Boolean,
    onUpdateManual: (ManualControlState) -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current

    val availableTabs = remember(capabilities) {
        buildList {
            if (capabilities?.supportsManualSensor == true) {
                add(ManualDialTab.ISO)
                add(ManualDialTab.SHUTTER)
            }
            add(ManualDialTab.EV)
            add(ManualDialTab.WB)
            if (capabilities?.supportsManualFocus == true) {
                add(ManualDialTab.FOCUS)
            }
        }
    }

    var expandedTab by remember(availableTabs) { mutableStateOf<ManualDialTab?>(null) }
    if (expandedTab != null && expandedTab !in availableTabs) {
        expandedTab = null
    }

    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(
            animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
        ) + fadeIn(),
        exit = shrinkVertically(
            animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
        ) + fadeOut(),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(NoktColors.BackgroundPure),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Precision Ruler Wheel (expands cleanly only when a parameter is selected)
            AnimatedVisibility(
                visible = expandedTab != null,
                enter = expandVertically(
                    animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
                ) + fadeIn(),
                exit = shrinkVertically(
                    animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
                ) + fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                listOf(Color.Transparent, Color(0xCC0A0A0D))
                            )
                        )
                        .padding(vertical = 2.dp)
                ) {
                    when (expandedTab) {
                        ManualDialTab.EV -> {
                            val range = capabilities?.aeCompensationRange
                            val minEv = (range?.lower ?: -6).coerceAtLeast(-12)
                            val maxEv = (range?.upper ?: 6).coerceAtMost(12)
                            val stepSize = capabilities?.aeCompensationStep ?: (1f / 3f)
                            val evValues = (minEv..maxEv).toList()
                            val labels = evValues.map { String.format(Locale.US, "%+.1f", it * stepSize) }
                            val idx = evValues.indexOf(manualState.evSteps).coerceAtLeast(0)
                            HapticWheelDial(
                                label = "Exposure",
                                valueLabel = String.format(Locale.US, "%+.1f EV", manualState.evSteps * stepSize),
                                steps = labels,
                                selectedIndex = idx,
                                isAuto = manualState.evSteps == 0,
                                hapticsEnabled = hapticsEnabled,
                                onSelectIndex = { i -> onUpdateManual(manualState.copy(evSteps = evValues[i])) },
                                onResetAuto = { onUpdateManual(manualState.copy(evSteps = 0)) }
                            )
                        }

                        ManualDialTab.ISO -> {
                            val isoRange = capabilities?.isoRange
                            val allowed = STANDARD_ISO_STEPS.filter { iso ->
                                isoRange == null || (iso in isoRange.lower..isoRange.upper)
                            }.ifEmpty { listOf(100, 200, 400, 800) }
                            val current = manualState.manualIso ?: 100
                            val idx = allowed.indices.minByOrNull { abs(allowed[it] - current) } ?: 0
                            HapticWheelDial(
                                label = "ISO",
                                valueLabel = manualState.manualIso?.toString() ?: "AUTO",
                                steps = allowed.map { it.toString() },
                                selectedIndex = idx,
                                isAuto = manualState.manualIso == null,
                                hapticsEnabled = hapticsEnabled,
                                onSelectIndex = { i -> onUpdateManual(manualState.copy(manualIso = allowed[i])) },
                                onResetAuto = { onUpdateManual(manualState.copy(manualIso = null)) }
                            )
                        }

                        ManualDialTab.SHUTTER -> {
                            val expRange = capabilities?.exposureTimeRangeNs
                            val allowed = STANDARD_SHUTTER_NS_STEPS.filter { ns ->
                                expRange == null || (ns in expRange.lower..expRange.upper)
                            }.ifEmpty { listOf(4_000_000L, 8_000_000L, 16_666_667L, 33_333_333L) }
                            val current = manualState.manualShutterNs ?: 8_000_000L
                            val idx = allowed.indices.minByOrNull { abs(allowed[it] - current) } ?: 0
                            HapticWheelDial(
                                label = "Shutter",
                                valueLabel = manualState.manualShutterNs?.let { formatShutterShort(it) } ?: "Auto",
                                steps = allowed.map { formatShutterShort(it) },
                                selectedIndex = idx,
                                isAuto = manualState.manualShutterNs == null,
                                hapticsEnabled = hapticsEnabled,
                                onSelectIndex = { i -> onUpdateManual(manualState.copy(manualShutterNs = allowed[i])) },
                                onResetAuto = { onUpdateManual(manualState.copy(manualShutterNs = null)) }
                            )
                        }

                        ManualDialTab.WB -> {
                            val current = manualState.manualWbKelvin ?: 5200
                            val idx = WB_KELVIN_STEPS.indices.minByOrNull { abs(WB_KELVIN_STEPS[it] - current) } ?: 27
                            HapticWheelDial(
                                label = "White Balance",
                                valueLabel = manualState.manualWbKelvin?.let { "${it}K" } ?: "Auto",
                                steps = WB_KELVIN_STEPS.map { "${it}K" },
                                selectedIndex = idx,
                                isAuto = manualState.manualWbKelvin == null,
                                hapticsEnabled = hapticsEnabled,
                                onSelectIndex = { i -> onUpdateManual(manualState.copy(manualWbKelvin = WB_KELVIN_STEPS[i])) },
                                onResetAuto = { onUpdateManual(manualState.copy(manualWbKelvin = null)) }
                            )
                        }

                        ManualDialTab.FOCUS -> {
                            val steps = (0..40).map { it / 40f }
                            val current = manualState.manualFocusNormalized ?: 0f
                            val idx = (current * 40f).roundToInt().coerceIn(0, 40)
                            HapticWheelDial(
                                label = "Focus",
                                valueLabel = manualState.manualFocusNormalized?.let {
                                    when {
                                        it <= 0.03f -> "∞"
                                        it >= 0.95f -> "Macro"
                                        else -> String.format(Locale.US, "%.0f%%", it * 100f)
                                    }
                                } ?: "AF",
                                steps = steps.map { "${(it * 100).roundToInt()}%" },
                                selectedIndex = idx,
                                isAuto = manualState.manualFocusNormalized == null,
                                hapticsEnabled = hapticsEnabled,
                                onSelectIndex = { i -> onUpdateManual(manualState.copy(manualFocusNormalized = steps[i])) },
                                onResetAuto = { onUpdateManual(manualState.copy(manualFocusNormalized = null)) }
                            )
                        }

                        null -> Unit
                    }
                }
            }

            // Iconic ColorOS 17 Hasselblad Master 5-Column Parameter Strip + One-Tap Reset
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                availableTabs.forEach { tab ->
                    val isSelected = tab == expandedTab
                    val isOverridden = when (tab) {
                        ManualDialTab.EV -> manualState.evSteps != 0
                        ManualDialTab.ISO -> manualState.manualIso != null
                        ManualDialTab.SHUTTER -> manualState.manualShutterNs != null
                        ManualDialTab.WB -> manualState.manualWbKelvin != null
                        ManualDialTab.FOCUS -> manualState.manualFocusNormalized != null
                    }
                    val displayLabel = when (tab) {
                        ManualDialTab.SHUTTER -> "S"
                        else -> tab.label
                    }
                    val badgeValue = when (tab) {
                        ManualDialTab.EV -> {
                            val step = capabilities?.aeCompensationStep ?: (1f / 3f)
                            val ev = manualState.evSteps * step
                            if (manualState.evSteps == 0) "0.0" else String.format(Locale.US, "%+.1f", ev)
                        }
                        ManualDialTab.ISO -> manualState.manualIso?.toString() ?: "Auto"
                        ManualDialTab.SHUTTER -> manualState.manualShutterNs?.let { formatShutterShort(it) } ?: "Auto"
                        ManualDialTab.WB -> manualState.manualWbKelvin?.let { "${it}K" } ?: "Auto"
                        ManualDialTab.FOCUS -> manualState.manualFocusNormalized?.let {
                            if (it <= 0.03f) "∞" else "${(it * 100).roundToInt()}%"
                        } ?: "AF"
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) NoktColors.GlassSurfaceActive else Color.Transparent)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                expandedTab = if (expandedTab == tab) null else tab
                            }
                            .padding(vertical = 7.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = displayLabel,
                            style = NoktTextStyles.TelemetrySmall.copy(
                                fontSize = 10.sp,
                                fontWeight = if (isSelected || isOverridden) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = when {
                                isOverridden -> NoktColors.AccentManualAmber
                                isSelected -> Color.White
                                else -> NoktColors.TextSecondary
                            }
                        )
                        Text(
                            text = badgeValue,
                            style = NoktTextStyles.Telemetry.copy(fontSize = 11.5.sp),
                            color = if (isOverridden) NoktColors.AccentManualAmber else NoktColors.TextSilver
                        )
                        Box(
                            modifier = Modifier
                                .height(3.dp)
                                .size(if (isOverridden) 3.5.dp else 0.dp)
                                .clip(CircleShape)
                                .background(NoktColors.AccentManualAmber)
                        )
                    }
                }
                if (manualState.hasAnyOverride) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(NoktColors.LiquidGlassFill)
                            .clickable {
                                if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                onUpdateManual(ManualControlState())
                                expandedTab = null
                            }
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Reset",
                            style = NoktTextStyles.TelemetrySmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                            color = NoktColors.AccentManualAmber
                        )
                    }
                }
            }
        }
    }
}

fun formatShutterShort(ns: Long): String {
    val sec = ns / 1_000_000_000.0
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
