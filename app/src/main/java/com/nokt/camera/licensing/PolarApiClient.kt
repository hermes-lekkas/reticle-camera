package com.nokt.camera.licensing

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

sealed interface PolarApiResult<out T> {
    data class Success<T>(val data: T) : PolarApiResult<T>
    data class Rejected(val httpStatus: Int, val message: String) : PolarApiResult<Nothing>
    data class TransientError(val message: String) : PolarApiResult<Nothing>
}

interface PolarLicenseApi {
    suspend fun activate(
        key: String,
        organizationId: String,
        deviceLabel: String,
        appVersion: String
    ): PolarApiResult<PolarActivateResponse>

    suspend fun validate(
        key: String,
        organizationId: String,
        activationId: String,
        benefitId: String
    ): PolarApiResult<PolarValidateResponse>

    suspend fun deactivate(
        key: String,
        organizationId: String,
        activationId: String
    ): PolarApiResult<Unit>
}

/**
 * Public unauthenticated Polar.sh Customer Portal client.
 * Never embeds or sends an organization access token.
 */
class PolarApiClient(
    private val baseUrl: String,
    engine: HttpClientEngine = OkHttp.create()
) : PolarLicenseApi {

    private val jsonConfig = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val httpClient = HttpClient(engine) {
        install(ContentNegotiation) {
            json(jsonConfig)
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 15_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 15_000
        }
        expectSuccess = false
    }

    private val normalizedBase = baseUrl.trimEnd('/')

    override suspend fun activate(
        key: String,
        organizationId: String,
        deviceLabel: String,
        appVersion: String
    ): PolarApiResult<PolarActivateResponse> {
        return try {
            val response = httpClient.post("$normalizedBase/v1/customer-portal/license-keys/activate") {
                contentType(ContentType.Application.Json)
                setBody(
                    PolarActivateRequest(
                        key = key.trim(),
                        organizationId = organizationId.trim(),
                        label = deviceLabel,
                        meta = mapOf("app_version" to appVersion)
                    )
                )
            }
            when (response.status) {
                HttpStatusCode.OK, HttpStatusCode.Created -> {
                    PolarApiResult.Success(response.body<PolarActivateResponse>())
                }
                HttpStatusCode.Forbidden -> {
                    PolarApiResult.Rejected(403, "Activation limit reached or key revoked.")
                }
                HttpStatusCode.NotFound -> {
                    PolarApiResult.Rejected(404, "License key not found.")
                }
                HttpStatusCode.UnprocessableEntity, HttpStatusCode.BadRequest -> {
                    PolarApiResult.Rejected(response.status.value, "Invalid license key or organization configuration.")
                }
                else -> {
                    PolarApiResult.TransientError("Polar service temporarily unavailable (HTTP ${response.status.value}).")
                }
            }
        } catch (t: Throwable) {
            PolarApiResult.TransientError("Network error while reaching Polar.sh: ${t.message ?: "offline"}")
        }
    }

    override suspend fun validate(
        key: String,
        organizationId: String,
        activationId: String,
        benefitId: String
    ): PolarApiResult<PolarValidateResponse> {
        return try {
            val response = httpClient.post("$normalizedBase/v1/customer-portal/license-keys/validate") {
                contentType(ContentType.Application.Json)
                setBody(
                    PolarValidateRequest(
                        key = key.trim(),
                        organizationId = organizationId.trim(),
                        activationId = activationId.trim(),
                        benefitId = benefitId.trim().takeIf { it.isNotEmpty() }
                    )
                )
            }
            when (response.status) {
                HttpStatusCode.OK, HttpStatusCode.Created -> {
                    PolarApiResult.Success(response.body<PolarValidateResponse>())
                }
                HttpStatusCode.Forbidden -> {
                    PolarApiResult.Rejected(403, "Activation limit reached or key revoked.")
                }
                HttpStatusCode.NotFound -> {
                    PolarApiResult.Rejected(404, "License key not found.")
                }
                else -> {
                    PolarApiResult.TransientError("Validation service unavailable (HTTP ${response.status.value}).")
                }
            }
        } catch (t: Throwable) {
            PolarApiResult.TransientError("Offline during silent validation: ${t.message ?: "no network"}")
        }
    }

    override suspend fun deactivate(
        key: String,
        organizationId: String,
        activationId: String
    ): PolarApiResult<Unit> {
        return try {
            val response = httpClient.post("$normalizedBase/v1/customer-portal/license-keys/deactivate") {
                contentType(ContentType.Application.Json)
                setBody(
                    PolarDeactivateRequest(
                        key = key.trim(),
                        organizationId = organizationId.trim(),
                        activationId = activationId.trim()
                    )
                )
            }
            when (response.status) {
                HttpStatusCode.OK, HttpStatusCode.NoContent, HttpStatusCode.Accepted -> {
                    PolarApiResult.Success(Unit)
                }
                HttpStatusCode.Forbidden -> {
                    PolarApiResult.Rejected(403, "License key is already revoked.")
                }
                HttpStatusCode.NotFound -> {
                    PolarApiResult.Rejected(404, "Activation not found on Polar.sh.")
                }
                else -> {
                    PolarApiResult.TransientError("Deactivation failed (HTTP ${response.status.value}).")
                }
            }
        } catch (t: Throwable) {
            PolarApiResult.TransientError("Network error during deactivation: ${t.message ?: "offline"}")
        }
    }
}
