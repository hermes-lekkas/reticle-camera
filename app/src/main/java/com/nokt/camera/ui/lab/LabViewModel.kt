package com.nokt.camera.ui.lab

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import com.nokt.camera.frame.BitmapTransformUtils
import com.nokt.camera.frame.ExifMetadata
import com.nokt.camera.frame.ExifMetadataReader
import com.nokt.camera.frame.FrameTemplate
import com.nokt.camera.frame.OpticalFrameCompositor
import com.nokt.camera.gl.BuiltInLuts
import com.nokt.camera.gl.CubeLut
import com.nokt.camera.gl.HistogramData
import com.nokt.camera.gl.LookParameters
import com.nokt.camera.gl.LutPreset
import com.nokt.camera.gl.OffscreenLutProcessor
import com.nokt.camera.gl.VideoLutTranscoder
import com.nokt.camera.licensing.Entitlements
import com.nokt.camera.licensing.LicenseRepository
import com.nokt.camera.storage.CustomLutStore
import com.nokt.camera.storage.ExportImageFormat
import com.nokt.camera.storage.FilmRecipe
import com.nokt.camera.storage.FilmRecipeStore
import com.nokt.camera.storage.MediaStoreSaver
import com.nokt.camera.storage.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

enum class LabCropPreset(val label: String, val ratio: Float?) {
    FREE("FREE", null),
    RATIO_4_3("4:3", 4f / 3f),
    RATIO_3_2("3:2", 3f / 2f),
    RATIO_4_5("4:5", 4f / 5f),
    RATIO_16_9("16:9", 16f / 9f),
    RATIO_1_1("1:1", 1f),
    XPAN("XPAN", 65f / 24f)
}

data class LabUiState(
    val selectedUris: List<Uri> = emptyList(),
    val activeUriIndex: Int = 0,
    val isVideoMode: Boolean = false,
    val previewBitmap: Bitmap? = null,
    val originalPreviewBitmap: Bitmap? = null,
    val previewHistogram: HistogramData = HistogramData(),
    val lutThumbnails: Map<String, Bitmap> = emptyMap(),
    val recentCaptures: List<Pair<Uri, Bitmap>> = emptyList(),
    val activeExif: ExifMetadata = ExifMetadata(),
    val presets: List<LutPreset> = BuiltInLuts.ALL,
    val recipes: List<FilmRecipe> = FilmRecipeStore.BUILT_IN_RECIPES,
    val entitlements: Entitlements = Entitlements.FREE,
    val selectedLutId: String = "nokt_authentic",
    val lutIntensity: Float = 0.85f,
    // Tone
    val exposureEv: Float = 0.0f,
    val contrast: Float = 1.0f,
    val highlights: Float = 0.0f,
    val shadows: Float = 0.0f,
    val whites: Float = 0.0f,
    val blacks: Float = 0.0f,
    // Color
    val temperature: Float = 0.0f,
    val tint: Float = 0.0f,
    val saturation: Float = 1.0f,
    val vibrance: Float = 0.0f,
    // Effects
    val sharpening: Float = 0.0f,
    val halationAmount: Float = 0.0f,
    val grainAmount: Float = 0.0f,
    val vignetteAmount: Float = 0.1f,
    // Crop & Straighten
    val straightenDegrees: Float = 0f,
    val quarterTurns: Int = 0,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val cropPreset: LabCropPreset = LabCropPreset.FREE,
    // Undo / Redo availability
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    // Export & Frame
    val frameTemplate: FrameTemplate = FrameTemplate.NONE,
    val photographerSignature: String = "",
    val exportFormat: ExportImageFormat = ExportImageFormat.JPEG,
    val preserveExif: Boolean = true,
    val isRenderingPreview: Boolean = false,
    val isExporting: Boolean = false,
    val exportProgressText: String? = null
)

sealed interface LabEvent {
    data class ShowMessage(val text: String) : LabEvent
    data class RequestProUnlock(val featureName: String) : LabEvent
}

