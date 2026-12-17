package com.nokt.camera.ui.components

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nokt.camera.R
import com.nokt.camera.ui.theme.NoktColors

@Composable
fun PermissionGateScreen(
    permanentlyDenied: Boolean,
    onRequestPermission: () -> Unit,
    onOpenLab: () -> Unit
) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NoktColors.BackgroundPure)
            .safeDrawingPadding()
            .padding(horizontal = 28.dp, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Spacer(modifier = Modifier.height(8.dp))

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            // Authentic photorealistic Reticle lens icon (replaces synthetic drawn circles)
            Image(
                painter = painterResource(id = R.drawable.ic_launcher_foreground),
                contentDescription = "Reticle Camera",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(116.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .border(0.75.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(28.dp))
            )

            Spacer(modifier = Modifier.height(28.dp))

            Text(
                text = "Welcome to Reticle Camera",
                style = MaterialTheme.typography.displaySmall,
                color = NoktColors.TextPrimary,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = if (permanentlyDenied) {
                    "Camera access is disabled in Android Settings. Enable Camera permission to launch the live 3D LUT viewfinder."
                } else {
                    "Real-time 3D LUT color science, Photonic HDR & Deep Fusion, and tactile manual optics—100% on-device."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = NoktColors.TextSecondary,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(32.dp))

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                OnboardingFeatureRow(
                    icon = Icons.Filled.CameraAlt,
                    title = "Simple & Pro Camera Modes",
                    subtitle = "Effortless everyday capture or full cinema manual controls in one tap."
                )
                OnboardingFeatureRow(
                    icon = Icons.Filled.Tune,
                    title = "Live OpenGL ES 3.0 3D LUTs",
                    subtitle = "Preview film stocks, portrait bokeh, and Smart HDR directly on your sensor."
                )
                OnboardingFeatureRow(
                    icon = Icons.Filled.Lock,
                    title = "Private by Design",
                    subtitle = "Zero cloud uploads. Every photo and video stays directly in DCIM/Reticle."
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = {
                    if (permanentlyDenied) {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)
                        )
                        context.startActivity(intent)
                    } else {
                        onRequestPermission()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color.Black
                )
            ) {
                Text(
                    text = if (permanentlyDenied) "Open Android Settings" else "Continue",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(NoktColors.LiquidGlassFill)
                    .border(0.65.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(999.dp))
                    .clickable(onClick = onOpenLab),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Open Darkroom Lab",
                    style = MaterialTheme.typography.labelMedium,
                    color = NoktColors.TextSilver
                )
            }
        }
    }
}

@Composable
private fun OnboardingFeatureRow(
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(NoktColors.SurfaceInteractive)
                .border(0.6.dp, NoktColors.BorderHairline, RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(19.dp)
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = Color.White)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = NoktColors.TextSecondary)
        }
    }
}
