package com.nokt.camera.gl

import androidx.compose.ui.graphics.Color

data class CubeLut(
    val id: String,
    val title: String,
    val size: Int,
    val domainMin: FloatArray = floatArrayOf(0f, 0f, 0f),
    val domainMax: FloatArray = floatArrayOf(1f, 1f, 1f),
    val rgbaBytes: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CubeLut) return false
        return id == other.id && size == other.size && title == other.title
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + size
        return result
    }

    companion object {
        fun identity(): CubeLut {
            val size = 2
            val bytes = ByteArray(size * size * size * 4)
            var idx = 0
            for (b in 0 until size) {
                for (g in 0 until size) {
                    for (r in 0 until size) {
                        bytes[idx++] = (r * 255).toByte()
                        bytes[idx++] = (g * 255).toByte()
                        bytes[idx++] = (b * 255).toByte()
                        bytes[idx++] = 0xFF.toByte()
                    }
                }
            }
            return CubeLut(id = "none", title = "Natural", size = size, rgbaBytes = bytes)
        }
    }
}

enum class LutSource {
    NONE,
    BUILTIN_ASSET,
    CUSTOM_FILE
}

enum class LutCategory(val label: String) {
    ALL("ALL"),
    COLOR("COLOR"),
    MONO("MONO"),
    CINEMA("CINEMA")
}

data class LutPreset(
    val id: String,
    val name: String,
    val shortCode: String,
    val description: String,
    val category: LutCategory,
    val source: LutSource,
    val path: String,
    val isPro: Boolean,
    val swatchPrimary: Color,
    val swatchSecondary: Color
)

object BuiltInLuts {
    val NONE = LutPreset(
        id = "none",
        name = "Natural",
        shortCode = "RAW",
        description = "Unprocessed sensor color",
        category = LutCategory.COLOR,
        source = LutSource.NONE,
        path = "",
        isPro = false,
        swatchPrimary = Color(0xFF7A7A82),
        swatchSecondary = Color(0xFF2C2C30)
    )

