package com.nokt.camera.licensing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface LicenseActionOutcome {
    data class Success(val message: String) : LicenseActionOutcome
    data class Error(val message: String) : LicenseActionOutcome
}

data class PolarConfig(
    val organizationId: String,
    val benefitId: String,
    val checkoutUrl: String,
    val deviceLabel: String,
    val appVersion: String
)

/**
 * Offline-first Polar.sh license repository:
 * - Activates keys via public Customer Portal endpoint.
 * - Silently re-validates at most once every 14 days when online.
 * - Never revokes a paying user while offline or during 5xx server outages; only revokes locally
 *   when Polar explicitly returns 403/404 or status != "granted".
 */
class LicenseRepository(
    private val api: PolarLicenseApi,
    private val storage: LicenseStorage,
    private val config: PolarConfig,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val _licenseRecord = MutableStateFlow<LicenseRecord?>(null)
    val licenseRecord: StateFlow<LicenseRecord?> = _licenseRecord.asStateFlow()

    private val _entitlements = MutableStateFlow(Entitlements.FREE)
    val entitlements: StateFlow<Entitlements> = _entitlements.asStateFlow()

    suspend fun initialize() {
        val stored = storage.read()
        _licenseRecord.value = stored
        _entitlements.value = if (stored?.isPro == true) Entitlements.PRO else Entitlements.FREE
    }

    suspend fun activate(rawKey: String): LicenseActionOutcome {
        val key = rawKey.trim()
        if (key.isEmpty()) {
            return LicenseActionOutcome.Error("Please enter your Polar.sh license key.")
        }
        if (config.organizationId.isBlank()) {
            return LicenseActionOutcome.Error(
                "Polar.sh organization ID is not configured in this build (set polar.org.id in local.properties)."
            )
        }

        return when (
            val result = api.activate(
                key = key,
                organizationId = config.organizationId,
                deviceLabel = config.deviceLabel,
                appVersion = config.appVersion
            )
        ) {
            is PolarApiResult.Success -> {
                val status = result.data.licenseKey.status.lowercase()
                if (status != "granted") {
                    LicenseActionOutcome.Error("License key status is '$status' and cannot be activated.")
                } else {
                    val record = LicenseRecord(
                        licenseKey = key,
                        activationId = result.data.id,
                        lastValidatedEpochMs = clockMs(),
                        isPro = true
                    )
                    storage.write(record)
                    _licenseRecord.value = record
                    _entitlements.value = Entitlements.PRO
                    LicenseActionOutcome.Success("Reticle Pro unlocked on this device.")
                }
            }
            is PolarApiResult.Rejected -> LicenseActionOutcome.Error(result.message)
            is PolarApiResult.TransientError -> LicenseActionOutcome.Error(result.message)
        }
    }

    /**
     * Performs a silent background check at most once every 14 days.
     * Offline-first: transient/network errors leave Pro unlocked indefinitely.
     */
    suspend fun validateIfDue(): Boolean {
        val current = _licenseRecord.value ?: storage.read() ?: return false
        if (!current.isPro) return false
        if (config.organizationId.isBlank()) return false

        val now = clockMs()
        if (now - current.lastValidatedEpochMs < VALIDATION_INTERVAL_MS) {
            return false
        }

        when (
            val result = api.validate(
                key = current.licenseKey,
                organizationId = config.organizationId,
                activationId = current.activationId,
                benefitId = config.benefitId
            )
        ) {
            is PolarApiResult.Success -> {
                if (result.data.status.equals("granted", ignoreCase = true)) {
                    val refreshed = current.copy(lastValidatedEpochMs = now, isPro = true)
                    storage.write(refreshed)
                    _licenseRecord.value = refreshed
                    _entitlements.value = Entitlements.PRO
                } else {
                    revokeLocally()
                }
                return true
            }
            is PolarApiResult.Rejected -> {
                // Polar explicitly returned 403 or 404 -> revoke local entitlement
                revokeLocally()
                return true
            }
            is PolarApiResult.TransientError -> {
                // Offline or 5xx outage -> keep Pro unlocked indefinitely
                return false
            }
        }
    }

    suspend fun deactivate(): LicenseActionOutcome {
        val current = _licenseRecord.value ?: storage.read()
            ?: return LicenseActionOutcome.Error("No active license found on this device.")

        if (config.organizationId.isBlank()) {
            revokeLocally()
            return LicenseActionOutcome.Success("Local license cleared.")
        }

        return when (
            val result = api.deactivate(
                key = current.licenseKey,
                organizationId = config.organizationId,
                activationId = current.activationId
            )
        ) {
            is PolarApiResult.Success -> {
                revokeLocally()
                LicenseActionOutcome.Success("Device deactivated. Activation slot released on Polar.sh.")
            }
            is PolarApiResult.Rejected -> {
                // Already revoked or not found remotely -> clear local state cleanly
                revokeLocally()
                LicenseActionOutcome.Success("Local license deactivated.")
            }
            is PolarApiResult.TransientError -> {
                LicenseActionOutcome.Error(
                    "Could not reach Polar.sh to free your activation slot. Connect to the internet and retry."
                )
            }
        }
    }

    private suspend fun revokeLocally() {
        storage.clear()
        _licenseRecord.value = null
        _entitlements.value = Entitlements.FREE
    }

    companion object {
        const val VALIDATION_INTERVAL_MS: Long = 14L * 24L * 60L * 60L * 1000L
    }
}
