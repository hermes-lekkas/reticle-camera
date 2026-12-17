package com.nokt.camera.camera

import android.media.MediaCodecList
import android.media.MediaFormat
import android.util.Range
import android.util.Size

data class ProbedVideoProfile(
    val id: String,
    val width: Int,        // portrait-oriented encoder width (short edge)
    val height: Int,       // portrait-oriented encoder height (long edge)
    val sensorWidth: Int,  // landscape sensor stream width
    val sensorHeight: Int, // landscape sensor stream height
    val fps: Int,
    val label: String,
    val preferHevc: Boolean = false
)

/**
 * Dynamically probes BOTH Camera2 sensor stream limits AND device hardware MediaCodec
 * (AVC / HEVC) encoder capabilities so Reticle unlocks every device's true minimum-to-maximum
 * video quality (from 720p·30 up to 4K·60 and 8K·30 on capable flagships) without crashing.
 */
object VideoCapabilitiesProber {

    fun probeSupportedProfiles(
        previewSizes: List<Size>,
        fpsRanges: List<Range<Int>>
    ): List<ProbedVideoProfile> {
        val maxSensorW = previewSizes.maxOfOrNull { maxOf(it.width, it.height) } ?: 1920
        val maxSensorH = previewSizes.maxOfOrNull { minOf(it.width, it.height) } ?: 1080
        val maxSensorFps = fpsRanges.maxOfOrNull { it.upper } ?: 30

        val avcCaps = findHardwareVideoCaps(MediaFormat.MIMETYPE_VIDEO_AVC)
        val hevcCaps = findHardwareVideoCaps(MediaFormat.MIMETYPE_VIDEO_HEVC)

        fun codecSupports(longEdge: Int, shortEdge: Int, fps: Int): Pair<Boolean, Boolean> {
            // Check both portrait and landscape orientations on the hardware encoder
            val avcOk = avcCaps.any { c ->
                c.areSizeAndRateSupported(shortEdge, longEdge, fps.toDouble()) ||
                    c.areSizeAndRateSupported(longEdge, shortEdge, fps.toDouble())
            }
            val hevcOk = hevcCaps.any { c ->
                c.areSizeAndRateSupported(shortEdge, longEdge, fps.toDouble()) ||
                    c.areSizeAndRateSupported(longEdge, shortEdge, fps.toDouble())
            }
            return (avcOk || hevcOk) to (!avcOk && hevcOk)
        }

        val candidates = listOf(
            Candidate("720p_30", 720, 1280, 30, "720p·30"),
            Candidate("1080p_24", 1080, 1920, 24, "1080p·24"),
            Candidate("1080p_30", 1080, 1920, 30, "1080p·30"),
            Candidate("1080p_60", 1080, 1920, 60, "1080p·60"),
            Candidate("4k_30", 2160, 3840, 30, "4K·30"),
            Candidate("4k_60", 2160, 3840, 60, "4K·60"),
            Candidate("8k_24", 4320, 7680, 24, "8K·24"),
            Candidate("8k_30", 4320, 7680, 30, "8K·30")
        )

        val result = mutableListOf<ProbedVideoProfile>()
        for (c in candidates) {
            val sensorHasRes = maxSensorW >= c.longEdge && maxSensorH >= c.shortEdge
            val sensorHasFps = c.fps <= 30 || maxSensorFps >= c.fps
            val (codecOk, needsHevc) = codecSupports(c.longEdge, c.shortEdge, c.fps)
            if (sensorHasRes && sensorHasFps && codecOk) {
                result.add(
                    ProbedVideoProfile(
                        id = c.id,
                        width = c.shortEdge,
                        height = c.longEdge,
                        sensorWidth = c.longEdge,
                        sensorHeight = c.shortEdge,
                        fps = c.fps,
                        label = c.label,
                        preferHevc = needsHevc || c.longEdge >= 7680
                    )
                )
            }
        }

        if (result.isEmpty()) {
            result.add(
                ProbedVideoProfile(
                    id = "1080p_30",
                    width = 1080,
                    height = 1920,
                    sensorWidth = 1920,
                    sensorHeight = 1080,
                    fps = 30,
                    label = "1080p·30"
                )
            )
        }
        return result
    }

    private fun findHardwareVideoCaps(mime: String): List<android.media.MediaCodecInfo.VideoCapabilities> {
        return runCatching {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            list.codecInfos
                .filter { info ->
                    info.isEncoder &&
                        info.supportedTypes.any { it.equals(mime, ignoreCase = true) } &&
                        !info.name.startsWith("OMX.google.", ignoreCase = true) &&
                        !info.name.startsWith("c2.android.", ignoreCase = true)
                }
                .mapNotNull { info ->
                    runCatching { info.getCapabilitiesForType(mime).videoCapabilities }.getOrNull()
                }
        }.getOrDefault(emptyList())
    }

    private data class Candidate(
        val id: String,
        val shortEdge: Int,
        val longEdge: Int,
        val fps: Int,
        val label: String
    )
}