    val ALL: List<LutPreset> = listOf(
        NONE,
        LutPreset(
            id = "nokt_authentic",
            name = "Authentic",
            shortCode = "R-01",
            description = "Deep shadow roll-off, classic rangefinder contrast",
            category = LutCategory.COLOR,
            source = LutSource.BUILTIN_ASSET,
            path = "luts/nokt_authentic.cube",
            isPro = false,
            swatchPrimary = Color(0xFF9C7B5E),
            swatchSecondary = Color(0xFF2B3540)
        ),
        LutPreset(
            id = "classic_chrome",
            name = "Chrome",
            shortCode = "C-01",
            description = "Documentary editorial negative with cool shadows",
            category = LutCategory.COLOR,
            source = LutSource.BUILTIN_ASSET,
            path = "luts/classic_chrome.cube",
            isPro = false,
            swatchPrimary = Color(0xFF7C8A94),
            swatchSecondary = Color(0xFF2B3138)
        ),
        LutPreset(
            id = "nokt_mono_hc",
            name = "Mono HC",
            shortCode = "M-01",
            description = "High-contrast silver-gelatin street monochrome",
            category = LutCategory.MONO,
            source = LutSource.BUILTIN_ASSET,
            path = "luts/nokt_mono_hc.cube",
            isPro = false,
            swatchPrimary = Color(0xFFE5E5EA),
            swatchSecondary = Color(0xFF141416)
        ),
        LutPreset(
            id = "portra_160",
            name = "Portrait 160",
            shortCode = "P-160",
            description = "Silky pastel portrait negative with airy shadows",
            category = LutCategory.COLOR,
            source = LutSource.BUILTIN_ASSET,
            path = "luts/portra_160.cube",
            isPro = true,
            swatchPrimary = Color(0xFFD8B49C),
            swatchSecondary = Color(0xFF564B44)
        ),
        LutPreset(
            id = "kodachrome_64",
            name = "Slide 64",
            shortCode = "K-64",
            description = "Archival positive slide film with rich reds & golds",
            category = LutCategory.COLOR,
            source = LutSource.BUILTIN_ASSET,
            path = "luts/kodachrome_64.cube",
            isPro = true,
            swatchPrimary = Color(0xFFC85A3F),
            swatchSecondary = Color(0xFF423428)
        ),
        LutPreset(
            id = "nokt_vibrant",
            name = "Vibrant",
            shortCode = "R-02",
            description = "Clean skin tones with crisp cobalt blues and reds",
            category = LutCategory.COLOR,
            source = LutSource.BUILTIN_ASSET,
            path = "luts/nokt_vibrant.cube",
            isPro = true,
            swatchPrimary = Color(0xFFD15442),
            swatchSecondary = Color(0xFF295E96)
        ),
        LutPreset(
            id = "vivid_travel",
            name = "Travel 100",
            shortCode = "V-100",
            description = "Fine-grain sunlit daylight negative film",
            category = LutCategory.COLOR,
            source = LutSource.BUILTIN_ASSET,
            path = "luts/vivid_travel.cube",
            isPro = true,
            swatchPrimary = Color(0xFF498E6C),
            swatchSecondary = Color(0xFFC99242)
        ),
        LutPreset(
            id = "amber_400",
            name = "Amber 400",
            shortCode = "A-400",
            description = "Golden-hour cinema grade with cool slate shadow split",
            category = LutCategory.CINEMA,
            source = LutSource.BUILTIN_ASSET,
            path = "luts/amber_400.cube",
            isPro = true,
            swatchPrimary = Color(0xFFD99B43),
            swatchSecondary = Color(0xFF335966)
        ),
        LutPreset(
            id = "nocturne",
            name = "Nocturne",
            shortCode = "N-800",
            description = "Tungsten night street amber and clean teal shadows",
            category = LutCategory.CINEMA,
            source = LutSource.BUILTIN_ASSET,
            path = "luts/nocturne.cube",
            isPro = true,
            swatchPrimary = Color(0xFFD97932),
            swatchSecondary = Color(0xFF175966)
        ),
        LutPreset(
            id = "emerald_cine",
            name = "Emerald",
            shortCode = "E-500",
            description = "Nocturnal cinema grade with lush emerald midtones",
            category = LutCategory.CINEMA,
            source = LutSource.BUILTIN_ASSET,
            path = "luts/emerald_cine.cube",
            isPro = true,
            swatchPrimary = Color(0xFF387A62),
            swatchSecondary = Color(0xFF1A2924)
        ),
        LutPreset(
            id = "nordic_cool",
            name = "Nordic",
            shortCode = "N-01",
            description = "Desaturated slate Scandinavian editorial look",
            category = LutCategory.CINEMA,
            source = LutSource.BUILTIN_ASSET,
            path = "luts/nordic_cool.cube",
            isPro = true,
            swatchPrimary = Color(0xFF6B8499),
            swatchSecondary = Color(0xFF28343F)
        ),
        LutPreset(
            id = "bleach_bypass",
            name = "Bleach",
            shortCode = "B-01",
            description = "Silver-retention cinema contrast with steely tone",
            category = LutCategory.CINEMA,
            source = LutSource.BUILTIN_ASSET,
            path = "luts/bleach_bypass.cube",
            isPro = true,
            swatchPrimary = Color(0xFF8C929A),
            swatchSecondary = Color(0xFF202226)
        ),
        LutPreset(
            id = "nokt_mono_soft",
            name = "Mono Soft",
            shortCode = "M-02",
            description = "Creamy matte selenium monochrome with lifted shadows",
            category = LutCategory.MONO,
            source = LutSource.BUILTIN_ASSET,
            path = "luts/nokt_mono_soft.cube",
            isPro = true,
            swatchPrimary = Color(0xFFA6A29A),
            swatchSecondary = Color(0xFF383632)
        ),
        LutPreset(
            id = "noir_infrared",
            name = "Mono Noir",
            shortCode = "M-03",
            description = "Red-filtered architectural black & white",
            category = LutCategory.MONO,
            source = LutSource.BUILTIN_ASSET,
            path = "luts/noir_infrared.cube",
            isPro = true,
            swatchPrimary = Color(0xFFFFFFFF),
            swatchSecondary = Color(0xFF0A0A0C)
        )
    )
}
