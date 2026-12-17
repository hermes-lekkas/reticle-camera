package com.nokt.camera

import com.nokt.camera.frame.ExifMetadata
import org.junit.Assert.assertEquals
import org.junit.Test

class ExifMetadataFormatTest {

    @Test
    fun formatsFullRangefinderTelemetryLine() {
        val meta = ExifMetadata(
            deviceMake = "OPPO",
            deviceModel = "CPH2525",
            focalLength35mm = 26,
            aperture = 1.7f,
            exposureTimeSec = 1.0 / 250.0,
            iso = 100,
            dateTimeOriginal = "2026:12:11 18:42:05"
        )

        assertEquals("OPPO CPH2525", meta.formatDeviceLabel())
        assertEquals("26mm · f/1.7 · 1/250s · ISO 100", meta.formatTelemetryLine())
        assertEquals("'26 12 11", meta.formatFilmStampDate())
    }

    @Test
    fun avoidsDuplicatingManufacturerInDeviceLabel() {
        val meta = ExifMetadata(
            deviceMake = "OPPO",
            deviceModel = "OPPO Reno 10 5G"
        )
        assertEquals("OPPO Reno 10 5G", meta.formatDeviceLabel())
    }

    @Test
    fun formatsLongExposuresAndMissingTagsGracefully() {
        val longExp = ExifMetadata(exposureTimeSec = 2.0)
        assertEquals("2s", longExp.formatExposureTime())

        val halfSec = ExifMetadata(exposureTimeSec = 0.5)
        assertEquals("0.5s", halfSec.formatExposureTime())

        val empty = ExifMetadata()
        assertEquals("RETICLE CAMERA", empty.formatDeviceLabel())
        assertEquals("RETICLE OPTICS · 3D LUT", empty.formatTelemetryLine())
    }
}
