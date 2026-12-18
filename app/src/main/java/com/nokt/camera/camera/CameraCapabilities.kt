package com.nokt.camera.camera

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.os.Build
import android.util.Range
import android.util.Rational
import android.util.Size
import android.util.SizeF
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class HardwareLevel(val label: String) {
    LEGACY("LEGACY"),
    LIMITED("LIMITED"),
    FULL("FULL"),
    LEVEL_3("LEVEL_3"),
    EXTERNAL("EXTERNAL"),
    UNKNOWN("UNKNOWN");

    companion object {
        fun fromCamera2(value: Int?): HardwareLevel = when (value) {
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> LEGACY
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> LIMITED
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> FULL
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> LEVEL_3
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> EXTERNAL
            else -> UNKNOWN
        }
    }
}

enum class LensFacing(val label: String) {
    BACK("Back"),
    FRONT("Front"),
    EXTERNAL("External");

    companion object {
        fun fromCamera2(value: Int?): LensFacing = when (value) {
            CameraCharacteristics.LENS_FACING_FRONT -> FRONT
            CameraCharacteristics.LENS_FACING_EXTERNAL -> EXTERNAL
            else -> BACK
        }
    }
}

data class PhotoResolutionOption(
    val size: Size,
    val requiresMaxResolutionPixelMode: Boolean = false
) {
    val pixelCount: Long get() = size.width.toLong() * size.height.toLong()
}

