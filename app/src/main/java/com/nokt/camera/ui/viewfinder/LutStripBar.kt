package com.nokt.camera.ui.viewfinder

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nokt.camera.gl.LutCategory
import com.nokt.camera.gl.LutPreset
import com.nokt.camera.storage.FilmRecipe
import com.nokt.camera.ui.theme.NoktColors
import com.nokt.camera.ui.theme.NoktTextStyles
import kotlin.math.roundToInt

private enum class LookAdjustChannel(val label: String) {
    INTENSITY("Intensity"),
    HALATION("Halation"),
    GRAIN("Grain"),
    VIGNETTE("Vignette")
}

private enum class VaultFilterTab(val label: String) {
    ALL("All"),
    COLOR("Color"),
    CINEMA("Cinema"),
    MONO("Mono"),
    RECIPES("Recipes")
}

/**
 * Analog Film-Vault 3D LUT Drawer (inspired by Leica LUX & Hasselblad Master):
 * - Restrained matte obsidian film-stock cards with precision 2.5dp tonal stock stripe
 * - Category tabs (ALL | COLOR | CINEMA | MONO | RECIPES) + minimal Split & Save actions
 * - Custom machined hairline scrub rail with haptic detents (zero chunky stock sliders)
 */
@Composable
fun LutStripBar(
    visible: Boolean,
    presets: List<LutPreset>,
    recipes: List<FilmRecipe>,
    selectedLutId: String,
    isProUnlocked: Boolean,
    lutIntensity: Float,
    halationAmount: Float,
    grainAmount: Float,
    vignetteAmount: Float,
    splitCompareActive: Boolean,
    hapticsEnabled: Boolean,
    onSelectLut: (LutPreset) -> Unit,
    onApplyRecipe: (FilmRecipe) -> Unit,
    onRequestSaveRecipe: () -> Unit,
    onToggleSplitCompare: () -> Unit,
    onImportCustomLut: () -> Unit,
    onChangeLutIntensity: (Float) -> Unit,
    onChangeHalation: (Float) -> Unit,
    onChangeGrain: (Float) -> Unit,
    onChangeVignette: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    var activeChannel by remember { mutableStateOf(LookAdjustChannel.INTENSITY) }
    var activeTab by remember { mutableStateOf(VaultFilterTab.ALL) }

    val filteredPresets = remember(presets, activeTab) {
        when (activeTab) {
            VaultFilterTab.ALL -> presets
            VaultFilterTab.COLOR -> presets.filter { it.id == "none" || it.category == LutCategory.COLOR }
            VaultFilterTab.CINEMA -> presets.filter { it.id == "none" || it.category == LutCategory.CINEMA }
            VaultFilterTab.MONO -> presets.filter { it.id == "none" || it.category == LutCategory.MONO }
            VaultFilterTab.RECIPES -> emptyList()
        }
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
                .background(NoktColors.BackgroundPure)
                .padding(top = 8.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. Editorial Category Bar + Minimalist Split / Save Actions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    VaultFilterTab.entries.forEach { tab ->
                        val selected = tab == activeTab
                        Text(
                            text = tab.label,
                            style = NoktTextStyles.TelemetrySmall.copy(
                                fontSize = 9.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                letterSpacing = 0.8.sp
                            ),
                            color = if (selected) Color.White else NoktColors.TextSecondary,
                            modifier = Modifier
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    activeTab = tab
                                }
                                .padding(vertical = 2.dp)
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Compare,
                        contentDescription = "Split Compare RAW vs LUT",
                        tint = if (splitCompareActive) Color.White else NoktColors.TextSecondary,
                        modifier = Modifier
                            .size(17.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                onToggleSplitCompare()
                            }
                    )
                    Icon(
                        imageVector = Icons.Filled.BookmarkBorder,
                        contentDescription = "Save Current Look as Recipe",
                        tint = NoktColors.TextSecondary,
                        modifier = Modifier
                            .size(17.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                onRequestSaveRecipe()
                            }
                    )
                }
            }

            // 2. Analog Film-Stock Cartridges (or Saved Recipes when RECIPES tab is active)
            if (activeTab == VaultFilterTab.RECIPES) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(recipes, key = { it.id }) { recipe ->
                        Column(
                            modifier = Modifier
                                .width(104.dp)
                                .height(62.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(NoktColors.SurfaceElevated)
                                .border(0.75.dp, NoktColors.BorderHairline, RoundedCornerShape(8.dp))
                                .clickable {
                                    if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    onApplyRecipe(recipe)
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "RECIPE",
                                style = NoktTextStyles.TelemetrySmall.copy(fontSize = 8.5.sp),
                                color = NoktColors.TextTertiary
                            )
                            Text(
                                text = recipe.name,
                                style = NoktTextStyles.TelemetrySmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            } else {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filteredPresets, key = { it.id }) { preset ->
                        val selected = preset.id == selectedLutId
                        val locked = preset.isPro && !isProUnlocked
                        FilmStockCartridgeCard(
                            preset = preset,
                            selected = selected,
                            locked = locked,
                            onClick = {
                                if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                onSelectLut(preset)
                            }
                        )
                    }

                    item(key = "import_cube") {
                        Column(
                            modifier = Modifier
                                .width(64.dp)
                                .height(62.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(NoktColors.SurfaceElevated)
                                .border(0.75.dp, NoktColors.BorderHairline, RoundedCornerShape(8.dp))
                                .clickable {
                                    if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                                    onImportCustomLut()
                                }
                                .padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = if (isProUnlocked) Icons.Filled.Add else Icons.Filled.Lock,
                                contentDescription = "Import .cube",
                                tint = NoktColors.TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = ".CUBE",
                                style = NoktTextStyles.TelemetrySmall.copy(fontSize = 8.5.sp),
                                color = NoktColors.TextSecondary
                            )
                        }
                    }
                }
            }

            // 3. Machined Hairline Parameter Scrubber (replaces bulky Material Slider!)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        LookAdjustChannel.entries.forEach { ch ->
                            val selected = ch == activeChannel
                            Text(
                                text = ch.label,
                                style = NoktTextStyles.TelemetrySmall.copy(
                                    fontSize = 9.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (selected) Color.White else NoktColors.TextSecondary,
                                modifier = Modifier
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) {
                                        if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        activeChannel = ch
                                    }
                            )
                        }
                    }

                    val activeValue = when (activeChannel) {
                        LookAdjustChannel.INTENSITY -> lutIntensity
                        LookAdjustChannel.HALATION -> halationAmount
                        LookAdjustChannel.GRAIN -> grainAmount
                        LookAdjustChannel.VIGNETTE -> vignetteAmount
                    }
                    Text(
                        text = "${(activeValue * 100f).roundToInt()}",
                        style = NoktTextStyles.Telemetry.copy(fontSize = 11.sp),
                        color = Color.White
                    )
                }

                val activeValue = when (activeChannel) {
                    LookAdjustChannel.INTENSITY -> lutIntensity
                    LookAdjustChannel.HALATION -> halationAmount
                    LookAdjustChannel.GRAIN -> grainAmount
                    LookAdjustChannel.VIGNETTE -> vignetteAmount
                }
                PrecisionHairlineScrubber(
                    value = activeValue,
                    hapticsEnabled = hapticsEnabled,
                    onValueChange = { next ->
                        when (activeChannel) {
                            LookAdjustChannel.INTENSITY -> onChangeLutIntensity(next)
                            LookAdjustChannel.HALATION -> onChangeHalation(next)
                            LookAdjustChannel.GRAIN -> onChangeGrain(next)
                            LookAdjustChannel.VIGNETTE -> onChangeVignette(next)
                        }
                    }
                )
            }

            HorizontalDivider(thickness = 0.5.dp, color = Color(0xFF1A1A1E))
        }
    }
}

