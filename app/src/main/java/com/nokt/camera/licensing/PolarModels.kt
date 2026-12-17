package com.nokt.camera.licensing

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class PolarActivateRequest(
    val key: String,
    @SerialName("organization_id")
    val organizationId: String,
    val label: String,
    val meta: Map<String, String> = emptyMap()
)

@Serializable
data class PolarLicenseKeySummary(
    val id: String = "",
    val status: String = "granted",
    @SerialName("display_key")
    val displayKey: String? = null
)

@Serializable
data class PolarActivateResponse(
    val id: String,
    @SerialName("license_key")
    val licenseKey: PolarLicenseKeySummary
)

@Serializable
data class PolarValidateRequest(
    val key: String,
    @SerialName("organization_id")
    val organizationId: String,
    @SerialName("activation_id")
    val activationId: String,
    @SerialName("benefit_id")
    val benefitId: String? = null
)

@Serializable
data class PolarValidateResponse(
    val id: String = "",
    val status: String = "granted"
)

@Serializable
data class PolarDeactivateRequest(
    val key: String,
    @SerialName("organization_id")
    val organizationId: String,
    @SerialName("activation_id")
    val activationId: String
)

@Serializable
data class LicenseRecord(
    val licenseKey: String,
    val activationId: String,
    val lastValidatedEpochMs: Long,
    val isPro: Boolean
)
