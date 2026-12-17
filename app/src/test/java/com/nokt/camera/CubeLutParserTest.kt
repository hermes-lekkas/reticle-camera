package com.nokt.camera

import com.nokt.camera.gl.CubeLutParseException
import com.nokt.camera.gl.CubeLutParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CubeLutParserTest {

    @Test
    fun parsesValid2x2x2WithCrlfCommentsAndDomain() {
        val cube = """
            # Test 3D LUT with CRLF
            TITLE "Rangefinder Test"
            DOMAIN_MIN 0.05 0.05 0.05
            DOMAIN_MAX 0.95 0.95 0.95
            LUT_3D_SIZE 2

            0.0 0.0 0.0
            1.0 0.0 0.0
            0.0 1.0 0.0
            1.0 1.0 0.0
            0.0 0.0 1.0
            1.0 0.0 1.0
            0.0 1.0 1.0
            1.0 1.0 1.0
        """.trimIndent().replace("\n", "\r\n")

        val lut = CubeLutParser.parseText(cube, id = "test_2")
        assertEquals("Rangefinder Test", lut.title)
        assertEquals(2, lut.size)
        assertEquals(0.05f, lut.domainMin[0], 1e-5f)
        assertEquals(0.95f, lut.domainMax[2], 1e-5f)
        // 8 voxels * 4 RGBA bytes
        assertEquals(32, lut.rgbaBytes.size)
        // First voxel: black with alpha 255
        assertEquals(0, lut.rgbaBytes[0].toInt() and 0xFF)
        assertEquals(0, lut.rgbaBytes[1].toInt() and 0xFF)
        assertEquals(0, lut.rgbaBytes[2].toInt() and 0xFF)
        assertEquals(255, lut.rgbaBytes[3].toInt() and 0xFF)
        // Last voxel: white with alpha 255
        assertEquals(255, lut.rgbaBytes[28].toInt() and 0xFF)
        assertEquals(255, lut.rgbaBytes[29].toInt() and 0xFF)
        assertEquals(255, lut.rgbaBytes[30].toInt() and 0xFF)
        assertEquals(255, lut.rgbaBytes[31].toInt() and 0xFF)
    }

    @Test(expected = CubeLutParseException::class)
    fun rejects1DLut() {
        val bad = """
            LUT_1D_SIZE 16
            0.0 0.0 0.0
        """.trimIndent()
        CubeLutParser.parseText(bad)
    }

    @Test(expected = CubeLutParseException::class)
    fun rejectsTruncatedTable() {
        val bad = """
            LUT_3D_SIZE 2
            0.0 0.0 0.0
            1.0 1.0 1.0
        """.trimIndent()
        CubeLutParser.parseText(bad)
    }

    @Test(expected = CubeLutParseException::class)
    fun rejectsInvalidDomainBounds() {
        val bad = """
            LUT_3D_SIZE 2
            DOMAIN_MIN 1.0 0.0 0.0
            DOMAIN_MAX 0.5 1.0 1.0
            0.0 0.0 0.0
            1.0 0.0 0.0
            0.0 1.0 0.0
            1.0 1.0 0.0
            0.0 0.0 1.0
            1.0 0.0 1.0
            0.0 1.0 1.0
            1.0 1.0 1.0
        """.trimIndent()
        CubeLutParser.parseText(bad)
    }

    @Test
    fun allBuiltInCubeAssetsParseCleanlyAndAreNonIdentity() {
        val assetsDir = File("src/main/assets/luts")
        assertTrue("Expected assets/luts directory at ${assetsDir.absolutePath}", assetsDir.isDirectory)

        val expectedFiles = listOf(
            "nokt_authentic.cube",
            "nokt_mono_hc.cube",
            "classic_chrome.cube",
            "nokt_vibrant.cube",
            "nokt_mono_soft.cube",
            "amber_400.cube",
            "nordic_cool.cube",
            "vivid_travel.cube",
            "nocturne.cube",
            "portra_160.cube",
            "kodachrome_64.cube",
            "emerald_cine.cube",
            "bleach_bypass.cube",
            "noir_infrared.cube"
        )

        val signatures = mutableSetOf<Int>()
        for (name in expectedFiles) {
            val file = File(assetsDir, name)
            assertTrue("Missing built-in LUT: $name", file.exists())
            val lut = file.inputStream().use { CubeLutParser.parse(it, id = name) }
            assertEquals("Expected 17x17x17 LUT for $name", 17, lut.size)
            assertEquals(17 * 17 * 17 * 4, lut.rgbaBytes.size)
            signatures.add(lut.rgbaBytes.contentHashCode())
        }
        // Verify all 14 LUTs are genuinely distinct
        assertEquals(14, signatures.size)
    }
}
