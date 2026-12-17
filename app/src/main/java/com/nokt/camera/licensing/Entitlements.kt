package com.nokt.camera.licensing

data class Entitlements(
    val isPro: Boolean
) {
    val canUseAllLuts: Boolean get() = isPro
    val canImportCustomLuts: Boolean get() = isPro
    val canUseFocusPeaking: Boolean get() = isPro
    val canUseFalseColor: Boolean get() = isPro
    val canUseWaveformScope: Boolean get() = isPro
    val canCaptureRaw: Boolean get() = isPro
    val canUseLongExposure: Boolean get() = isPro
    val canUseRackFocus: Boolean get() = isPro
    val canUseAnamorphic: Boolean get() = isPro
    val canUseMemoryBanks: Boolean get() = isPro
    val canUseLogVideo: Boolean get() = isPro
    val canUseAllFrames: Boolean get() = isPro
    val canUseCustomSignature: Boolean get() = isPro
    val canBatchExport: Boolean get() = isPro

    companion object {
        val FREE = Entitlements(isPro = false)
        val PRO = Entitlements(isPro = true)
    }
}