/**
 * Analog Leica/Fujifilm-style matte obsidian film stock card:
 * Top 2.5dp tonal stock stripe + engraved stock code + crisp title. Zero generic gradient boxes.
 */
@Composable
private fun FilmStockCartridgeCard(
    preset: LutPreset,
    selected: Boolean,
    locked: Boolean,
    onClick: () -> Unit
) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) Color(0xD9282832) else Color(0x99131319),
        animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
        label = "stockBg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) Color.White else Color(0x22FFFFFF),
        animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
        label = "stockBorder"
    )

    Column(
        modifier = Modifier
            .width(76.dp)
            .height(64.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(width = if (selected) 1.25.dp else 0.65.dp, color = borderColor, shape = RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        // Precision 3dp film-cartridge tonal stripe along the top edge
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(
                    Brush.horizontalGradient(listOf(preset.swatchPrimary, preset.swatchSecondary))
                )
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = preset.shortCode,
                    style = NoktTextStyles.TelemetrySmall.copy(fontSize = 9.sp, letterSpacing = 0.4.sp),
                    color = if (selected) Color.White.copy(alpha = 0.85f) else NoktColors.TextTertiary
                )
                if (locked) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = "Pro LUT",
                        tint = NoktColors.TextSecondary,
                        modifier = Modifier.size(10.dp)
                    )
                }
            }

            Text(
                text = preset.name,
                style = NoktTextStyles.TelemetrySmall.copy(
                    fontSize = 10.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    letterSpacing = 0.1.sp
                ),
                color = if (selected) Color.White else NoktColors.TextSilver,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PrecisionHairlineScrubber(
    value: Float,
    hapticsEnabled: Boolean,
    onValueChange: (Float) -> Unit
) {
    val view = LocalView.current
    val onChangeState = rememberUpdatedState(onValueChange)
    var lastBucket by remember { mutableIntStateOf(-1) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(22.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val ratio = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onChangeState.value(ratio)
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val ratio = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val bucket = (ratio * 20f).roundToInt() // haptic detent every 5%
                    if (bucket != lastBucket) {
                        lastBucket = bucket
                        if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    onChangeState.value(ratio)
                }
            }
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val cy = size.height / 2f
            val trackStart = 4.dp.toPx()
            val trackEnd = size.width - 4.dp.toPx()
            val trackLen = (trackEnd - trackStart).coerceAtLeast(1f)
            val thumbX = trackStart + value.coerceIn(0f, 1f) * trackLen

            // Subtle micro-graduations along rail
            for (i in 0..20) {
                val tx = trackStart + (i / 20f) * trackLen
                val isMajor = i % 5 == 0
                val halfTick = if (isMajor) 3.dp.toPx() else 1.5.dp.toPx()
                drawLine(
                    color = Color.White.copy(alpha = if (isMajor) 0.24f else 0.11f),
                    start = Offset(tx, cy - halfTick),
                    end = Offset(tx, cy + halfTick),
                    strokeWidth = 0.75.dp.toPx()
                )
            }

            // Hairline inactive track
            drawLine(
                color = Color(0xFF2B2B31),
                start = Offset(trackStart, cy),
                end = Offset(trackEnd, cy),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round
            )

            // Active luminous white track
            drawLine(
                color = Color.White,
                start = Offset(trackStart, cy),
                end = Offset(thumbX, cy),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )

            // Precision vertical rangefinder needle thumb
            drawLine(
                color = Color.White,
                start = Offset(thumbX, cy - 6.5.dp.toPx()),
                end = Offset(thumbX, cy + 6.5.dp.toPx()),
                strokeWidth = 2.2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}
