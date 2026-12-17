package com.nokt.camera.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nokt.camera.camera.CameraCapabilities
import com.nokt.camera.camera.CameraDiagnostics
import com.nokt.camera.camera.DeviceDiagnosticsReport
import com.nokt.camera.ui.components.GlassPill
import com.nokt.camera.ui.components.RangefinderCard
import com.nokt.camera.ui.theme.NoktColors
import com.nokt.camera.ui.theme.NoktTextStyles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun DiagnosticsScreen(
    diagnostics: CameraDiagnostics,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var report by remember { mutableStateOf<DeviceDiagnosticsReport?>(null) }

    LaunchedEffect(Unit) {
        report = withContext(Dispatchers.Default) {
            diagnostics.collectReport()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NoktColors.BackgroundPure)
            .safeDrawingPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = NoktColors.TextPrimary
                    )
                }
                Text(
                    text = "CAMERA2 DIAGNOSTICS",
                    style = NoktTextStyles.SectionHeader,
                    color = NoktColors.TextPrimary
                )
            }

            report?.let { current ->
                GlassPill(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Reticle Diagnostics", current.toPlainText()))
                        Toast.makeText(context, "Diagnostics report copied", Toast.LENGTH_SHORT).show()
                    },
                    selected = true
                ) {
                    Icon(
                        imageVector = Icons.Filled.ContentCopy,
                        contentDescription = "Copy Report",
                        tint = NoktColors.TextPrimary
                    )
                    Text(
                        text = "COPY REPORT",
                        style = NoktTextStyles.TelemetrySmall,
                        color = NoktColors.TextPrimary
                    )
                }
            }
        }

        HorizontalDivider(thickness = 0.75.dp, color = NoktColors.BorderHairline)

        val currentReport = report
        if (currentReport == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Probing Camera2 HAL & OpenGL ES 3.0...",
                    style = NoktTextStyles.Telemetry,
                    color = NoktColors.TextSecondary
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item { Spacer(modifier = Modifier.height(4.dp)) }

                item {
                    RangefinderCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "DEVICE & GRAPHICS",
                                style = NoktTextStyles.SectionHeader,
                                color = NoktColors.TextSecondary
                            )
                            DiagRow("Device", "${currentReport.deviceManufacturer} ${currentReport.deviceModel}")
                            DiagRow("Android", "${currentReport.androidVersion} (API ${currentReport.sdkInt})")
                            DiagRow("Build", "v${currentReport.appVersion} (${currentReport.distributionChannel})")
                            DiagRow("GPU", currentReport.gpu.renderer)
                            DiagRow("GL Vendor", currentReport.gpu.vendor)
                            DiagRow("Max 2D / 3D Tex", "${currentReport.gpu.maxTextureSize} / ${currentReport.gpu.max3dTextureSize}")
                        }
                    }
                }

                items(currentReport.cameras, key = { it.cameraId }) { cam ->
                    CameraDiagCard(cam)
                }

                item { Spacer(modifier = Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun CameraDiagCard(cam: CameraCapabilities) {
    RangefinderCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "CAMERA ${cam.cameraId} · ${cam.lensFacing.label.uppercase(Locale.US)}",
                    style = NoktTextStyles.SectionHeader,
                    color = NoktColors.TextPrimary
                )
                Text(
                    text = cam.hardwareLevel.label,
                    style = NoktTextStyles.TelemetrySmall,
                    color = if (cam.hardwareLevel.name in setOf("FULL", "LEVEL_3")) {
                        NoktColors.AccentFocusMint
                    } else {
                        NoktColors.AccentManualAmber
                    }
                )
            }
            HorizontalDivider(thickness = 0.75.dp, color = NoktColors.BorderHairline)
            DiagRow(
                "Optics",
                String.format(
                    Locale.US,
                    "%.2fmm (%dmm eq) · f/%.1f · OIS %s",
                    cam.focalLengthMm,
                    cam.focalLength35mmEq,
                    cam.aperture,
                    if (cam.supportsOis) "YES" else "NO"
                )
            )
            DiagRow(
                "Zoom Ratio",
                String.format(
                    Locale.US,
                    "%.2fx – %.2fx (API30+: %s)",
                    cam.zoomRatioRange.start,
                    cam.zoomRatioRange.endInclusive,
                    cam.supportsZoomRatioControl
                )
            )
            DiagRow(
                "Manual Sensor",
                if (cam.supportsManualSensor) {
                    "ISO ${cam.isoRange?.lower}–${cam.isoRange?.upper}"
                } else {
                    "Unsupported (AE/EV fallback)"
                }
            )
            DiagRow(
                "Manual Focus",
                if (cam.supportsManualFocus) {
                    String.format(Locale.US, "Yes (%.2f diopters)", cam.minFocusDistanceDiopters)
                } else {
                    "Fixed Focus"
                }
            )
            DiagRow(
                "RAW (DNG)",
                if (cam.supportsRaw) {
                    "Supported (${cam.optimalRawSize?.width}x${cam.optimalRawSize?.height})"
                } else {
                    "Unsupported"
                }
            )
            DiagRow("Optimal JPEG", "${cam.optimalJpegSize.width}x${cam.optimalJpegSize.height}")
            DiagRow("Preview Stream", "${cam.optimalPreviewSize.width}x${cam.optimalPreviewSize.height}")
            if (cam.physicalCameraIds.isNotEmpty()) {
                DiagRow("Physical IDs", cam.physicalCameraIds.joinToString(", "))
            }
            Text(
                text = cam.capabilityNames.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = NoktColors.TextTertiary
            )
        }
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = NoktColors.TextSecondary
        )
        Text(
            text = value,
            style = NoktTextStyles.Telemetry,
            color = NoktColors.TextPrimary
        )
    }
}
