package com.nokt.camera.camera

import android.content.Context
import android.hardware.camera2.CameraManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES30
import android.os.Build
import com.nokt.camera.BuildConfig
import java.util.Locale

data class GpuDiagnosticsInfo(
    val vendor: String,
    val renderer: String,
    val glVersion: String,
    val maxTextureSize: Int,
    val max3dTextureSize: Int
)

data class DeviceDiagnosticsReport(
    val deviceManufacturer: String,
    val deviceModel: String,
    val deviceHardware: String,
    val androidVersion: String,
    val sdkInt: Int,
    val appVersion: String,
    val distributionChannel: String,
    val gpu: GpuDiagnosticsInfo,
    val cameras: List<CameraCapabilities>
) {
    fun toPlainText(): String = buildString {
        appendLine("=== RETICLE CAMERA — CAMERA2 & GPU DIAGNOSTICS ===")
        appendLine("Device       : $deviceManufacturer $deviceModel ($deviceHardware)")
        appendLine("Android      : $androidVersion (API $sdkInt)")
        appendLine("App Build    : v$appVersion ($distributionChannel)")
        appendLine()
        appendLine("--- OpenGL ES ---")
        appendLine("Vendor       : ${gpu.vendor}")
        appendLine("Renderer     : ${gpu.renderer}")
        appendLine("GL Version   : ${gpu.glVersion}")
        appendLine("Max Tex 2D   : ${gpu.maxTextureSize} px")
        appendLine("Max Tex 3D   : ${gpu.max3dTextureSize} px")
        appendLine()
        appendLine("--- Cameras (${cameras.size} detected) ---")
        cameras.forEach { cam ->
            appendLine()
            appendLine("[Camera ID ${cam.cameraId}] ${cam.lensFacing.label} | ${cam.hardwareLevel.label}")
            appendLine("  Orientation : ${cam.sensorOrientation} deg | Logical Multi-Cam: ${cam.isLogicalMultiCamera}")
            if (cam.physicalCameraIds.isNotEmpty()) {
                appendLine("  Physical IDs: ${cam.physicalCameraIds.joinToString(", ")}")
            }
            appendLine(
                String.format(
                    Locale.US,
                    "  Optics      : %.2fmm (%dmm eq) | f/%.1f | OIS: %s",
                    cam.focalLengthMm,
                    cam.focalLength35mmEq,
                    cam.aperture,
                    if (cam.supportsOis) "YES" else "NO"
                )
            )
            appendLine(
                String.format(
                    Locale.US,
                    "  Zoom Ratio  : %.2fx .. %.2fx (CONTROL_ZOOM_RATIO: %s, maxDigital: %.1fx)",
                    cam.zoomRatioRange.start,
                    cam.zoomRatioRange.endInclusive,
                    cam.supportsZoomRatioControl,
                    cam.maxDigitalZoom
                )
            )
            appendLine("  Manual ISO  : ${cam.supportsManualSensor} (${cam.isoRange?.let { "${it.lower}..${it.upper}" } ?: "N/A"})")
            appendLine(
                "  Shutter     : ${
                    cam.exposureTimeRangeNs?.let {
                        "${formatNs(it.lower)} .. ${formatNs(it.upper)}"
                    } ?: "N/A"
                }"
            )
            appendLine(
                String.format(
                    Locale.US,
                    "  Manual Focus: %s (minDiopters: %.2f)",
                    cam.supportsManualFocus,
                    cam.minFocusDistanceDiopters
                )
            )
            appendLine(
                "  EV Comp     : ${cam.aeCompensationRange.lower}..${cam.aeCompensationRange.upper} " +
                    "(step ${String.format(Locale.US, "%.2f", cam.aeCompensationStep)} EV)"
            )
            appendLine("  RAW (DNG)   : ${cam.supportsRaw} (${cam.optimalRawSize?.let { "${it.width}x${it.height}" } ?: "N/A"})")
            val maxPhotoOpt = cam.resolvePhotoOption(PhotoQualityTier.MAX)
            appendLine("  Max Photo   : ${cam.formatMegapixels(maxPhotoOpt.size)} (${maxPhotoOpt.size.width}x${maxPhotoOpt.size.height}, ultraMaxResMode=${maxPhotoOpt.requiresMaxResolutionPixelMode})")
            appendLine("  Video Modes : ${cam.supportedVideoProfiles.joinToString(", ") { it.label }}")
            appendLine("  Optimal JPEG: ${cam.optimalJpegSize.width}x${cam.optimalJpegSize.height}")
            appendLine("  Preview Size: ${cam.optimalPreviewSize.width}x${cam.optimalPreviewSize.height}")
            appendLine("  Capabilities: ${cam.capabilityNames.joinToString(", ")}")
        }
    }

    private fun formatNs(ns: Long): String {
        val sec = ns / 1_000_000_000.0
        return if (sec >= 0.5) {
            String.format(Locale.US, "%.2fs", sec)
        } else {
            val denom = (1.0 / sec).toInt().coerceAtLeast(1)
            "1/${denom}s"
        }
    }
}

