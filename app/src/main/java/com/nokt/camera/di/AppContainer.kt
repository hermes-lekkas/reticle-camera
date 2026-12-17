package com.nokt.camera.di

import android.content.Context
import android.os.Build
import com.nokt.camera.BuildConfig
import com.nokt.camera.camera.CameraDiagnostics
import com.nokt.camera.camera.LensRepository
import com.nokt.camera.camera.QrFrameScanner
import com.nokt.camera.gl.ComputationalPhotoEngine
import com.nokt.camera.gl.OffscreenLutProcessor
import com.nokt.camera.gl.PortraitBokehProcessor
import com.nokt.camera.gl.VideoLutTranscoder
import com.nokt.camera.licensing.EncryptedLicenseStore
import com.nokt.camera.licensing.LicenseRepository
import com.nokt.camera.licensing.PolarApiClient
import com.nokt.camera.licensing.PolarConfig
import com.nokt.camera.storage.CustomLutStore
import com.nokt.camera.storage.FilmRecipeStore
import com.nokt.camera.storage.MediaStoreSaver
import com.nokt.camera.storage.MemoryBankStore
import com.nokt.camera.storage.SettingsStore
import com.nokt.camera.ui.lab.LabViewModel
import com.nokt.camera.ui.viewfinder.ViewfinderViewModel

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val settingsStore = SettingsStore(appContext)
    val customLutStore = CustomLutStore(appContext)
    val filmRecipeStore = FilmRecipeStore(appContext)
    val memoryBankStore = MemoryBankStore(appContext)
    val mediaStoreSaver = MediaStoreSaver(appContext)
    val lensRepository = LensRepository(appContext)
    val cameraDiagnostics = CameraDiagnostics(appContext)
    val offscreenLutProcessor = OffscreenLutProcessor()
    val computationalPhotoEngine = ComputationalPhotoEngine()
    val portraitBokehProcessor = PortraitBokehProcessor()
    val qrFrameScanner = QrFrameScanner()
    val videoLutTranscoder = VideoLutTranscoder(appContext)

    val polarApiClient = PolarApiClient(
        baseUrl = BuildConfig.POLAR_API_BASE_URL
    )

    val encryptedLicenseStore = EncryptedLicenseStore(appContext)

    val licenseRepository = LicenseRepository(
        api = polarApiClient,
        storage = encryptedLicenseStore,
        config = PolarConfig(
            organizationId = BuildConfig.POLAR_ORG_ID,
            benefitId = BuildConfig.POLAR_BENEFIT_ID,
            checkoutUrl = BuildConfig.POLAR_CHECKOUT_URL,
            deviceLabel = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})",
            appVersion = BuildConfig.VERSION_NAME
        )
    )

    fun createViewfinderViewModel(): ViewfinderViewModel = ViewfinderViewModel(
        context = appContext,
        lensRepository = lensRepository,
        cameraDiagnostics = cameraDiagnostics,
        customLutStore = customLutStore,
        filmRecipeStore = filmRecipeStore,
        memoryBankStore = memoryBankStore,
        settingsStore = settingsStore,
        licenseRepository = licenseRepository,
        offscreenLutProcessor = offscreenLutProcessor,
        computationalPhotoEngine = computationalPhotoEngine,
        portraitBokehProcessor = portraitBokehProcessor,
        qrFrameScanner = qrFrameScanner,
        mediaStoreSaver = mediaStoreSaver
    )

    fun createLabViewModel(): LabViewModel = LabViewModel(
        context = appContext,
        customLutStore = customLutStore,
        filmRecipeStore = filmRecipeStore,
        settingsStore = settingsStore,
        licenseRepository = licenseRepository,
        offscreenLutProcessor = offscreenLutProcessor,
        videoLutTranscoder = videoLutTranscoder,
        mediaStoreSaver = mediaStoreSaver
    )
}
