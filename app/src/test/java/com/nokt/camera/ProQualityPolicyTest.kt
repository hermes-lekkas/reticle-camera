package com.nokt.camera

import com.nokt.camera.camera.JpegQualityPreset
import com.nokt.camera.camera.NightStackDepth
import com.nokt.camera.camera.PristineCapturePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v2.0 Pro-Grade Image Quality Engine — unit tests for the pure decision logic
 * (pristine pipeline eligibility, quality presets, night stack depth).
 */
class ProQualityPolicyTest {

    private fun inputs(
        pristineEnabled: Boolean = true,
        hasLut: Boolean = false,
        grainAmount: Float = 0f,
        halationAmount: Float = 0f,
        applyBokeh: Boolean = false,
        anamorphicFactor: Float = 1.0f,
        aspectIsNative: Boolean = true,
        frameTemplateEnabled: Boolean = false,
        needsMirror: Boolean = false,
        stripExif: Boolean = false
    ) = PristineCapturePolicy.Inputs(
        pristineEnabled = pristineEnabled,
        hasLut = hasLut,
        grainAmount = grainAmount,
        halationAmount = halationAmount,
        applyBokeh = applyBokeh,
        anamorphicFactor = anamorphicFactor,
        aspectIsNative = aspectIsNative,
        frameTemplateEnabled = frameTemplateEnabled,
        needsMirror = needsMirror,
        stripExif = stripExif
    )

    @Test
    fun `pristine saves untouched when no look or effect is active`() {
        assertTrue(PristineCapturePolicy.shouldSaveUntouched(inputs()))
    }

    @Test
    fun `pristine disabled by user never bypasses processing`() {
        assertFalse(PristineCapturePolicy.shouldSaveUntouched(inputs(pristineEnabled = false)))
    }

    @Test
    fun `active lut forces the processing pipeline`() {
        assertFalse(PristineCapturePolicy.shouldSaveUntouched(inputs(hasLut = true)))
    }

    @Test
    fun `grain forces the processing pipeline`() {
        assertFalse(PristineCapturePolicy.shouldSaveUntouched(inputs(grainAmount = 0.35f)))
    }

    @Test
    fun `halation forces the processing pipeline`() {
        assertFalse(PristineCapturePolicy.shouldSaveUntouched(inputs(halationAmount = 0.2f)))
    }

    @Test
    fun `portrait bokeh forces the processing pipeline`() {
        assertFalse(PristineCapturePolicy.shouldSaveUntouched(inputs(applyBokeh = true)))
    }

    @Test
    fun `anamorphic desqueeze forces the processing pipeline`() {
        assertFalse(PristineCapturePolicy.shouldSaveUntouched(inputs(anamorphicFactor = 1.55f)))
    }

    @Test
    fun `non-native aspect crop forces the processing pipeline`() {
        assertFalse(PristineCapturePolicy.shouldSaveUntouched(inputs(aspectIsNative = false)))
    }

    @Test
    fun `optical frame template forces the processing pipeline`() {
        assertFalse(PristineCapturePolicy.shouldSaveUntouched(inputs(frameTemplateEnabled = true)))
    }

    @Test
    fun `front mirror requires pixel work`() {
        assertFalse(PristineCapturePolicy.shouldSaveUntouched(inputs(needsMirror = true)))
    }

    @Test
    fun `strip exif requires a metadata rewrite`() {
        assertFalse(PristineCapturePolicy.shouldSaveUntouched(inputs(stripExif = true)))
    }

    @Test
    fun `tiny sub-threshold effect values still qualify as pristine`() {
        assertTrue(
            PristineCapturePolicy.shouldSaveUntouched(
                inputs(grainAmount = 0.0005f, halationAmount = 0.0005f, anamorphicFactor = 1.0005f)
            )
        )
    }

    @Test
    fun `jpeg quality presets cover standard high and archival`() {
        assertEquals(92, JpegQualityPreset.STANDARD.quality)
        assertEquals(96, JpegQualityPreset.HIGH.quality)
        assertEquals(100, JpegQualityPreset.MAX.quality)
    }

    @Test
    fun `night stack depths expose frame counts`() {
        assertEquals(6, NightStackDepth.STANDARD.frames)
        assertEquals(8, NightStackDepth.DEEP.frames)
    }

    @Test
    fun `night stack depths stay within controller burst bounds`() {
        NightStackDepth.entries.forEach { depth ->
            assertTrue(depth.frames in 2..10)
        }
    }
}
