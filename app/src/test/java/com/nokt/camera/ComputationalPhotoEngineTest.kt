package com.nokt.camera

import com.nokt.camera.gl.ComputationalCaptureMode
import com.nokt.camera.gl.ComputationalPhotoEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ComputationalPhotoEngineTest {

    @Test
    fun `selectCaptureMode routes daylight to SMART_HDR and low light to DEEP_FUSION`() {
        val daylight = ComputationalPhotoEngine.selectCaptureMode(
            photonicEnabled = true,
            isManualExposure = false,
            isRawCapture = false,
            isFlashActive = false,
            isAebActive = false,
            isMaxResMode = false,
            iso = 100,
            shutterNs = 4_000_000L, // 1/250s
            aeRangeLower = -12
        )
        assertEquals(ComputationalCaptureMode.SMART_HDR, daylight)

        val highIsoNight = ComputationalPhotoEngine.selectCaptureMode(
            photonicEnabled = true,
            isManualExposure = false,
            isRawCapture = false,
            isFlashActive = false,
            isAebActive = false,
            isMaxResMode = false,
            iso = 800,
            shutterNs = 16_000_000L,
            aeRangeLower = -12
        )
        assertEquals(ComputationalCaptureMode.DEEP_FUSION_LOW_LIGHT, highIsoNight)

        val slowShutterNight = ComputationalPhotoEngine.selectCaptureMode(
            photonicEnabled = true,
            isManualExposure = false,
            isRawCapture = false,
            isFlashActive = false,
            isAebActive = false,
            isMaxResMode = false,
            iso = 250,
            shutterNs = 33_333_333L, // 1/30s
            aeRangeLower = -12
        )
        assertEquals(ComputationalCaptureMode.DEEP_FUSION_LOW_LIGHT, slowShutterNight)
    }

    @Test
    fun `selectCaptureMode respects Manual, RAW, Flash, AEB, and disabled Photonic`() {
        assertEquals(
            ComputationalCaptureMode.SINGLE,
            ComputationalPhotoEngine.selectCaptureMode(false, false, false, false, false, false, 100, 4_000_000L, -12)
        )
        assertEquals(
            ComputationalCaptureMode.SINGLE,
            ComputationalPhotoEngine.selectCaptureMode(true, true, false, false, false, false, 100, 4_000_000L, -12)
        )
        assertEquals(
            ComputationalCaptureMode.SINGLE,
            ComputationalPhotoEngine.selectCaptureMode(true, false, true, false, false, false, 100, 4_000_000L, -12)
        )
        assertEquals(
            ComputationalCaptureMode.SINGLE,
            ComputationalPhotoEngine.selectCaptureMode(true, false, false, true, false, false, 100, 4_000_000L, -12)
        )
        assertEquals(
            ComputationalCaptureMode.SINGLE,
            ComputationalPhotoEngine.selectCaptureMode(true, false, false, false, true, false, 100, 4_000_000L, -12)
        )
    }

    @Test
    fun `estimateTranslationShift accurately recovers synthetic handheld offset`() {
        val w = 96
        val h = 72
        val trueDx = 5
        val trueDy = -4

        // Generate textured reference pattern
        fun pattern(x: Int, y: Int): Int {
            val block = if ((x / 10 + y / 10) % 2 == 0) 210 else 35
            val wave = ((x * 7 + y * 13) % 40)
            return (block + wave).coerceIn(0, 255)
        }

        val ref = ByteArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            pattern(x, y).toByte()
        }
        // Shifted target: target(x + trueDx, y + trueDy) == ref(x, y)
        val target = ByteArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            pattern(x - trueDx, y - trueDy).toByte()
        }

        val (estDx, estDy) = ComputationalPhotoEngine.estimateTranslationShift(ref, target, w, h, maxShiftPx = 10)
        assertTrue("Expected dx close to $trueDx but got $estDx", abs(estDx - trueDx) <= 1)
        assertTrue("Expected dy close to $trueDy but got $estDy", abs(estDy - trueDy) <= 1)
    }
}