data class CameraCapabilities(
    val cameraId: String,
    val lensFacing: LensFacing,
    val hardwareLevel: HardwareLevel,
    val sensorOrientation: Int,
    val activeArraySize: Rect,
    val supportsManualSensor: Boolean,
    val isoRange: Range<Int>?,
    val exposureTimeRangeNs: Range<Long>?,
    val supportsManualFocus: Boolean,
    val minFocusDistanceDiopters: Float,
    val supportsRaw: Boolean,
    val supportsOis: Boolean,
    val supportsVideoStabilization: Boolean,
    val supportsPreviewStabilization: Boolean = false,
    val supportsAntibandingAuto: Boolean = false,
    val faceDetectMode: Int = CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF,
    val maxSlowMoFps: Int = 60,
    val supportsUltraHighResolution: Boolean,
    val hasFlash: Boolean,
    val aeCompensationRange: Range<Int>,
    val aeCompensationStep: Float,
    val zoomRatioRange: ClosedFloatingPointRange<Float>,
    val supportsZoomRatioControl: Boolean,
    val maxDigitalZoom: Float,
    val focalLengthMm: Float,
    val focalLength35mmEq: Int,
    val aperture: Float,
    val sensorPhysicalSize: SizeF?,
    val isLogicalMultiCamera: Boolean,
    val physicalCameraIds: Set<String>,
    val isSystemCamera: Boolean = false,
    /** Android 14+ (API 34): device can emit Ultra HDR (JPEG_R, 10-bit gainmap) stills. */
    val supportsUltraHdr: Boolean = false,
    /** Camera2 CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE — extra digital headroom for night stacks. */
    val postRawSensitivityBoostRange: Range<Int>? = null,
    /** Android 9+ (API 28): lens DISTORTION_CORRECTION available in HIGH_QUALITY mode. */
    val supportsDistortionCorrection: Boolean = false,
    val optimalPreviewSize: Size,
    val optimalVideoPreviewSize: Size,
    val availablePreviewSizes: List<Size>,
    val optimalJpegSize: Size,
    val supportedPhotoOptions: List<PhotoResolutionOption>,
    val supportedVideoProfiles: List<ProbedVideoProfile>,
    val optimalRawSize: Size?,
    val capabilityNames: List<String>
) {
    /**
     * Resolves a hardware-supported JPEG resolution from MIN up through STD, HIGH (optimal binned),
     * and MAX (absolute highest sensor resolution including getHighResolutionOutputSizes and
     * Android 12+ SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION for 48/50/64/108/200MP sensors).
     */
    fun resolvePhotoOption(tier: PhotoQualityTier): PhotoResolutionOption {
        if (supportedPhotoOptions.isEmpty()) return PhotoResolutionOption(optimalJpegSize, false)
        val sorted = supportedPhotoOptions.sortedBy { it.pixelCount }
        return when (tier) {
            PhotoQualityTier.MIN -> sorted.firstOrNull { it.size.width >= 640 && it.size.height >= 480 } ?: sorted.first()
            PhotoQualityTier.STD -> {
                val standardPool = sorted.filter { !it.requiresMaxResolutionPixelMode }
                val pool = if (standardPool.isNotEmpty()) standardPool else sorted
                val midIdx = (pool.size / 2).coerceIn(0, pool.lastIndex)
                pool[midIdx]
            }
            PhotoQualityTier.HIGH -> {
                // Highest fast/high-res standard mode (e.g. 12MP-16MP binned)
                sorted.lastOrNull { !it.requiresMaxResolutionPixelMode && it.pixelCount <= MAX_BINNED_PIXELS }
                    ?: sorted.lastOrNull { !it.requiresMaxResolutionPixelMode }
                    ?: sorted.last()
            }
            PhotoQualityTier.MAX -> sorted.last()
        }
    }

    fun resolveJpegSize(tier: PhotoQualityTier): Size = resolvePhotoOption(tier).size

    fun choosePreviewSizeForVideo(targetLongEdge: Int, targetShortEdge: Int): Size {
        if (availablePreviewSizes.isEmpty()) return optimalVideoPreviewSize
        val targetAspect = targetLongEdge.toFloat() / targetShortEdge.coerceAtLeast(1).toFloat()
        // Prefer exact match (e.g. 3840x2160 for 4K, 1920x1080 for 1080p)
        availablePreviewSizes.firstOrNull {
            maxOf(it.width, it.height) == targetLongEdge && minOf(it.width, it.height) == targetShortEdge
        }?.let { return it }
        val bounded = availablePreviewSizes.filter {
            maxOf(it.width, it.height) <= targetLongEdge && minOf(it.width, it.height) <= targetShortEdge
        }
        val pool = if (bounded.isNotEmpty()) bounded else availablePreviewSizes
        return pool.sortedWith(
            compareBy<Size> { abs((maxOf(it.width, it.height).toFloat() / minOf(it.width, it.height).coerceAtLeast(1)) - targetAspect) }
                .thenByDescending { it.width.toLong() * it.height.toLong() }
        ).first()
    }

    fun formatMegapixels(size: Size): String {
        val mp = (size.width.toDouble() * size.height.toDouble()) / 1_000_000.0
        return if (mp >= 10.0) "${mp.roundToInt()}MP"
        else String.format(java.util.Locale.US, "%.1fMP", mp)
    }

    companion object {
        private const val MAX_BINNED_PIXELS = 16_500_000L
        private const val FULL_FRAME_DIAGONAL_MM = 43.2666f

        fun probe(cameraId: String, characteristics: CameraCharacteristics): CameraCapabilities {
            val facing = LensFacing.fromCamera2(characteristics.get(CameraCharacteristics.LENS_FACING))
            val hwLevel = HardwareLevel.fromCamera2(
                characteristics.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
            )
            val sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val activeArray = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
                ?: Rect(0, 0, 4000, 3000)

            val rawCaps = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
            val capSet = rawCaps.toSet()

            val isoRange = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            val exposureRange = characteristics.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            val supportsManualSensor =
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in capSet &&
                    isoRange != null &&
                    exposureRange != null

            val minFocusDist = characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            val supportsManualFocus = minFocusDist > 0f

            val configMap = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val rawSizes = configMap?.getOutputSizes(ImageFormat.RAW_SENSOR)?.toList().orEmpty()
            val supportsRaw = CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW in capSet && rawSizes.isNotEmpty()

            val oisModes = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
                ?: IntArray(0)
            val supportsOis = CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON in oisModes
            val eisModes = characteristics.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
                ?: IntArray(0)
            val supportsEis = CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON in eisModes
            val supportsPreviewEis = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION in eisModes
            val antibandingModes = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES)
                ?: IntArray(0)
            val supportsAntibandingAuto = CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO in antibandingModes
            val faceModes = characteristics.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)
                ?: IntArray(0)
            val bestFaceMode = when {
                CameraMetadata.STATISTICS_FACE_DETECT_MODE_FULL in faceModes -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_FULL
                CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE in faceModes -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE
                else -> CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF
            }
            val hsMaxFps = runCatching {
                configMap?.highSpeedVideoFpsRanges?.maxOfOrNull { it.upper } ?: 0
            }.getOrDefault(0)
            val aeMaxFps = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                ?.maxOfOrNull { it.upper } ?: 30
            val maxSlowMoFps = maxOf(hsMaxFps, aeMaxFps).coerceAtLeast(30)
            val hasFlash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true

            val aeRange = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                ?: Range(0, 0)
            val aeStepRational: Rational = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
                ?: Rational(1, 3)
            val aeStep = if (aeStepRational.denominator != 0) {
                aeStepRational.numerator.toFloat() / aeStepRational.denominator.toFloat()
            } else {
                1f / 3f
            }

            val maxDigitalZoom = (characteristics.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f)
                .coerceAtLeast(1f)

            val (zoomRange, supportsZoomRatio) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val range = characteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
                if (range != null && range.upper > range.lower) {
                    (range.lower..range.upper) to true
                } else {
                    (1f..maxDigitalZoom) to false
                }
            } else {
                (1f..maxDigitalZoom) to false
            }

            val focalLengths = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            val focalLengthMm = focalLengths?.firstOrNull() ?: 4.7f
            val apertures = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)
            val aperture = apertures?.firstOrNull() ?: 1.8f
            val physicalSize = characteristics.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)

            val eq35mm = compute35mmEquivalent(focalLengthMm, physicalSize)

            val isLogical = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA in capSet
            val isSystemCam = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_SYSTEM_CAMERA in capSet
            val physicalIds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { characteristics.physicalCameraIds }.getOrDefault(emptySet())
            } else {
                emptySet()
            }

            // ---- Pro-grade image quality capability probes (v2.0) ----
            // Ultra HDR stills: requires the 10-bit DYNAMIC_RANGE_TEN_BIT capability (API 33+)
            // and a non-empty ImageFormat.JPEG_R output size list from the stream config map.
            val supportsUltraHdr = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                runCatching {
                    CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT in capSet &&
                        configMap?.getOutputSizes(ImageFormat.JPEG_R)?.isNotEmpty() == true
                }.getOrDefault(false)
            // Post-RAW sensitivity boost range (API 23+, frequently exposed as 100..X):
            // lets low-light stacks apply gain AFTER on-sensor noise reduction.
            val postRawBoostRange = characteristics.get(
                CameraCharacteristics.CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE
            )?.takeIf { it.upper > 100 }
            // Lens distortion correction (API 28+): critical for ultra-wide auxiliaries & RAW.
            val supportsDistortionCorrection = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                runCatching {
                    val modes = characteristics.get(CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES)
                    modes != null && CameraMetadata.DISTORTION_CORRECTION_MODE_HIGH_QUALITY in modes
                }.getOrDefault(false)

            val standardJpegSizes = configMap?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
            // CRITICAL: getHighResolutionOutputSizes unlocks <20fps full-sensor JPEGs (e.g. 16MP on OPPO Reno 10,
            // 48MP/64MP on MediaTek/Snapdragon) that getOutputSizes(JPEG) completely omits!
            val highResJpegSizes = configMap?.getHighResolutionOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
            val mergedStandardJpegs = (standardJpegSizes + highResJpegSizes).distinctBy { it.width to it.height }

            // Android 12+ (API 31+) Ultra-High-Resolution Sensor API (unlocks 48/50/64/108/200MP on Pixel Pro,
            // Samsung Ultra, OnePlus, Xiaomi, Motorola, Nothing, Sony!)
            val supportsUltraHighRes = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR in capSet
            val maxResJpegSizes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val maxResMap = characteristics.get(
                    CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION
                )
                val maxOut = maxResMap?.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
                val maxHiRes = maxResMap?.getHighResolutionOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
                (maxOut + maxHiRes).distinctBy { it.width to it.height }
            } else emptyList()

            val previewSizes = (
                configMap?.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty() +
                    configMap?.getHighResolutionOutputSizes(ImageFormat.PRIVATE)?.toList().orEmpty()
                ).distinctBy { it.width to it.height }

            val fpsRanges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                ?.toList().orEmpty()

            val optimalJpeg = chooseOptimalJpegSize(mergedStandardJpegs)
            val photoOptions = buildPhotoOptions(mergedStandardJpegs, maxResJpegSizes)
            val videoProfiles = VideoCapabilitiesProber.probeSupportedProfiles(previewSizes, fpsRanges)
            val optimalPreview = chooseOptimalPreviewSize(previewSizes, optimalJpeg)
            val optimalVideoPreview = chooseOptimalVideoPreviewSize(previewSizes)
            val optimalRaw = rawSizes.maxByOrNull { it.width.toLong() * it.height.toLong() }

            return CameraCapabilities(
                cameraId = cameraId,
                lensFacing = facing,
                hardwareLevel = hwLevel,
                sensorOrientation = sensorOrientation,
                activeArraySize = activeArray,
                supportsManualSensor = supportsManualSensor,
                isoRange = isoRange,
                exposureTimeRangeNs = exposureRange,
                supportsManualFocus = supportsManualFocus,
                minFocusDistanceDiopters = minFocusDist,
                supportsRaw = supportsRaw,
                supportsOis = supportsOis,
                supportsVideoStabilization = supportsEis,
                supportsPreviewStabilization = supportsPreviewEis,
                supportsAntibandingAuto = supportsAntibandingAuto,
                faceDetectMode = bestFaceMode,
                maxSlowMoFps = maxSlowMoFps,
                supportsUltraHighResolution = supportsUltraHighRes || maxResJpegSizes.isNotEmpty(),
                hasFlash = hasFlash,
                aeCompensationRange = aeRange,
                aeCompensationStep = aeStep,
                zoomRatioRange = zoomRange,
                supportsZoomRatioControl = supportsZoomRatio,
                maxDigitalZoom = maxDigitalZoom,
                focalLengthMm = focalLengthMm,
                focalLength35mmEq = eq35mm,
                aperture = aperture,
                sensorPhysicalSize = physicalSize,
                isLogicalMultiCamera = isLogical,
                physicalCameraIds = physicalIds,
                isSystemCamera = isSystemCam,
                supportsUltraHdr = supportsUltraHdr,
                postRawSensitivityBoostRange = postRawBoostRange,
                supportsDistortionCorrection = supportsDistortionCorrection,
                optimalPreviewSize = optimalPreview,
                optimalVideoPreviewSize = optimalVideoPreview,
                availablePreviewSizes = previewSizes,
                optimalJpegSize = optimalJpeg,
                supportedPhotoOptions = photoOptions,
                supportedVideoProfiles = videoProfiles,
                optimalRawSize = optimalRaw,
                capabilityNames = mapCapabilityNames(rawCaps)
            )
        }

        private fun compute35mmEquivalent(focalMm: Float, physicalSize: SizeF?): Int {
            if (physicalSize == null || physicalSize.width <= 0f || physicalSize.height <= 0f) {
                return 26
            }
            val sensorDiag = hypot(physicalSize.width.toDouble(), physicalSize.height.toDouble()).toFloat()
            if (sensorDiag <= 0.1f) return 26
            val cropFactor = FULL_FRAME_DIAGONAL_MM / sensorDiag
            return (focalMm * cropFactor).roundToInt().coerceIn(10, 400)
        }

        /**
         * Selects an optimal 4:3 native binned JPEG resolution (typically 12MP–16MP) to keep
         * shutter latency low and avoid unstable 64MP/200MP quad-bayer HAL modes.
         */
        private fun chooseOptimalJpegSize(sizes: List<Size>): Size {
            if (sizes.isEmpty()) return Size(4000, 3000)
            val fourByThree = sizes.filter { size ->
                val ratio = size.width.toFloat() / size.height.coerceAtLeast(1).toFloat()
                abs(ratio - (4f / 3f)) < 0.08f
            }
            val candidates = if (fourByThree.isNotEmpty()) fourByThree else sizes
            val binned = candidates.filter { it.width.toLong() * it.height.toLong() <= MAX_BINNED_PIXELS }
            return (if (binned.isNotEmpty()) binned else candidates)
                .maxByOrNull { it.width.toLong() * it.height.toLong() }
                ?: Size(4000, 3000)
        }

        private fun buildPhotoOptions(
            standardAndHighRes: List<Size>,
            maxResMapSizes: List<Size>
        ): List<PhotoResolutionOption> {
            val stdFiltered = filterCleanJpegSizes(standardAndHighRes)
                .map { PhotoResolutionOption(it, requiresMaxResolutionPixelMode = false) }
            val maxFiltered = filterCleanJpegSizes(maxResMapSizes)
                .filter { mr -> stdFiltered.none { it.size == mr } }
                .map { PhotoResolutionOption(it, requiresMaxResolutionPixelMode = true) }
            return (stdFiltered + maxFiltered)
                .distinctBy { it.size.width to it.size.height }
                .sortedBy { it.pixelCount }
        }

        private fun filterCleanJpegSizes(sizes: List<Size>): List<Size> {
            if (sizes.isEmpty()) return emptyList()
            val fourByThree = sizes.filter { size ->
                val ratio = size.width.toFloat() / size.height.coerceAtLeast(1).toFloat()
                abs(ratio - (4f / 3f)) < 0.14f && size.width >= 640 && size.height >= 480
            }
            val pool = if (fourByThree.isNotEmpty()) fourByThree else sizes.filter { it.width >= 640 }
            return (if (pool.isNotEmpty()) pool else sizes).sortedBy { it.width.toLong() * it.height.toLong() }
        }

        private fun chooseOptimalPreviewSize(sizes: List<Size>, jpegSize: Size): Size {
            if (sizes.isEmpty()) return Size(1440, 1080)
            val targetAspect = jpegSize.width.toFloat() / jpegSize.height.coerceAtLeast(1).toFloat()
            val bounded = sizes.filter { it.width <= 1920 && it.height <= 1440 }
            val pool = if (bounded.isNotEmpty()) bounded else sizes
            return pool.sortedWith(
                compareBy<Size> { abs((it.width.toFloat() / it.height.coerceAtLeast(1)) - targetAspect) }
                    .thenByDescending { it.width.toLong() * it.height.toLong() }
            ).first()
        }

        /**
         * Selects a crisp native 16:9 stream (ideally 1920x1080) for Video mode so portrait/landscape
         * 1080p & 4K recording has zero 4:3 crop-upscaling softness.
         */
        private fun chooseOptimalVideoPreviewSize(sizes: List<Size>): Size {
            if (sizes.isEmpty()) return Size(1920, 1080)
            val target16x9 = 16f / 9f
            val fullHd = sizes.firstOrNull { it.width == 1920 && it.height == 1080 }
            if (fullHd != null) return fullHd
            val bounded = sizes.filter { it.width <= 2560 && it.height <= 1440 }
            val pool = if (bounded.isNotEmpty()) bounded else sizes
            return pool.sortedWith(
                compareBy<Size> { abs((it.width.toFloat() / it.height.coerceAtLeast(1)) - target16x9) }
                    .thenByDescending { it.width.toLong() * it.height.toLong() }
            ).first()
        }

        private fun mapCapabilityNames(caps: IntArray): List<String> = caps.map { cap ->
            when (cap) {
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE -> "BACKWARD_COMPATIBLE"
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR -> "MANUAL_SENSOR"
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING -> "MANUAL_POST_PROCESSING"
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW -> "RAW"
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_PRIVATE_REPROCESSING -> "PRIVATE_REPROCESSING"
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_READ_SENSOR_SETTINGS -> "READ_SENSOR_SETTINGS"
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_BURST_CAPTURE -> "BURST_CAPTURE"
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_YUV_REPROCESSING -> "YUV_REPROCESSING"
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT -> "DEPTH_OUTPUT"
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO -> "HIGH_SPEED_VIDEO"
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA -> "LOGICAL_MULTI_CAMERA"
                CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_SYSTEM_CAMERA -> "SYSTEM_CAMERA"
                else -> "CAP_$cap"
            }
        }
    }
}