class CameraDiagnostics(private val context: Context) {

    @Volatile
    private var cachedGpuInfo: GpuDiagnosticsInfo? = null

    fun recordLiveGpuInfo(info: GpuDiagnosticsInfo) {
        cachedGpuInfo = info
    }

    fun collectReport(): DeviceDiagnosticsReport {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameras = mutableListOf<CameraCapabilities>()
        val ids = runCatching { manager.cameraIdList.toList() }.getOrDefault(emptyList())
        val seen = linkedSetOf<String>()
        for (id in ids) {
            if (seen.add(id)) {
                runCatching {
                    val chars = manager.getCameraCharacteristics(id)
                    cameras.add(CameraCapabilities.probe(id, chars))
                }
            }
        }
        val extraIds = buildSet {
            cameras.forEach { addAll(it.physicalCameraIds) }
            addAll(listOf("2", "3", "4", "5", "6", "20", "21"))
        }.filterNot { it in seen }
        for (id in extraIds) {
            if (seen.add(id)) {
                runCatching {
                    val chars = manager.getCameraCharacteristics(id)
                    cameras.add(CameraCapabilities.probe(id, chars))
                }
            }
        }
        val gpu = cachedGpuInfo ?: probeEglGpuInfo()
        return DeviceDiagnosticsReport(
            deviceManufacturer = Build.MANUFACTURER,
            deviceModel = Build.MODEL,
            deviceHardware = "${Build.BOARD}/${Build.HARDWARE}",
            androidVersion = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            appVersion = BuildConfig.VERSION_NAME,
            distributionChannel = BuildConfig.DISTRIBUTION_CHANNEL,
            gpu = gpu,
            cameras = cameras
        )
    }

    private fun probeEglGpuInfo(): GpuDiagnosticsInfo {
        var display = EGL14.EGL_NO_DISPLAY
        var context = EGL14.EGL_NO_CONTEXT
        var surface = EGL14.EGL_NO_SURFACE
        return try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, version, 0, version, 1)) {
                return fallbackGpuInfo()
            }
            val attribList = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 0x0040, // EGL_OPENGL_ES3_BIT_KHR
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, attribList, 0, configs, 0, 1, numConfigs, 0) || configs[0] == null) {
                return fallbackGpuInfo()
            }
            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            val surfAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfAttribs, 0)
            if (context == EGL14.EGL_NO_CONTEXT || surface == EGL14.EGL_NO_SURFACE) {
                return fallbackGpuInfo()
            }
            EGL14.eglMakeCurrent(display, surface, surface, context)

            val max2d = IntArray(1)
            val max3d = IntArray(1)
            GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, max2d, 0)
            GLES30.glGetIntegerv(GLES30.GL_MAX_3D_TEXTURE_SIZE, max3d, 0)

            GpuDiagnosticsInfo(
                vendor = GLES30.glGetString(GLES30.GL_VENDOR) ?: "Unknown",
                renderer = GLES30.glGetString(GLES30.GL_RENDERER) ?: "Unknown",
                glVersion = GLES30.glGetString(GLES30.GL_VERSION) ?: "OpenGL ES 3.0",
                maxTextureSize = max2d[0].coerceAtLeast(2048),
                max3dTextureSize = max3d[0].coerceAtLeast(256)
            ).also { cachedGpuInfo = it }
        } catch (_: Throwable) {
            fallbackGpuInfo()
        } finally {
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                // Never eglTerminate(EGL_DEFAULT_DISPLAY): it kills the process-wide display
                // shared with the viewfinder renderer and concurrent offscreen passes.
                EGL14.eglReleaseThread()
            }
        }
    }

    private fun fallbackGpuInfo() = GpuDiagnosticsInfo(
        vendor = "Unavailable",
        renderer = "Unavailable",
        glVersion = "OpenGL ES 3.0",
        maxTextureSize = 4096,
        max3dTextureSize = 256
    )
}
