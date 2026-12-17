package com.nokt.camera.ui.lab

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.FilterFrames
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nokt.camera.camera.HistogramMode
import com.nokt.camera.frame.FrameTemplate
import com.nokt.camera.storage.ExportImageFormat
import com.nokt.camera.ui.components.GlassPill
import com.nokt.camera.ui.components.OpticalHudBanner
import com.nokt.camera.ui.components.PrecisionTickScrubber
import com.nokt.camera.ui.components.ReticleSwitch
import com.nokt.camera.ui.theme.NoktColors
import com.nokt.camera.ui.theme.NoktTextStyles
import com.nokt.camera.ui.viewfinder.LiveHistogramWidget
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

private enum class LabToolTab(val label: String) {
    LOOK("Look"),
    TONE("Tone"),
    COLOR("Color"),
    FX("Effects"),
    CROP("Crop"),
    EXPORT("Export")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabEditorScreen(
    viewModel: LabViewModel,
    initialUri: Uri?,
    initialIsVideo: Boolean = false,
    onBack: () -> Unit,
    onRequestProUnlock: (String) -> Unit
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsState()
    var showFrameSheet by remember { mutableStateOf(false) }
    var showSaveRecipeDialog by remember { mutableStateOf(false) }
    var recipeNameDraft by remember { mutableStateOf("") }
    var holdingCompareOriginal by remember { mutableStateOf(false) }
    var activeTab by remember { mutableStateOf(LabToolTab.LOOK) }
    var hudMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(hudMessage) {
        if (hudMessage != null) {
            delay(1800L)
            hudMessage = null
        }
    }

    LaunchedEffect(initialUri, initialIsVideo) {
        if (initialUri != null) {
            viewModel.loadUris(listOf(initialUri), isVideo = initialIsVideo)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is LabEvent.ShowMessage -> hudMessage = event.text
                is LabEvent.RequestProUnlock -> onRequestProUnlock(event.featureName)
            }
        }
    }

