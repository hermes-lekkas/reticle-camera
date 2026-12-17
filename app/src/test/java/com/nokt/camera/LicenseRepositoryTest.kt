package com.nokt.camera

import com.nokt.camera.licensing.LicenseActionOutcome
import com.nokt.camera.licensing.LicenseRecord
import com.nokt.camera.licensing.LicenseRepository
import com.nokt.camera.licensing.LicenseStorage
import com.nokt.camera.licensing.PolarActivateResponse
import com.nokt.camera.licensing.PolarApiResult
import com.nokt.camera.licensing.PolarConfig
import com.nokt.camera.licensing.PolarLicenseApi
import com.nokt.camera.licensing.PolarLicenseKeySummary
import com.nokt.camera.licensing.PolarValidateResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseRepositoryTest {

    private class InMemoryLicenseStorage : LicenseStorage {
        var record: LicenseRecord? = null
        override suspend fun read(): LicenseRecord? = record
        override suspend fun write(record: LicenseRecord) {
            this.record = record
        }
        override suspend fun clear() {
            record = null
        }
    }

    private class FakePolarApi : PolarLicenseApi {
        var activateResult: PolarApiResult<PolarActivateResponse> = PolarApiResult.Success(
            PolarActivateResponse("act_1", PolarLicenseKeySummary("lk_1", "granted"))
        )
        var validateResult: PolarApiResult<PolarValidateResponse> = PolarApiResult.Success(
            PolarValidateResponse("lk_1", "granted")
        )
        var deactivateResult: PolarApiResult<Unit> = PolarApiResult.Success(Unit)
        var validateCalls = 0

        override suspend fun activate(
            key: String,
            organizationId: String,
            deviceLabel: String,
            appVersion: String
        ) = activateResult

        override suspend fun validate(
            key: String,
            organizationId: String,
            activationId: String,
            benefitId: String
        ): PolarApiResult<PolarValidateResponse> {
            validateCalls++
            return validateResult
        }

        override suspend fun deactivate(
            key: String,
            organizationId: String,
            activationId: String
        ) = deactivateResult
    }

    private val testConfig = PolarConfig(
        organizationId = "org_test",
        benefitId = "ben_test",
        checkoutUrl = "https://buy.polar.sh/test",
        deviceLabel = "OPPO Reno 10 5G",
        appVersion = "1.0.0"
    )

    @Test
    fun activateUnlocksAllProEntitlementsAndPersistsRecord() = runTest {
        val storage = InMemoryLicenseStorage()
        val api = FakePolarApi()
        var now = 1_000_000L
        val repo = LicenseRepository(api, storage, testConfig, clockMs = { now })

        val outcome = repo.activate("NOKT-PRO-KEY")
        assertTrue(outcome is LicenseActionOutcome.Success)
        assertTrue(repo.entitlements.value.isPro)
        assertTrue(repo.entitlements.value.canUseAllLuts)
        assertTrue(repo.entitlements.value.canCaptureRaw)
        assertTrue(repo.entitlements.value.canUseLongExposure)
        assertTrue(repo.entitlements.value.canUseRackFocus)
        assertTrue(repo.entitlements.value.canUseAnamorphic)
        assertTrue(repo.entitlements.value.canUseMemoryBanks)
        assertTrue(repo.entitlements.value.canUseLogVideo)
        assertTrue(repo.entitlements.value.canUseWaveformScope)
        assertTrue(repo.entitlements.value.canBatchExport)
        assertEquals("act_1", storage.record?.activationId)
    }

    @Test
    fun validateSkipsBefore14DaysAndStaysUnlockedOfflineAfter14Days() = runTest {
        val storage = InMemoryLicenseStorage()
        val api = FakePolarApi()
        var now = 10_000L
        val repo = LicenseRepository(api, storage, testConfig, clockMs = { now })

        repo.activate("NOKT-PRO-KEY")

        // Day 7 -> should NOT hit network
        now += 7L * 24L * 60L * 60L * 1000L
        assertFalse(repo.validateIfDue())
        assertEquals(0, api.validateCalls)
        assertTrue(repo.entitlements.value.isPro)

        // Day 15 while offline / 5xx outage -> must stay unlocked indefinitely
        now += 8L * 24L * 60L * 60L * 1000L
        api.validateResult = PolarApiResult.TransientError("Offline")
        assertFalse(repo.validateIfDue())
        assertEquals(1, api.validateCalls)
        assertTrue("Offline-first rule: must keep Pro unlocked on transient error", repo.entitlements.value.isPro)
    }

    @Test
    fun validateRevokesLocallyOnlyOnExplicitRejectionOrRevokedStatus() = runTest {
        val storage = InMemoryLicenseStorage()
        val api = FakePolarApi()
        var now = 10_000L
        val repo = LicenseRepository(api, storage, testConfig, clockMs = { now })

        repo.activate("NOKT-PRO-KEY")

        now += LicenseRepository.VALIDATION_INTERVAL_MS + 1000L
        api.validateResult = PolarApiResult.Rejected(403, "Revoked")

        assertTrue(repo.validateIfDue())
        assertFalse(repo.entitlements.value.isPro)
        assertNull(storage.record)
    }

    @Test
    fun deactivateClearsLocalProState() = runTest {
        val storage = InMemoryLicenseStorage()
        val api = FakePolarApi()
        val repo = LicenseRepository(api, storage, testConfig)

        repo.activate("NOKT-PRO-KEY")
        assertTrue(repo.entitlements.value.isPro)

        val outcome = repo.deactivate()
        assertTrue(outcome is LicenseActionOutcome.Success)
        assertFalse(repo.entitlements.value.isPro)
        assertNull(storage.record)
    }
}