class LabViewModel(
    private val context: Context,
    private val customLutStore: CustomLutStore,
    private val filmRecipeStore: FilmRecipeStore,
    private val settingsStore: SettingsStore,
    private val licenseRepository: LicenseRepository,
    private val offscreenLutProcessor: OffscreenLutProcessor,
    private val videoLutTranscoder: VideoLutTranscoder,
    private val mediaStoreSaver: MediaStoreSaver
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _uiState = MutableStateFlow(LabUiState())
    val uiState: StateFlow<LabUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<LabEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<LabEvent> = _events.asSharedFlow()

    private var sourcePreviewBitmap: Bitmap? = null
    private var renderJob: Job? = null
    private var lutThumbJob: Job? = null

    private data class LabEditSnapshot(
        val selectedLutId: String,
        val lutIntensity: Float,
        val exposureEv: Float,
        val contrast: Float,
        val highlights: Float,
        val shadows: Float,
        val whites: Float,
        val blacks: Float,
        val temperature: Float,
        val tint: Float,
        val saturation: Float,
        val vibrance: Float,
        val sharpening: Float,
        val halationAmount: Float,
        val grainAmount: Float,
        val vignetteAmount: Float,
        val straightenDegrees: Float,
        val quarterTurns: Int,
        val flipHorizontal: Boolean,
        val flipVertical: Boolean,
        val cropPreset: LabCropPreset,
        val frameTemplate: FrameTemplate
    )

    private val undoStack = ArrayDeque<LabEditSnapshot>()
    private val redoStack = ArrayDeque<LabEditSnapshot>()
    private var lastSliderPushMs = 0L

    private fun captureSnapshot(s: LabUiState) = LabEditSnapshot(
        selectedLutId = s.selectedLutId,
        lutIntensity = s.lutIntensity,
        exposureEv = s.exposureEv,
        contrast = s.contrast,
        highlights = s.highlights,
        shadows = s.shadows,
        whites = s.whites,
        blacks = s.blacks,
        temperature = s.temperature,
        tint = s.tint,
        saturation = s.saturation,
        vibrance = s.vibrance,
        sharpening = s.sharpening,
        halationAmount = s.halationAmount,
        grainAmount = s.grainAmount,
        vignetteAmount = s.vignetteAmount,
        straightenDegrees = s.straightenDegrees,
        quarterTurns = s.quarterTurns,
        flipHorizontal = s.flipHorizontal,
        flipVertical = s.flipVertical,
        cropPreset = s.cropPreset,
        frameTemplate = s.frameTemplate
    )

    private fun pushUndo(isContinuousSlider: Boolean = false) {
        val now = System.currentTimeMillis()
        if (isContinuousSlider && now - lastSliderPushMs < 450L) return
        if (isContinuousSlider) lastSliderPushMs = now
        val snap = captureSnapshot(_uiState.value)
        if (undoStack.lastOrNull() != snap) {
            undoStack.addLast(snap)
            if (undoStack.size > 25) undoStack.removeFirst()
            redoStack.clear()
        }
    }

    private fun applySnapshot(snap: LabEditSnapshot) {
        _uiState.update {
            it.copy(
                selectedLutId = snap.selectedLutId,
                lutIntensity = snap.lutIntensity,
                exposureEv = snap.exposureEv,
                contrast = snap.contrast,
                highlights = snap.highlights,
                shadows = snap.shadows,
                whites = snap.whites,
                blacks = snap.blacks,
                temperature = snap.temperature,
                tint = snap.tint,
                saturation = snap.saturation,
                vibrance = snap.vibrance,
                sharpening = snap.sharpening,
                halationAmount = snap.halationAmount,
                grainAmount = snap.grainAmount,
                vignetteAmount = snap.vignetteAmount,
                straightenDegrees = snap.straightenDegrees,
                quarterTurns = snap.quarterTurns,
                flipHorizontal = snap.flipHorizontal,
                flipVertical = snap.flipVertical,
                cropPreset = snap.cropPreset,
                frameTemplate = snap.frameTemplate,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty()
            )
        }
        schedulePreviewRender(0L)
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(captureSnapshot(_uiState.value))
        applySnapshot(prev)
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(captureSnapshot(_uiState.value))
        applySnapshot(next)
    }

    init {
        loadRecentCaptures()
        scope.launch {
            combine(
                licenseRepository.entitlements,
                customLutStore.presets,
                settingsStore.settingsFlow,
                filmRecipeStore.recipesFlow
            ) { entitlements, presets, settings, recipes ->
                Quad(entitlements, presets, settings, recipes)
            }.collect { (entitlements, presets, settings, recipes) ->
                _uiState.update { state ->
                    state.copy(
                        entitlements = entitlements,
                        presets = presets,
                        recipes = recipes,
                        photographerSignature = state.photographerSignature.ifEmpty { settings.photographerSignature },
                        preserveExif = if (state.selectedUris.isEmpty()) !settings.stripExifByDefault else state.preserveExif
                    )
                }
            }
        }
    }

    fun loadUris(uris: List<Uri>, isVideo: Boolean = false) {
        if (uris.isEmpty()) return
        val capped = if (uris.size > 1 && !isVideo && !_uiState.value.entitlements.canBatchExport) {
            _events.tryEmit(LabEvent.RequestProUnlock("Batch Lab Export"))
            listOf(uris.first())
        } else if (isVideo) {
            listOf(uris.first())
        } else {
            uris
        }
        _uiState.update {
            it.copy(
                selectedUris = capped,
                activeUriIndex = 0,
                isVideoMode = isVideo,
                frameTemplate = if (isVideo) FrameTemplate.NONE else it.frameTemplate
            )
        }
        loadActiveSourceBitmap()
    }

    fun selectActiveIndex(index: Int) {
        val list = _uiState.value.selectedUris
        if (index !in list.indices) return
        _uiState.update { it.copy(activeUriIndex = index) }
        loadActiveSourceBitmap()
    }

    fun selectLut(preset: LutPreset) {
        if (preset.isPro && !_uiState.value.entitlements.canUseAllLuts) {
            _events.tryEmit(LabEvent.RequestProUnlock(preset.name))
            return
        }
        pushUndo()
        _uiState.update { it.copy(selectedLutId = preset.id, canUndo = undoStack.isNotEmpty(), canRedo = false) }
        schedulePreviewRender()
    }

    fun applyRecipe(recipe: FilmRecipe) {
        val targetPreset = customLutStore.findPresetById(recipe.lutId)
        if (targetPreset.isPro && !_uiState.value.entitlements.canUseAllLuts) {
            _events.tryEmit(LabEvent.RequestProUnlock(recipe.name))
            return
        }
        _uiState.update {
            it.copy(
                selectedLutId = recipe.lutId,
                lutIntensity = recipe.lutIntensity,
                exposureEv = recipe.exposureEv,
                contrast = recipe.contrast,
                highlights = recipe.highlights,
                shadows = recipe.shadows,
                temperature = recipe.temperature,
                saturation = recipe.saturation,
                halationAmount = recipe.halationAmount,
                grainAmount = recipe.grainAmount,
                vignetteAmount = recipe.vignetteAmount
            )
        }
        schedulePreviewRender(debounceMs = 0L)
        _events.tryEmit(LabEvent.ShowMessage("Applied recipe: ${recipe.name}"))
    }

    fun saveCurrentAsRecipe(name: String) {
        val clean = name.trim().take(28)
        if (clean.isEmpty()) return
        val s = _uiState.value
        scope.launch {
            filmRecipeStore.saveCustomRecipe(
                FilmRecipe(
                    id = "",
                    name = clean,
                    lutId = s.selectedLutId,
                    lutIntensity = s.lutIntensity,
                    exposureEv = s.exposureEv,
                    contrast = s.contrast,
                    highlights = s.highlights,
                    shadows = s.shadows,
                    temperature = s.temperature,
                    saturation = s.saturation,
                    halationAmount = s.halationAmount,
                    grainAmount = s.grainAmount,
                    vignetteAmount = s.vignetteAmount
                )
            )
            _events.tryEmit(LabEvent.ShowMessage("Saved recipe \"$clean\""))
        }
    }

    fun importCustomLut(uri: Uri) {
        if (!_uiState.value.entitlements.canImportCustomLuts) {
            _events.tryEmit(LabEvent.RequestProUnlock("Custom .cube LUT Import"))
            return
        }
        scope.launch {
            customLutStore.importFromUri(uri)
                .onSuccess { imported ->
                    _uiState.update { it.copy(selectedLutId = imported.id) }
                    schedulePreviewRender()
                    _events.tryEmit(LabEvent.ShowMessage("Imported ${imported.name}"))
                }
                .onFailure { err ->
                    _events.tryEmit(LabEvent.ShowMessage(err.message ?: "Invalid .cube LUT"))
                }
        }
    }

    fun updateLutIntensity(v: Float) { pushUndo(true); _uiState.update { it.copy(lutIntensity = v.coerceIn(0f, 1f), canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender() }
    fun updateExposure(v: Float) { pushUndo(true); _uiState.update { it.copy(exposureEv = v.coerceIn(-2f, 2f), canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender() }
    fun updateContrast(v: Float) { pushUndo(true); _uiState.update { it.copy(contrast = v.coerceIn(0.6f, 1.5f), canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender() }
    fun updateHighlights(v: Float) { pushUndo(true); _uiState.update { it.copy(highlights = v.coerceIn(-1f, 1f), canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender() }
    fun updateShadows(v: Float) { pushUndo(true); _uiState.update { it.copy(shadows = v.coerceIn(-1f, 1f), canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender() }
    fun updateWhites(v: Float) { pushUndo(true); _uiState.update { it.copy(whites = v.coerceIn(-1f, 1f), canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender() }
    fun updateBlacks(v: Float) { pushUndo(true); _uiState.update { it.copy(blacks = v.coerceIn(-1f, 1f), canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender() }
    fun updateTemperature(v: Float) { pushUndo(true); _uiState.update { it.copy(temperature = v.coerceIn(-1f, 1f), canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender() }
    fun updateTint(v: Float) { pushUndo(true); _uiState.update { it.copy(tint = v.coerceIn(-1f, 1f), canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender() }
    fun updateSaturation(v: Float) { pushUndo(true); _uiState.update { it.copy(saturation = v.coerceIn(0f, 1.8f), canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender() }
    fun updateVibrance(v: Float) { pushUndo(true); _uiState.update { it.copy(vibrance = v.coerceIn(-1f, 1f), canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender() }
    fun updateSharpening(v: Float) { pushUndo(true); _uiState.update { it.copy(sharpening = v.coerceIn(0f, 1f), canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender() }
    fun updateHalation(v: Float) { pushUndo(true); _uiState.update { it.copy(halationAmount = v.coerceIn(0f, 1f), canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender() }
    fun updateGrain(v: Float) { pushUndo(true); _uiState.update { it.copy(grainAmount = v.coerceIn(0f, 1f), canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender() }
    fun updateVignette(v: Float) { pushUndo(true); _uiState.update { it.copy(vignetteAmount = v.coerceIn(0f, 1f), canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender() }

    fun updateStraighten(deg: Float) { pushUndo(true); _uiState.update { it.copy(straightenDegrees = deg.coerceIn(-45f, 45f), canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender() }
    fun rotateQuarterTurn() { pushUndo(); _uiState.update { it.copy(quarterTurns = (it.quarterTurns + 1) % 4, canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender(0L) }
    fun toggleFlipHorizontal() { pushUndo(); _uiState.update { it.copy(flipHorizontal = !it.flipHorizontal, canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender(0L) }
    fun toggleFlipVertical() { pushUndo(); _uiState.update { it.copy(flipVertical = !it.flipVertical, canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender(0L) }
    fun selectCropPreset(preset: LabCropPreset) { pushUndo(); _uiState.update { it.copy(cropPreset = preset, canUndo = undoStack.isNotEmpty(), canRedo = false) }; schedulePreviewRender(0L) }

    fun selectFrameTemplate(template: FrameTemplate) {
        if (template.isPro && !_uiState.value.entitlements.canUseAllFrames) {
            _events.tryEmit(LabEvent.RequestProUnlock(template.displayName))
            return
        }
        _uiState.update { it.copy(frameTemplate = template) }
        schedulePreviewRender()
    }

    fun updatePhotographerSignature(sig: String) {
        val trimmed = sig.take(48)
        _uiState.update { it.copy(photographerSignature = trimmed) }
        scope.launch { settingsStore.updatePhotographerSignature(trimmed) }
        schedulePreviewRender()
    }

    fun selectExportFormat(format: ExportImageFormat) = _uiState.update { it.copy(exportFormat = format) }
    fun setPreserveExif(preserve: Boolean) = _uiState.update { it.copy(preserveExif = preserve) }

    fun resetAdjustments() {
        pushUndo()
        _uiState.update {
            it.copy(
                lutIntensity = 0.85f,
                exposureEv = 0f,
                contrast = 1f,
                highlights = 0f,
                shadows = 0f,
                whites = 0f,
                blacks = 0f,
                temperature = 0f,
                tint = 0f,
                saturation = 1f,
                vibrance = 0f,
                sharpening = 0f,
                halationAmount = 0f,
                grainAmount = 0f,
                vignetteAmount = 0f,
                straightenDegrees = 0f,
                quarterTurns = 0,
                flipHorizontal = false,
                flipVertical = false,
                cropPreset = LabCropPreset.FREE,
                frameTemplate = FrameTemplate.NONE,
                canUndo = undoStack.isNotEmpty(),
                canRedo = false
            )
        }
        schedulePreviewRender(0L)
    }

    fun exportMedia() {
        val state = _uiState.value
        if (state.selectedUris.isEmpty() || state.isExporting) return

        if (state.isVideoMode) {
            exportGradedVideo(state)
        } else {
            exportPhotos(state)
        }
    }

    private fun exportGradedVideo(state: LabUiState) {
        val uri = state.selectedUris.first()
        scope.launch {
            _uiState.update { it.copy(isExporting = true, exportProgressText = "Grading video 0%...") }
            val tempOut = File(context.cacheDir, "reticle_lab_vid_${System.currentTimeMillis()}.mp4")
            try {
                val preset = customLutStore.findPresetById(state.selectedLutId)
                val lut = customLutStore.loadCubeLut(preset)
                val params = buildLookParams(state, preset.id == BuiltInLuts.NONE.id)

                videoLutTranscoder.transcodeVideo(
                    sourceUri = uri,
                    destFile = tempOut,
                    lut = lut,
                    params = params,
                    onProgress = { p ->
                        _uiState.update { it.copy(exportProgressText = "Grading video ${(p * 100).roundToInt()}%...") }
                    }
                ).getOrThrow()

                mediaStoreSaver.saveVideoFile(tempOut, prefix = "RETICLE_LAB_VID").getOrThrow()
                _events.tryEmit(LabEvent.ShowMessage("Saved graded MP4 to DCIM/Reticle"))
            } catch (t: Throwable) {
                _events.tryEmit(LabEvent.ShowMessage("Video export failed: ${t.message ?: "error"}"))
            } finally {
                tempOut.delete()
                _uiState.update { it.copy(isExporting = false, exportProgressText = null) }
            }
        }
    }

    private fun exportPhotos(state: LabUiState) {
        val urisToExport = if (state.selectedUris.size > 1 && !state.entitlements.canBatchExport) {
            listOf(state.selectedUris[state.activeUriIndex])
        } else {
            state.selectedUris
        }

        scope.launch {
            _uiState.update {
                it.copy(isExporting = true, exportProgressText = "Preparing 1 / ${urisToExport.size}...")
            }

            try {
                val preset = customLutStore.findPresetById(state.selectedLutId)
                val lut: CubeLut = customLutStore.loadCubeLut(preset)
                val params = buildLookParams(state, preset.id == BuiltInLuts.NONE.id)

                var successCount = 0
                urisToExport.forEachIndexed { idx, uri ->
                    _uiState.update {
                        it.copy(exportProgressText = "Exporting ${idx + 1} / ${urisToExport.size}...")
                    }
                    withContext(Dispatchers.Default) {
                        val exif = ExifMetadataReader.readFromUri(context, uri)
                        val decoded = decodeOrientedBitmap(uri, maxDimension = null)
                            ?: error("Could not decode image ${idx + 1}")

                        val transformed = try {
                            BitmapTransformUtils.applyStraightenAndCrop(
                                source = decoded,
                                straightenDegrees = state.straightenDegrees,
                                quarterTurns = state.quarterTurns,
                                targetAspect = state.cropPreset.ratio,
                                flipHorizontal = state.flipHorizontal,
                                flipVertical = state.flipVertical
                            )
                        } finally {
                            if (!decoded.isRecycled) decoded.recycle()
                        }

                        val graded = try {
                            offscreenLutProcessor.processBitmap(
                                source = transformed,
                                lut = lut,
                                params = params,
                                timeSeed = (idx + 1).toFloat()
                            )
                        } finally {
                            if (!transformed.isRecycled) transformed.recycle()
                        }

                        val finalBmp = if (state.frameTemplate != FrameTemplate.NONE) {
                            try {
                                OpticalFrameCompositor.applyFrame(
                                    source = graded,
                                    template = state.frameTemplate,
                                    metadata = exif,
                                    photographerSignature = state.photographerSignature
                                )
                            } finally {
                                if (!graded.isRecycled) graded.recycle()
                            }
                        } else {
                            graded
                        }

                        try {
                            mediaStoreSaver.saveBitmap(
                                bitmap = finalBmp,
                                format = state.exportFormat,
                                exifMetadata = exif,
                                preserveExif = state.preserveExif,
                                prefix = "RETICLE_LAB"
                            ).getOrThrow()
                            successCount++
                        } finally {
                            if (!finalBmp.isRecycled) finalBmp.recycle()
                        }
                    }
                }

                val label = if (successCount == 1) {
                    "Saved to DCIM/Reticle (${state.exportFormat.label})"
                } else {
                    "Batch exported $successCount photos to DCIM/Reticle"
                }
                _events.tryEmit(LabEvent.ShowMessage(label))
            } catch (t: Throwable) {
                _events.tryEmit(LabEvent.ShowMessage("Export failed: ${t.message ?: "error"}"))
            } finally {
                _uiState.update { it.copy(isExporting = false, exportProgressText = null) }
            }
        }
    }

    private fun buildLookParams(state: LabUiState, isNoneLut: Boolean) = LookParameters(
        lutIntensity = if (isNoneLut) 0f else state.lutIntensity,
        exposureEv = state.exposureEv,
        contrast = state.contrast,
        highlights = state.highlights,
        shadows = state.shadows,
        whites = state.whites,
        blacks = state.blacks,
        temperature = state.temperature,
        tint = state.tint,
        saturation = state.saturation,
        vibrance = state.vibrance,
        sharpening = state.sharpening,
        halationAmount = state.halationAmount,
        grainAmount = state.grainAmount,
        vignetteAmount = state.vignetteAmount
    )

    private fun loadActiveSourceBitmap() {
        val state = _uiState.value
        val uri = state.selectedUris.getOrNull(state.activeUriIndex) ?: return

        renderJob?.cancel()
        scope.launch {
            _uiState.update { it.copy(isRenderingPreview = true) }
            val result = withContext(Dispatchers.IO) {
                if (state.isVideoMode) {
                    val mmr = MediaMetadataRetriever()
                    val frame = try {
                        mmr.setDataSource(context, uri)
                        mmr.getFrameAtTime(0L)
                    } catch (_: Throwable) {
                        null
                    } finally {
                        mmr.release()
                    }
                    val scaled = frame?.let { downscaleIfNeeded(it, 1280) }
                    ExifMetadata(deviceModel = "VIDEO CLIP") to scaled
                } else {
                    val exif = ExifMetadataReader.readFromUri(context, uri)
                    val bmp = decodeOrientedBitmap(uri, maxDimension = 1280)
                    exif to bmp
                }
            }

            sourcePreviewBitmap?.let { if (!it.isRecycled) it.recycle() }
            sourcePreviewBitmap = result.second

            _uiState.update { it.copy(activeExif = result.first, originalPreviewBitmap = result.second) }
            if (result.second != null) {
                schedulePreviewRender(debounceMs = 0L)
                generateLutThumbnails(result.second!!)
            } else {
                _uiState.update { it.copy(isRenderingPreview = false) }
                _events.tryEmit(LabEvent.ShowMessage("Unable to open selected media"))
            }
        }
    }

    private fun schedulePreviewRender(debounceMs: Long = 35L) {
        val src = sourcePreviewBitmap ?: return
        if (src.isRecycled) return

        renderJob?.cancel()
        renderJob = scope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            val state = _uiState.value
            _uiState.update { it.copy(isRenderingPreview = true) }

            val rendered = runCatching {
                val preset = customLutStore.findPresetById(state.selectedLutId)
                val lut = customLutStore.loadCubeLut(preset)
                val params = buildLookParams(state, preset.id == BuiltInLuts.NONE.id)
                withContext(Dispatchers.Default) {
                    val geom = if (!state.isVideoMode) {
                        BitmapTransformUtils.applyStraightenAndCrop(
                            source = src,
                            straightenDegrees = state.straightenDegrees,
                            quarterTurns = state.quarterTurns,
                            targetAspect = state.cropPreset.ratio,
                            flipHorizontal = state.flipHorizontal,
                            flipVertical = state.flipVertical
                        )
                    } else {
                        src
                    }
                    val ownsGeom = geom !== src
                    val graded = try {
                        offscreenLutProcessor.processBitmap(geom, lut, params, timeSeed = 1.0f)
                    } finally {
                        if (ownsGeom && !geom.isRecycled) geom.recycle()
                    }
                    if (!state.isVideoMode && state.frameTemplate != FrameTemplate.NONE) {
                        try {
                            OpticalFrameCompositor.applyFrame(
                                source = graded,
                                template = state.frameTemplate,
                                metadata = state.activeExif,
                                photographerSignature = state.photographerSignature
                            )
                        } finally {
                            if (!graded.isRecycled) graded.recycle()
                        }
                    } else {
                        graded
                    }
                }
            }.getOrNull()

            val hist = rendered?.let { bmp ->
                withContext(Dispatchers.Default) { computeHistogramFromBitmap(bmp) }
            }
            _uiState.update { current ->
                current.previewBitmap?.let { old ->
                    if (old !== rendered && old !== current.originalPreviewBitmap && !old.isRecycled) old.recycle()
                }
                current.copy(
                    previewBitmap = rendered ?: current.previewBitmap,
                    previewHistogram = hist ?: current.previewHistogram,
                    isRenderingPreview = false
                )
            }
        }
    }

    private fun loadRecentCaptures() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val out = mutableListOf<Pair<Uri, Bitmap>>()
                    val proj = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME)
                    val sel = "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?"
                    val args = arrayOf("RETICLE%")
                    context.contentResolver.query(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        proj, sel, args,
                        "${MediaStore.Images.Media.DATE_ADDED} DESC"
                    )?.use { cursor ->
                        while (cursor.moveToNext() && out.size < 8) {
                            val id = cursor.getLong(0)
                            val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                            val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                runCatching { context.contentResolver.loadThumbnail(uri, Size(220, 220), null) }.getOrNull()
                            } else {
                                runCatching {
                                    context.contentResolver.openInputStream(uri)?.use { stream ->
                                        BitmapFactory.decodeStream(stream, null, BitmapFactory.Options().apply { inSampleSize = 6 })
                                    }
                                }.getOrNull()
                            }
                            if (bmp != null) out.add(uri to bmp)
                        }
                    }
                    out
                }.getOrDefault(emptyList())
            }
            _uiState.update { it.copy(recentCaptures = loaded) }
        }
    }

    private fun generateLutThumbnails(src: Bitmap) {
        lutThumbJob?.cancel()
        lutThumbJob = scope.launch(Dispatchers.Default) {
            val tiny = runCatching { Bitmap.createScaledBitmap(src, 88, 88, true) }.getOrNull() ?: return@launch
            try {
                val presetsSnapshot = _uiState.value.presets
                val generated = mutableMapOf<String, Bitmap>()
                for (preset in presetsSnapshot) {
                    val thumb = if (preset.id == BuiltInLuts.NONE.id) {
                        tiny.copy(Bitmap.Config.ARGB_8888, false)
                    } else {
                        val lut = runCatching { customLutStore.loadCubeLut(preset) }.getOrNull() ?: continue
                        runCatching {
                            offscreenLutProcessor.processBitmap(
                                source = tiny,
                                lut = lut,
                                params = LookParameters(lutIntensity = 0.9f),
                                timeSeed = 1f
                            )
                        }.getOrNull() ?: continue
                    }
                    generated[preset.id] = thumb
                }
                _uiState.update { old ->
                    old.lutThumbnails.values.forEach { if (!it.isRecycled) it.recycle() }
                    old.copy(lutThumbnails = generated)
                }
            } finally {
                if (!tiny.isRecycled) tiny.recycle()
            }
        }
    }

    private fun computeHistogramFromBitmap(bmp: Bitmap): HistogramData {
        val small = Bitmap.createScaledBitmap(bmp, 48, 36, false)
        val pixels = IntArray(48 * 36)
        small.getPixels(pixels, 0, 48, 0, 0, 48, 36)
        small.recycle()

        val luma = FloatArray(64)
        val red = FloatArray(64)
        val green = FloatArray(64)
        val blue = FloatArray(64)
        for (px in pixels) {
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            val y = (0.2126f * r + 0.7152f * g + 0.0722f * b)
            luma[((y / 255f) * 63f).toInt().coerceIn(0, 63)] += 1f
            red[((r / 255f) * 63f).toInt().coerceIn(0, 63)] += 1f
            green[((g / 255f) * 63f).toInt().coerceIn(0, 63)] += 1f
            blue[((b / 255f) * 63f).toInt().coerceIn(0, 63)] += 1f
        }
        fun norm(arr: FloatArray) {
            var m = 1f
            for (v in arr) if (v > m) m = v
            for (i in arr.indices) arr[i] = (arr[i] / m).coerceIn(0f, 1f)
        }
        norm(luma); norm(red); norm(green); norm(blue)
        return HistogramData(luma = luma, red = red, green = green, blue = blue)
    }

    /**
     * Supports JPEG, PNG, WebP, HEIC, and RAW DNG development (via ImageDecoder on API 28+ with
     * BitmapFactory fallback for older devices).
     */
    private fun decodeOrientedBitmap(uri: Uri, maxDimension: Int?): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    if (maxDimension != null) {
                        val longest = max(info.size.width, info.size.height)
                        if (longest > maxDimension) {
                            val scale = maxDimension.toFloat() / longest.toFloat()
                            decoder.setTargetSize(
                                (info.size.width * scale).roundToInt().coerceAtLeast(1),
                                (info.size.height * scale).roundToInt().coerceAtLeast(1)
                            )
                        }
                    }
                }
            }.getOrNull()
            if (decoded != null) return decoded
        }

        // Legacy / fallback decode path
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }
        val origW = boundsOpts.outWidth
        val origH = boundsOpts.outHeight
        if (origW <= 0 || origH <= 0) return null

        var sampleSize = 1
        if (maxDimension != null) {
            val longest = max(origW, origH)
            while (longest / (sampleSize * 2) >= maxDimension) sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val orientation = ExifMetadataReader.readOrientationFromUri(context, uri)
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        }
        val oriented = if (matrix.isIdentity) raw else {
            val rot = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
            raw.recycle()
            rot
        }
        return if (maxDimension != null) downscaleIfNeeded(oriented, maxDimension) else oriented
    }

    private fun downscaleIfNeeded(src: Bitmap, maxDim: Int): Bitmap {
        val longest = max(src.width, src.height)
        if (longest <= maxDim) return src
        val scale = maxDim.toFloat() / longest.toFloat()
        val scaled = Bitmap.createScaledBitmap(
            src,
            (src.width * scale).roundToInt().coerceAtLeast(1),
            (src.height * scale).roundToInt().coerceAtLeast(1),
            true
        )
        src.recycle()
        return scaled
    }

    fun dispose() {
        renderJob?.cancel()
        sourcePreviewBitmap?.let { if (!it.isRecycled) it.recycle() }
        _uiState.value.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
        scope.cancel()
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
