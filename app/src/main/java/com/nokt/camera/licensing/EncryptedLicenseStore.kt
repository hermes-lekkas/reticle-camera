package com.nokt.camera.licensing

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.licenseDataStore: DataStore<Preferences> by preferencesDataStore(name = "nokt_license")

interface LicenseStorage {
    suspend fun read(): LicenseRecord?
    suspend fun write(record: LicenseRecord)
    suspend fun clear()
}

/**
 * Encrypts the Polar.sh license record inside Jetpack DataStore using Google Tink AEAD
 * (AES256-GCM) backed by the Android Keystore hardware/TEE master key.
 */
class EncryptedLicenseStore(private val context: Context) : LicenseStorage {

    private val json = Json { ignoreUnknownKeys = true }
    private val payloadKey = stringPreferencesKey("encrypted_license_payload")
    private val associatedData = "com.nokt.camera.license.v1".toByteArray(Charsets.UTF_8)

    @Volatile
    private var cachedAead: Aead? = null

    private fun getAead(): Aead {
        cachedAead?.let { return it }
        synchronized(this) {
            cachedAead?.let { return it }
            AeadConfig.register()
            val handle = AndroidKeysetManager.Builder()
                .withSharedPref(context, KEYSET_NAME, PREF_FILE_NAME)
                .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                .withMasterKeyUri(MASTER_KEY_URI)
                .build()
                .keysetHandle
            val aead = handle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
            cachedAead = aead
            return aead
        }
    }

    override suspend fun read(): LicenseRecord? = withContext(Dispatchers.IO) {
        val prefs = context.licenseDataStore.data.first()
        val encoded = prefs[payloadKey] ?: return@withContext null
        runCatching {
            val ciphertext = Base64.decode(encoded, Base64.NO_WRAP)
            val plaintext = getAead().decrypt(ciphertext, associatedData)
            json.decodeFromString<LicenseRecord>(plaintext.toString(Charsets.UTF_8))
        }.getOrNull()
    }

    override suspend fun write(record: LicenseRecord) {
        withContext(Dispatchers.IO) {
            val plaintext = json.encodeToString(record).toByteArray(Charsets.UTF_8)
            val ciphertext = getAead().encrypt(plaintext, associatedData)
            val encoded = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
            context.licenseDataStore.edit { prefs ->
                prefs[payloadKey] = encoded
            }
        }
    }

    override suspend fun clear() {
        withContext(Dispatchers.IO) {
            context.licenseDataStore.edit { prefs ->
                prefs.remove(payloadKey)
            }
        }
    }

    companion object {
        private const val KEYSET_NAME = "nokt_license_aead_keyset"
        private const val PREF_FILE_NAME = "nokt_tink_keyset_prefs"
        private const val MASTER_KEY_URI = "android-keystore://nokt_license_master_key"
    }
}