    val singlePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) viewModel.loadUris(listOf(uri), isVideo = false)
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) viewModel.loadUris(listOf(uri), isVideo = true)
    }

    val batchPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 12)
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.loadUris(uris, isVideo = false)
    }

    val dngPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.loadUris(listOf(uri), isVideo = false)
    }

    val cubePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importCustomLut(uri)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NoktColors.BackgroundPure)
            .safeDrawingPadding()
    ) {
        // Clean Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = NoktColors.TextPrimary)
                }
                Column {
                    Text(
                        text = if (state.isVideoMode) "Video Darkroom" else "Darkroom Lab",
                        style = MaterialTheme.typography.titleMedium,
                        color = NoktColors.TextPrimary
                    )
                    if (state.selectedUris.isNotEmpty()) {
                        Text(
                            text = if (state.isVideoMode) "3D LUT Video Grading" else state.activeExif.formatTelemetryLine(),
                            style = NoktTextStyles.TelemetrySmall,
                            color = NoktColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (state.selectedUris.isNotEmpty()) {
                    IconButton(onClick = { viewModel.undo() }, enabled = state.canUndo, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Undo,
                            contentDescription = "Undo",
                            tint = if (state.canUndo) Color.White else NoktColors.TextTertiary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = { viewModel.redo() }, enabled = state.canRedo, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Redo,
                            contentDescription = "Redo",
                            tint = if (state.canRedo) Color.White else NoktColors.TextTertiary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            recipeNameDraft = ""
                            showSaveRecipeDialog = true
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.BookmarkAdd,
                            contentDescription = "Save as Recipe",
                            tint = NoktColors.TextSilver,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = { viewModel.resetAdjustments() }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Reset",
                            tint = NoktColors.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(NoktColors.TextPrimary)
                            .clickable(enabled = !state.isExporting) { viewModel.exportMedia() }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (state.isExporting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                color = NoktColors.BackgroundPure,
                                strokeWidth = 1.8.dp
                            )
                        } else {
                            Text(
                                text = when {
                                    state.isVideoMode -> "EXPORT MP4"
                                    state.selectedUris.size > 1 -> "SAVE (${state.selectedUris.size})"
                                    else -> "SAVE"
                                },
                                style = NoktTextStyles.TelemetrySmall.copy(fontWeight = FontWeight.Bold),
                                color = NoktColors.BackgroundPure
                            )
                        }
                    }
                } else {
                    IconButton(
                        onClick = {
                            singlePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                    ) {
                        Icon(Icons.Filled.AddPhotoAlternate, contentDescription = "Pick Photo", tint = NoktColors.TextSilver)
                    }
                }
            }
        }

        HorizontalDivider(thickness = 0.75.dp, color = NoktColors.BorderHairline)

        if (state.selectedUris.isEmpty()) {
            // Editorial Apple Darkroom Entry Screen + Recent DCIM/Reticle Quick-Pick Strip
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Reticle Darkroom",
                    style = MaterialTheme.typography.headlineSmall,
                    color = NoktColors.TextPrimary
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Grade photos, RAW DNGs, and videos with 3D LUTs, precision tone curves, straighten & crop, and optical EXIF frames.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NoktColors.TextSecondary,
                    textAlign = TextAlign.Center
                )

                if (state.recentCaptures.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(22.dp))
                    Text(
                        text = "Recent Captures",
                        style = MaterialTheme.typography.labelMedium,
                        color = NoktColors.TextSecondary,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(state.recentCaptures, key = { it.first.toString() }) { (uri, bmp) ->
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Recent capture",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .border(0.6.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(14.dp))
                                    .clickable { viewModel.loadUris(listOf(uri), isVideo = false) }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                Button(
                    onClick = {
                        singlePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black
                    )
                ) {
                    Text("Open Photo", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(NoktColors.LiquidGlassFill)
                            .border(0.65.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(16.dp))
                            .clickable {
                                videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Filled.Movie, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Text("Grade Video", style = MaterialTheme.typography.labelMedium, color = Color.White)
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(NoktColors.LiquidGlassFill)
                            .border(0.65.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(16.dp))
                            .clickable { dngPicker.launch(arrayOf("image/x-adobe-dng", "image/*")) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Open RAW DNG", style = MaterialTheme.typography.labelMedium, color = Color.White)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(NoktColors.SurfaceElevated)
                        .border(0.6.dp, NoktColors.BorderHairline, RoundedCornerShape(16.dp))
                        .clickable {
                            if (state.entitlements.canBatchExport) {
                                batchPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            } else {
                                onRequestProUnlock("Batch Lab Export")
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!state.entitlements.canBatchExport) {
                            Icon(Icons.Filled.Lock, contentDescription = null, tint = NoktColors.TextSilver, modifier = Modifier.size(14.dp))
                        }
                        Text("Batch Grade Photos", style = MaterialTheme.typography.labelMedium, color = NoktColors.TextSilver)
                    }
                }
            }
        } else {
            // Spacious Live Preview Canvas (Hold anywhere to compare Original vs Graded!)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(NoktColors.BackgroundPure)
                    .padding(10.dp)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                holdingCompareOriginal = true
                                tryAwaitRelease()
                                holdingCompareOriginal = false
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                val bmp = if (holdingCompareOriginal) state.originalPreviewBitmap else state.previewBitmap
                if (bmp != null && !bmp.isRecycled) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Darkroom Preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                if (holdingCompareOriginal) {
                    Text(
                        text = "Original",
                        style = NoktTextStyles.TelemetrySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .clip(RoundedCornerShape(999.dp))
                            .background(NoktColors.LiquidGlassFill)
                            .border(0.6.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(999.dp))
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                } else if (state.isRenderingPreview || state.isExporting) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .clip(RoundedCornerShape(999.dp))
                            .background(NoktColors.LiquidGlassFill)
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), color = Color.White, strokeWidth = 1.6.dp)
                        Text(
                            text = state.exportProgressText ?: "Rendering...",
                            style = NoktTextStyles.TelemetrySmall,
                            color = Color.White
                        )
                    }
                }

                // Live Reactive RGB Histogram in Tone & Color tabs!
                if (!state.isVideoMode && (activeTab == LabToolTab.TONE || activeTab == LabToolTab.COLOR)) {
                    LiveHistogramWidget(
                        data = state.previewHistogram,
                        mode = HistogramMode.RGB,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                    )
                }

                OpticalHudBanner(
                    message = hudMessage,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 6.dp)
                )
            }

            if (state.selectedUris.size > 1) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(state.selectedUris) { idx, _ ->
                        GlassPill(
                            onClick = { viewModel.selectActiveIndex(idx) },
                            selected = idx == state.activeUriIndex
                        ) {
                            Text(
                                text = "IMG ${idx + 1}",
                                style = NoktTextStyles.TelemetrySmall,
                                color = if (idx == state.activeUriIndex) Color.White else NoktColors.TextSecondary
                            )
                        }
                    }
                }
            }

            // Clean Multi-Tab Bottom Grading Deck
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(NoktColors.SurfaceElevated)
                    .border(0.75.dp, NoktColors.BorderHairline, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                    .padding(top = 12.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (activeTab) {
                    LabToolTab.LOOK -> {
                        // Saved Film Recipes quick strip
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(state.recipes, key = { it.id }) { recipe ->
                                GlassPill(
                                    onClick = { viewModel.applyRecipe(recipe) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = recipe.name.uppercase(),
                                        style = NoktTextStyles.TelemetrySmall.copy(fontSize = 9.5.sp),
                                        color = NoktColors.TextSilver
                                    )
                                }
                            }
                        }

                        // Real Photo-Preview 3D LUT Cards
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(state.presets, key = { it.id }) { preset ->
                                val selected = preset.id == state.selectedLutId
                                val locked = preset.isPro && !state.entitlements.canUseAllLuts
                                val thumb = state.lutThumbnails[preset.id]
                                Column(
                                    modifier = Modifier
                                        .width(72.dp)
                                        .clickable { viewModel.selectLut(preset) },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(66.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color(0xFF141418))
                                            .border(
                                                if (selected) 1.6.dp else 0.65.dp,
                                                if (selected) Color.White else NoktColors.BorderHairline,
                                                RoundedCornerShape(12.dp)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (thumb != null && !thumb.isRecycled) {
                                            Image(
                                                bitmap = thumb.asImageBitmap(),
                                                contentDescription = preset.name,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(Brush.linearGradient(listOf(preset.swatchPrimary, preset.swatchSecondary)))
                                            )
                                        }
                                        if (locked) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(4.dp)
                                                    .size(16.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.Black.copy(alpha = 0.65f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(Icons.Filled.Lock, contentDescription = null, tint = NoktColors.TextSilver, modifier = Modifier.size(10.dp))
                                            }
                                        }
                                    }
                                    Text(
                                        text = preset.name,
                                        style = NoktTextStyles.TelemetrySmall.copy(
                                            fontSize = 10.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                        ),
                                        color = if (selected) Color.White else NoktColors.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            item {
                                Column(
                                    modifier = Modifier
                                        .width(56.dp)
                                        .clickable {
                                            if (state.entitlements.canImportCustomLuts) cubePicker.launch(arrayOf("*/*"))
                                            else onRequestProUnlock("Custom .cube LUT Import")
                                        },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(NoktColors.BackgroundPure)
                                            .border(0.75.dp, NoktColors.BorderHairline, RoundedCornerShape(12.dp)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (state.entitlements.canImportCustomLuts) Icons.Filled.Add else Icons.Filled.Lock,
                                            contentDescription = "Import .cube",
                                            tint = NoktColors.TextSilver,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Text("IMPORT", style = NoktTextStyles.TelemetrySmall.copy(fontSize = 9.sp), color = NoktColors.TextSecondary)
                                }
                            }
                        }

                        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                            LabSliderRow("INTENSITY", state.lutIntensity, 0f..1f, "${(state.lutIntensity * 100).roundToInt()}%") {
                                viewModel.updateLutIntensity(it)
                            }
                        }
                    }

                    LabToolTab.TONE -> {
                        Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            LabSliderRow("EXPOSURE", state.exposureEv, -2f..2f, String.format(Locale.US, "%+.2f", state.exposureEv)) { viewModel.updateExposure(it) }
                            LabSliderRow("CONTRAST", state.contrast, 0.6f..1.5f, String.format(Locale.US, "%.2f", state.contrast)) { viewModel.updateContrast(it) }
                            LabSliderRow("HIGHLIGHTS", state.highlights, -1f..1f, "${(state.highlights * 100).roundToInt()}") { viewModel.updateHighlights(it) }
                            LabSliderRow("SHADOWS", state.shadows, -1f..1f, "${(state.shadows * 100).roundToInt()}") { viewModel.updateShadows(it) }
                            LabSliderRow("WHITES", state.whites, -1f..1f, "${(state.whites * 100).roundToInt()}") { viewModel.updateWhites(it) }
                            LabSliderRow("BLACKS", state.blacks, -1f..1f, "${(state.blacks * 100).roundToInt()}") { viewModel.updateBlacks(it) }
                        }
                    }

                    LabToolTab.COLOR -> {
                        Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            LabSliderRow("TEMP", state.temperature, -1f..1f, "${(state.temperature * 100).roundToInt()}") { viewModel.updateTemperature(it) }
                            LabSliderRow("TINT", state.tint, -1f..1f, "${(state.tint * 100).roundToInt()}") { viewModel.updateTint(it) }
                            LabSliderRow("SATURATION", state.saturation, 0f..1.8f, "${(state.saturation * 100).roundToInt()}%") { viewModel.updateSaturation(it) }
                            LabSliderRow("VIBRANCE", state.vibrance, -1f..1f, "${(state.vibrance * 100).roundToInt()}") { viewModel.updateVibrance(it) }
                        }
                    }

                    LabToolTab.FX -> {
                        Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            LabSliderRow("HALATION", state.halationAmount, 0f..1f, "${(state.halationAmount * 100).roundToInt()}%") { viewModel.updateHalation(it) }
                            LabSliderRow("FILM GRAIN", state.grainAmount, 0f..1f, "${(state.grainAmount * 100).roundToInt()}%") { viewModel.updateGrain(it) }
                            LabSliderRow("VIGNETTE", state.vignetteAmount, 0f..1f, "${(state.vignetteAmount * 100).roundToInt()}%") { viewModel.updateVignette(it) }
                            LabSliderRow("SHARPEN", state.sharpening, 0f..1f, "${(state.sharpening * 100).roundToInt()}%") { viewModel.updateSharpening(it) }
                        }
                    }

                    LabToolTab.CROP -> {
                        if (state.isVideoMode) {
                            Text(
                                text = "Crop & Straighten applies to still photos.",
                                style = MaterialTheme.typography.bodySmall,
                                color = NoktColors.TextSecondary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                            )
                        } else {
                            Column(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    LabSliderRow(
                                        label = "STRAIGHTEN",
                                        value = state.straightenDegrees,
                                        valueRange = -45f..45f,
                                        formattedValue = String.format(Locale.US, "%+.1f°", state.straightenDegrees),
                                        modifier = Modifier.weight(1f)
                                    ) { viewModel.updateStraighten(it) }
                                    IconButton(onClick = { viewModel.rotateQuarterTurn() }, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = "Rotate 90°", tint = Color.White, modifier = Modifier.size(19.dp))
                                    }
                                    IconButton(onClick = { viewModel.toggleFlipHorizontal() }, modifier = Modifier.size(36.dp)) {
                                        Icon(
                                            Icons.Filled.Flip,
                                            contentDescription = "Flip Horizontal",
                                            tint = if (state.flipHorizontal) Color.White else NoktColors.TextSecondary,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(LabCropPreset.entries) { preset ->
                                        GlassPill(
                                            onClick = { viewModel.selectCropPreset(preset) },
                                            selected = state.cropPreset == preset,
                                            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 6.dp)
                                        ) {
                                            Text(
                                                text = preset.label,
                                                style = NoktTextStyles.TelemetrySmall,
                                                color = if (state.cropPreset == preset) Color.White else NoktColors.TextSecondary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    LabToolTab.EXPORT -> {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (!state.isVideoMode) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    GlassPill(
                                        onClick = { showFrameSheet = true },
                                        selected = state.frameTemplate != FrameTemplate.NONE
                                    ) {
                                        Icon(Icons.Filled.FilterFrames, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                        Text(
                                            text = "FRAME: ${state.frameTemplate.shortName}",
                                            style = NoktTextStyles.TelemetrySmall,
                                            color = Color.White
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        ExportImageFormat.entries.forEach { fmt ->
                                            GlassPill(
                                                onClick = { viewModel.selectExportFormat(fmt) },
                                                selected = state.exportFormat == fmt,
                                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 5.dp)
                                            ) {
                                                Text(
                                                    text = fmt.extension.uppercase(),
                                                    style = NoktTextStyles.TelemetrySmall,
                                                    color = if (state.exportFormat == fmt) Color.White else NoktColors.TextSecondary
                                                )
                                            }
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(
                                            text = if (state.preserveExif) "Preserve EXIF Metadata" else "Strip EXIF (Privacy Mode)",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = NoktColors.TextPrimary
                                        )
                                        Text("Saves to DCIM/Reticle", style = NoktTextStyles.TelemetrySmall, color = NoktColors.TextSecondary)
                                    }
                                    ReticleSwitch(
                                        checked = state.preserveExif,
                                        onCheckedChange = { viewModel.setPreserveExif(it) }
                                    )
                                }
                            } else {
                                Text(
                                    text = "Exports hardware-encoded H.264 MP4 preserving original audio track cleanly into DCIM/Reticle.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NoktColors.TextSecondary
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(thickness = 0.75.dp, color = NoktColors.BorderHairline)

                // Clean 6-tab bottom bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    LabToolTab.entries.forEach { tab ->
                        val selected = tab == activeTab
                        Column(
                            modifier = Modifier
                                .clickable { activeTab = tab }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = tab.label,
                                style = NoktTextStyles.TelemetrySmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                ),
                                color = if (selected) Color.White else NoktColors.TextSecondary
                            )
                            Box(
                                modifier = Modifier
                                    .size(if (selected) 3.5.dp else 0.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showFrameSheet) {
        FramePickerSheet(
            selectedTemplate = state.frameTemplate,
            photographerSignature = state.photographerSignature,
            isProUnlocked = state.entitlements.canUseAllFrames,
            onSelectTemplate = { viewModel.selectFrameTemplate(it) },
            onUpdateSignature = { viewModel.updatePhotographerSignature(it) },
            onDismiss = { showFrameSheet = false }
        )
    }

    if (showSaveRecipeDialog) {
        ModalBottomSheet(
            onDismissRequest = { showSaveRecipeDialog = false },
            containerColor = NoktColors.SurfaceElevated,
            contentColor = Color.White
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Save Film Recipe", style = MaterialTheme.typography.titleMedium, color = Color.White)
                OutlinedTextField(
                    value = recipeNameDraft,
                    onValueChange = { recipeNameDraft = it },
                    placeholder = { Text("e.g. Tokyo Midnight 400", color = NoktColors.TextTertiary) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.White,
                        unfocusedBorderColor = NoktColors.BorderHairline,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
                Button(
                    onClick = {
                        viewModel.saveCurrentAsRecipe(recipeNameDraft)
                        showSaveRecipeDialog = false
                    },
                    enabled = recipeNameDraft.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
                ) {
                    Text("Save Recipe", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold))
                }
            }
        }
    }
}

@Composable
private fun LabSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    formattedValue: String,
    modifier: Modifier = Modifier,
    onValueChange: (Float) -> Unit
) {
    val defaultCenter = if (valueRange.start < 0f && valueRange.endInclusive > 0f) {
        0f
    } else if (valueRange.start == 0.6f || valueRange.endInclusive == 1.8f) {
        1f
    } else {
        valueRange.start
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label.lowercase().replaceFirstChar { it.uppercase() },
            style = NoktTextStyles.TelemetrySmall,
            color = NoktColors.TextSecondary,
            modifier = Modifier.width(74.dp)
        )
        PrecisionTickScrubber(
            value = value,
            valueRange = valueRange,
            defaultValue = defaultCenter,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = formattedValue,
            style = NoktTextStyles.TelemetrySmall,
            color = NoktColors.TextSilver,
            modifier = Modifier.width(42.dp)
        )
    }
}
