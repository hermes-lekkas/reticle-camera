package com.nokt.camera.storage

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.graphics.Color
import com.nokt.camera.gl.BuiltInLuts
import com.nokt.camera.gl.CubeLut
import com.nokt.camera.gl.CubeLutParser
import com.nokt.camera.gl.LutPreset
import com.nokt.camera.gl.LutSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class CustomLutStore(private val context: Context) {

    private val customDir: File = File(context.filesDir, "custom_luts").apply { mkdirs() }
    private val parsedCache = ConcurrentHashMap<String, CubeLut>()

    private val _presets = MutableStateFlow<List<LutPreset>>(BuiltInLuts.ALL)
    val presets: StateFlow<List<LutPreset>> = _presets.asStateFlow()

    init {
        refreshPresetList()
    }

    fun refreshPresetList() {
        val customPresets = customDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("cube", ignoreCase = true) }
            ?.sortedBy { it.name.lowercase() }
            ?.map { file ->
                val baseName = file.nameWithoutExtension
                val id = "custom_$baseName"
                val displayName = baseName.replace('_', ' ').replace('-', ' ')
                    .split(' ')
                    .filter { it.isNotBlank() }
                    .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } }
                    .ifBlank { "Custom LUT" }
                val code = displayName.filter { it.isLetterOrDigit() }.take(4).uppercase().ifEmpty { "CUST" }
                LutPreset(
                    id = id,
                    name = displayName,
                    shortCode = code,
                    description = "Imported .cube 3D LUT",
                    category = com.nokt.camera.gl.LutCategory.CINEMA,
                    source = LutSource.CUSTOM_FILE,
                    path = file.absolutePath,
                    isPro = true,
                    swatchPrimary = Color(0xFFD1D1D6),
                    swatchSecondary = Color(0xFF3A3A40)
                )
            }
            .orEmpty()

        _presets.value = BuiltInLuts.ALL + customPresets
    }

    suspend fun importFromUri(uri: Uri): Result<LutPreset> = withContext(Dispatchers.IO) {
        runCatching {
            val rawName = resolveDisplayName(uri) ?: "custom_${UUID.randomUUID().toString().take(6)}.cube"
            val sanitized = rawName
                .substringBeforeLast('.')
                .replace(Regex("[^A-Za-z0-9_-]"), "_")
                .take(36)
                .ifBlank { "custom_${System.currentTimeMillis() % 10000}" }

            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Unable to read selected .cube file.")

            // Validate syntax, LUT_3D_SIZE, domain bounds, and entry count before persisting
            val parsed = bytes.inputStream().use {
                CubeLutParser.parse(it, id = "custom_$sanitized", fallbackTitle = sanitized)
            }

            val destFile = File(customDir, "$sanitized.cube")
            destFile.writeBytes(bytes)
            parsedCache[parsed.id] = parsed
            refreshPresetList()

            _presets.value.firstOrNull { it.path == destFile.absolutePath }
                ?: error("Failed to register imported LUT")
        }
    }

    suspend fun deleteCustomLut(preset: LutPreset) = withContext(Dispatchers.IO) {
        if (preset.source != LutSource.CUSTOM_FILE) return@withContext
        File(preset.path).delete()
        parsedCache.remove(preset.id)
        refreshPresetList()
    }

    suspend fun loadCubeLut(preset: LutPreset): CubeLut = withContext(Dispatchers.IO) {
        if (preset.source == LutSource.NONE) return@withContext CubeLut.identity()
        parsedCache[preset.id]?.let { return@withContext it }

        val parsed = when (preset.source) {
            LutSource.BUILTIN_ASSET -> {
                context.assets.open(preset.path).use { stream ->
                    CubeLutParser.parse(stream, id = preset.id, fallbackTitle = preset.name)
                }
            }
            LutSource.CUSTOM_FILE -> {
                File(preset.path).inputStream().use { stream ->
                    CubeLutParser.parse(stream, id = preset.id, fallbackTitle = preset.name)
                }
            }
            LutSource.NONE -> CubeLut.identity()
        }
        parsedCache[preset.id] = parsed
        parsed
    }

    fun findPresetById(id: String): LutPreset =
        _presets.value.firstOrNull { it.id == id } ?: BuiltInLuts.NONE

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }
}
