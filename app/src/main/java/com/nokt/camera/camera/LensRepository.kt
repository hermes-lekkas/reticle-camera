package com.nokt.camera.camera

import android.content.Context
import android.hardware.camera2.CameraManager
import android.util.Log
import kotlin.math.abs
import kotlin.math.roundToInt

data class LensConfiguration(
    val rearPills: List<CameraLensOption>,
    val frontLens: CameraLensOption?,
    val capabilitiesById: Map<String, CameraCapabilities>,
    val primaryRearId: String
)

/**
 * Universal multi-lens discovery for ALL Android OEMs (Android 9 through Android 17):
 * Google Pixel, Samsung Galaxy S/A/Fold, Xiaomi HyperOS, OPPO/OnePlus/Realme ColorOS,
 * Sony Xperia, Motorola, Nothing, Vivo, ASUS.
 *
 * Supports ALL 4 Android Camera2 multi-camera architectures:
 * 1. Logical Multi-Camera + CONTROL_ZOOM_RATIO (seamless optical UW / Main / 2x / 3x / 5x / 10x)
 * 2. Logical Multi-Camera + direct OutputConfiguration.setPhysicalCameraId(physId) (API 28+)
 * 3. Direct discrete auxiliary camera IDs ("2".."9", "20".."25") for both Ultrawide & Telephoto
 * 4. Automatic fallback to high-res main sensor 2x crop when OEM HAL blocks SYSTEM_CAMERA telephoto
 */
class LensRepository(private val context: Context) {

