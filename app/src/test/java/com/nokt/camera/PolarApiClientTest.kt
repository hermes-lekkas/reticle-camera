package com.nokt.camera

import com.nokt.camera.licensing.PolarApiClient
import com.nokt.camera.licensing.PolarApiResult
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PolarApiClientTest {

    @Test
    fun activateSucceedsWithoutAuthHeaderAndParsesActivationId() = runTest {
        var capturedAuthHeader: String? = "UNSET"
        var capturedPath = ""

        val mockEngine = MockEngine { request ->
            capturedAuthHeader = request.headers[HttpHeaders.Authorization]
            capturedPath = request.url.encodedPath
            respond(
                content = """
                    {
                      "id": "act_987654",
                      "license_key": {
                        "id": "lk_123",
                        "status": "granted",
                        "display_key": "NOKT-****-9999"
                      }
                    }
                """.trimIndent(),
                status = HttpStatusCode.Created,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }

        val client = PolarApiClient(baseUrl = "https://sandbox-api.polar.sh", engine = mockEngine)
        val result = client.activate(
            key = "NOKT-TEST-1234",
            organizationId = "org_abc",
            deviceLabel = "OPPO CPH2525 (Android 15)",
            appVersion = "1.0.0"
        )

        assertNull("Public Polar endpoint must NEVER send Authorization header", capturedAuthHeader)
        assertEquals("/v1/customer-portal/license-keys/activate", capturedPath)
        assertTrue(result is PolarApiResult.Success)
        val data = (result as PolarApiResult.Success).data
        assertEquals("act_987654", data.id)
        assertEquals("granted", data.licenseKey.status)
    }

    @Test
    fun activateMaps403And404ToClearRejectedMessages() = runTest {
        val engine403 = MockEngine {
            respond(
                content = """{"detail":"Activation limit reached"}""",
                status = HttpStatusCode.Forbidden,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val res403 = PolarApiClient("https://api.polar.sh", engine403)
            .activate("KEY", "ORG", "Device", "1.0.0")
        assertTrue(res403 is PolarApiResult.Rejected)
        assertEquals(403, (res403 as PolarApiResult.Rejected).httpStatus)
        assertTrue(res403.message.contains("Activation limit", ignoreCase = true))

        val engine404 = MockEngine {
            respond(
                content = """{"detail":"Not found"}""",
                status = HttpStatusCode.NotFound,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val res404 = PolarApiClient("https://api.polar.sh", engine404)
            .activate("KEY", "ORG", "Device", "1.0.0")
        assertTrue(res404 is PolarApiResult.Rejected)
        assertEquals(404, (res404 as PolarApiResult.Rejected).httpStatus)
        assertTrue(res404.message.contains("not found", ignoreCase = true))
    }

    @Test
    fun validateMaps503ToTransientErrorForOfflineFirstSafety() = runTest {
        val engine503 = MockEngine {
            respond(
                content = "Service Unavailable",
                status = HttpStatusCode.ServiceUnavailable
            )
        }
        val res = PolarApiClient("https://api.polar.sh", engine503)
            .validate("KEY", "ORG", "act_1", "ben_1")
        assertTrue(res is PolarApiResult.TransientError)
    }

    @Test
    fun deactivateHandles204NoContent() = runTest {
        val engine204 = MockEngine {
            respond(content = "", status = HttpStatusCode.NoContent)
        }
        val res = PolarApiClient("https://api.polar.sh", engine204)
            .deactivate("KEY", "ORG", "act_1")
        assertTrue(res is PolarApiResult.Success)
    }
}
