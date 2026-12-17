package com.nokt.camera.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.memoryBankDataStore: DataStore<Preferences> by preferencesDataStore(name = "reticle_memory_banks")

@Serializable
data class CameraMemoryBank(
    val slot: Int, // 1 = C1, 2 = C2, 3 = C3
    val label: String,
    val lutId: String,
    val lutIntensity: Float,
    val grainAmount: Float,
    val halationAmount: Float,
    val vignetteAmount: Float,
    val captureAspectRatioName: String,
    val photoQualityTierName: String,
    val autoFrame: Boolean,
    val frameTemplateName: String,
    val evSteps: Int = 0,
    val manualIso: Int? = null,
    val manualShutterNs: Long? = null,
    val manualWbKelvin: Int? = null,
    val anamorphicName: String = "OFF"
)

class MemoryBankStore(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }

    private fun keyForSlot(slot: Int) = stringPreferencesKey("bank_c$slot")

    val banksFlow: Flow<Map<Int, CameraMemoryBank>> = context.memoryBankDataStore.data.map { prefs ->
        buildMap {
            for (slot in 1..3) {
                val raw = prefs[keyForSlot(slot)] ?: continue
                runCatching { json.decodeFromString<CameraMemoryBank>(raw) }
                    .onSuccess { put(slot, it) }
            }
        }
    }

    suspend fun saveBank(bank: CameraMemoryBank) {
        val encoded = json.encodeToString(bank)
        context.memoryBankDataStore.edit { it[keyForSlot(bank.slot)] = encoded }
    }

    suspend fun clearBank(slot: Int) {
        context.memoryBankDataStore.edit { it.remove(keyForSlot(slot)) }
    }
}