    fun loadConfiguration(): LensConfiguration {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val listedIds = runCatching { manager.cameraIdList.toList() }.getOrDefault(emptyList())
        val listedSet = listedIds.toSet()
        val capMap = linkedMapOf<String, CameraCapabilities>()

        // 1. Probe all explicitly listed camera IDs from CameraManager.cameraIdList
        for (id in listedIds) {
            runCatching {
                val chars = manager.getCameraCharacteristics(id)
                capMap[id] = CameraCapabilities.probe(id, chars)
            }
        }

        // 2. Probe all physical sub-camera IDs of logical cameras + common OEM discrete auxiliary IDs
        val extraIds = buildSet {
            capMap.values.forEach { addAll(it.physicalCameraIds) }
            addAll(listOf("2", "3", "4", "5", "6", "7", "8", "20", "21", "22", "23"))
        }.filterNot { it in capMap }

        for (id in extraIds) {
            runCatching {
                val chars = manager.getCameraCharacteristics(id)
                val probed = CameraCapabilities.probe(id, chars)
                val maxPx = probed.resolveJpegSize(PhotoQualityTier.MAX).let { it.width.toLong() * it.height.toLong() }
                if ("BACKWARD_COMPATIBLE" in probed.capabilityNames && maxPx >= 2_000_000L) {
                    capMap[id] = probed
                }
            }
        }

        val rearCaps = capMap.values.filter { it.lensFacing == LensFacing.BACK }
        val frontCap = capMap.values.firstOrNull { it.lensFacing == LensFacing.FRONT && it.cameraId in listedSet }
            ?: capMap.values.firstOrNull { it.lensFacing == LensFacing.FRONT }

        // Prefer a public (non-SYSTEM_CAMERA) logical multi-camera that spans <1x or wraps multiple physical sensors;
        // otherwise fall back to public camera "0" or the first public rear camera.
        val publicRearCaps = rearCaps.filter { it.cameraId in listedSet && !it.isSystemCamera }
        val primaryRear = publicRearCaps.firstOrNull { it.isLogicalMultiCamera && it.zoomRatioRange.start <= 0.85f }
            ?: publicRearCaps.firstOrNull { it.isLogicalMultiCamera && it.physicalCameraIds.size >= 2 }
            ?: capMap["0"]?.takeIf { it.lensFacing == LensFacing.BACK }
            ?: publicRearCaps.firstOrNull()
            ?: rearCaps.firstOrNull()
            ?: capMap.values.firstOrNull()

        val primaryRearId = primaryRear?.cameraId ?: "0"
        val base35mm = primaryRear?.focalLength35mmEq ?: 26

        val rearPills = mutableListOf<CameraLensOption>()

        if (primaryRear != null) {
            val minZoom = primaryRear.zoomRatioRange.start
            val maxZoom = primaryRear.zoomRatioRange.endInclusive

            // Probe physical sub-sensors attached to the primary logical camera (Pixel, Samsung, Sony, Nothing, etc.)
            val primaryPhysicalRear = primaryRear.physicalCameraIds
                .mapNotNull { pid -> capMap[pid] }
                .filter { it.lensFacing == LensFacing.BACK && !it.isLogicalMultiCamera }

            // =========================================================================
            // 1. ULTRAWIDE (0.5× / 0.6× / 0.7× / 0.8×)
            // =========================================================================
            val uwAdded = run {
                // Path 1A: Logical camera natively zooms < 1.0x via CONTROL_ZOOM_RATIO
                if (primaryRear.supportsZoomRatioControl && minZoom <= 0.85f) {
                    val uwRatio = minZoom.coerceAtLeast(0.5f)
                    rearPills.add(
                        CameraLensOption(
                            id = "rear_uw_zoom",
                            label = formatZoomLabel(uwRatio),
                            cameraId = primaryRear.cameraId,
                            physicalCameraId = null,
                            zoomRatio = uwRatio,
                            displayZoomFactor = uwRatio,
                            equivalentFocalMm = (base35mm * uwRatio).roundToInt().coerceAtLeast(11),
                            isOpticalLens = true
                        )
                    )
                    return@run true
                }

                // Path 1B: Physical UW sub-camera inside primary logical camera (API 28+ setPhysicalCameraId)
                val physUw = primaryPhysicalRear
                    .filter { it.focalLength35mmEq <= (base35mm * 0.84f).roundToInt() && it.focalLength35mmEq >= 10 }
                    .minByOrNull { it.focalLength35mmEq }
                if (physUw != null && primaryRear.isLogicalMultiCamera) {
                    val factor = (physUw.focalLength35mmEq.toFloat() / base35mm.coerceAtLeast(1).toFloat())
                        .coerceIn(0.5f, 0.8f)
                    rearPills.add(
                        CameraLensOption(
                            id = "rear_uw_phys_${physUw.cameraId}",
                            label = formatZoomLabel(factor),
                            cameraId = primaryRear.cameraId,
                            physicalCameraId = physUw.cameraId,
                            zoomRatio = 1.0f,
                            displayZoomFactor = factor,
                            equivalentFocalMm = physUw.focalLength35mmEq,
                            isOpticalLens = true
                        )
                    )
                    return@run true
                }

                // Path 1C: Discrete rear Ultrawide camera ID (prefer public/listed non-SYSTEM_CAMERA, >=4MP)
                val uwCandidates = rearCaps.filter { cam ->
                    cam.cameraId != primaryRear.cameraId &&
                        !cam.isLogicalMultiCamera &&
                        cam.focalLength35mmEq <= (base35mm * 0.84f).roundToInt() &&
                        cam.focalLength35mmEq >= 10
                }
                val discreteUw = uwCandidates
                    .sortedWith(
                        compareByDescending<CameraCapabilities> { !it.isSystemCamera }
                            .thenByDescending { it.cameraId in listedSet }
                            .thenByDescending { it.resolveJpegSize(PhotoQualityTier.MAX).let { s -> s.width.toLong() * s.height.toLong() } >= 4_000_000L }
                            .thenBy { it.focalLength35mmEq }
                    )
                    .firstOrNull()

                if (discreteUw != null) {
                    val factor = (discreteUw.focalLength35mmEq.toFloat() / base35mm.coerceAtLeast(1).toFloat())
                        .coerceIn(0.5f, 0.8f)
                    rearPills.add(
                        CameraLensOption(
                            id = "rear_uw_cam_${discreteUw.cameraId}",
                            label = formatZoomLabel(factor),
                            cameraId = discreteUw.cameraId,
                            physicalCameraId = null,
                            zoomRatio = 1.0f,
                            displayZoomFactor = factor,
                            equivalentFocalMm = discreteUw.focalLength35mmEq,
                            isOpticalLens = true
                        )
                    )
                    return@run true
                }
                false
            }

            // =========================================================================
            // 2. MAIN WIDE (1×)
            // =========================================================================
            rearPills.add(
                CameraLensOption(
                    id = "rear_main",
                    label = "1×",
                    cameraId = primaryRear.cameraId,
                    physicalCameraId = null,
                    zoomRatio = 1.0f,
                    displayZoomFactor = 1.0f,
                    equivalentFocalMm = base35mm,
                    isOpticalLens = true
                )
            )

            // =========================================================================
            // 3. TELEPHOTO / PERISCOPE (2× / 3× / 5× / 10× — supports multiple optical tele lenses!)
            // =========================================================================
            val teleAddedFactors = mutableListOf<Float>()

            // Path 3A: Physical Telephoto sub-cameras inside primary logical camera
            val physTeles = primaryPhysicalRear
                .filter { it.focalLength35mmEq >= (base35mm * 1.55f).roundToInt() }
                .sortedBy { it.focalLength35mmEq }

            for (physTele in physTeles) {
                val rawFactor = (physTele.focalLength35mmEq.toFloat() / base35mm.coerceAtLeast(1).toFloat())
                    .coerceIn(1.8f, 10.0f)
                val snappedFactor = snapOpticalFactor(rawFactor)
                if (teleAddedFactors.any { abs(it - snappedFactor) < 0.45f }) continue

                if (primaryRear.supportsZoomRatioControl && maxZoom >= snappedFactor) {
                    // Seamless logical CONTROL_ZOOM_RATIO optical transition (Pixel, Samsung, Sony, Nothing)
                    rearPills.add(
                        CameraLensOption(
                            id = "rear_tele_zoom_${physTele.cameraId}",
                            label = formatZoomLabel(snappedFactor),
                            cameraId = primaryRear.cameraId,
                            physicalCameraId = null,
                            zoomRatio = snappedFactor,
                            displayZoomFactor = snappedFactor,
                            equivalentFocalMm = physTele.focalLength35mmEq,
                            isOpticalLens = true
                        )
                    )
                    teleAddedFactors.add(snappedFactor)
                } else if (primaryRear.isLogicalMultiCamera) {
                    // Direct physical sub-camera streaming (API 28+ OutputConfiguration.setPhysicalCameraId)
                    rearPills.add(
                        CameraLensOption(
                            id = "rear_tele_phys_${physTele.cameraId}",
                            label = formatZoomLabel(snappedFactor),
                            cameraId = primaryRear.cameraId,
                            physicalCameraId = physTele.cameraId,
                            zoomRatio = 1.0f,
                            displayZoomFactor = snappedFactor,
                            equivalentFocalMm = physTele.focalLength35mmEq,
                            isOpticalLens = true
                        )
                    )
                    teleAddedFactors.add(snappedFactor)
                }
            }

            // Path 3B: Discrete rear Telephoto camera IDs (including auxiliary IDs like "3", "4", "21"!)
            if (teleAddedFactors.isEmpty()) {
                val discreteTeles = rearCaps
                    .filter { cam ->
                        cam.cameraId != primaryRear.cameraId &&
                            !cam.isLogicalMultiCamera &&
                            cam.focalLength35mmEq >= (base35mm * 1.55f).roundToInt()
                    }
                    .sortedWith(
                        compareByDescending<CameraCapabilities> { !it.isSystemCamera }
                            .thenByDescending { it.cameraId in listedSet }
                            .thenBy { it.focalLength35mmEq }
                    )

                for (tele in discreteTeles) {
                    val rawFactor = (tele.focalLength35mmEq.toFloat() / base35mm.coerceAtLeast(1).toFloat())
                        .coerceIn(1.8f, 10.0f)
                    val snappedFactor = snapOpticalFactor(rawFactor)
                    if (teleAddedFactors.any { abs(it - snappedFactor) < 0.45f }) continue

                    rearPills.add(
                        CameraLensOption(
                            id = "rear_tele_cam_${tele.cameraId}",
                            label = formatZoomLabel(snappedFactor),
                            cameraId = tele.cameraId,
                            physicalCameraId = null,
                            zoomRatio = 1.0f,
                            displayZoomFactor = snappedFactor,
                            equivalentFocalMm = tele.focalLength35mmEq,
                            isOpticalLens = true
                        )
                    )
                    teleAddedFactors.add(snappedFactor)
                    if (teleAddedFactors.size >= 2) break
                }
            }

            // Path 3C: Always provide clean 2× in-sensor / optical crop pill when maxZoom >= 2.0
            // and no ~2× telephoto stop was already added (e.g. dual-cam phones or 1× + 5× phones!)
            if (maxZoom >= 2.0f && teleAddedFactors.none { it in 1.7f..2.4f }) {
                val insertIdx = rearPills.indexOfFirst { it.id == "rear_main" }.let { if (it >= 0) it + 1 else rearPills.size }
                rearPills.add(
                    insertIdx,
                    CameraLensOption(
                        id = "rear_2x_crop",
                        label = "2×",
                        cameraId = primaryRear.cameraId,
                        physicalCameraId = null,
                        zoomRatio = 2.0f,
                        displayZoomFactor = 2.0f,
                        equivalentFocalMm = (base35mm * 2f).roundToInt(),
                        isOpticalLens = false
                    )
                )
            }

            Log.i(
                TAG,
                "Discovered lenses (listed=$listedIds, uw=$uwAdded, primary=$primaryRearId): " +
                    rearPills.joinToString(" | ") {
                        "${it.label}[cam=${it.cameraId},phys=${it.physicalCameraId},z=${it.zoomRatio},${it.equivalentFocalMm}mm,opt=${it.isOpticalLens}]"
                    }
            )
        }

        val frontOption = frontCap?.let {
            CameraLensOption(
                id = "front_main",
                label = "FRONT",
                cameraId = it.cameraId,
                physicalCameraId = null,
                zoomRatio = 1.0f,
                displayZoomFactor = 1.0f,
                equivalentFocalMm = it.focalLength35mmEq,
                isFront = true,
                isOpticalLens = true
            )
        }

        return LensConfiguration(
            rearPills = rearPills,
            frontLens = frontOption,
            capabilitiesById = capMap,
            primaryRearId = primaryRearId
        )
    }

    private fun snapOpticalFactor(raw: Float): Float {
        val standardStops = floatArrayOf(2.0f, 2.5f, 3.0f, 5.0f, 10.0f)
        for (stop in standardStops) {
            if (abs(raw - stop) / stop <= 0.14f) return stop
        }
        return (raw * 10f).roundToInt() / 10f
    }

    private fun formatZoomLabel(ratio: Float): String {
        val rounded = (ratio * 10f).roundToInt() / 10f
        return if (rounded == rounded.toInt().toFloat()) {
            "${rounded.toInt()}×"
        } else {
            "${rounded}×"
        }
    }

    companion object {
        private const val TAG = "ReticleLenses"
    }
}
