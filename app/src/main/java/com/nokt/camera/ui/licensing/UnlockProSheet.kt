package com.nokt.camera.ui.licensing

import android.net.Uri
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FilterFrames
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nokt.camera.BuildConfig
import com.nokt.camera.R
import com.nokt.camera.licensing.LicenseActionOutcome
import com.nokt.camera.licensing.LicenseRepository
import com.nokt.camera.ui.components.RangefinderCard
import com.nokt.camera.ui.theme.NoktColors
import com.nokt.camera.ui.theme.NoktTextStyles
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnlockProSheet(
    licenseRepository: LicenseRepository,
    triggeredFeature: String?,
    prefillKey: String?,
    autoActivate: Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val entitlements by licenseRepository.entitlements.collectAsState()
    val record by licenseRepository.licenseRecord.collectAsState()

    var keyInput by remember(prefillKey) { mutableStateOf(prefillKey.orEmpty()) }
    var showKeyEntry by remember(prefillKey) { mutableStateOf(!prefillKey.isNullOrBlank() || !BuildConfig.ALLOW_EXTERNAL_CHECKOUT) }
    var isBusy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    LaunchedEffect(prefillKey, autoActivate) {
        if (autoActivate && !prefillKey.isNullOrBlank() && !entitlements.isPro) {
            isBusy = true
            when (val outcome = licenseRepository.activate(prefillKey)) {
                is LicenseActionOutcome.Success -> {
                    statusMessage = outcome.message
                    isError = false
                }
                is LicenseActionOutcome.Error -> {
                    statusMessage = outcome.message
                    isError = true
                }
            }
            isBusy = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = NoktColors.SurfaceElevated,
        contentColor = NoktColors.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp)
                .padding(bottom = 30.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Flagship Apple App Store–style Hero Header with Reticle Lens Emblem
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_launcher_foreground),
                        contentDescription = "Reticle Pro",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .border(0.65.dp, NoktColors.LiquidGlassSpecularBorder, RoundedCornerShape(13.dp))
                    )
                    Column {
                        Text(
                            text = if (entitlements.isPro) "Reticle Pro Active" else "Reticle Pro",
                            style = MaterialTheme.typography.headlineSmall.copy(fontSize = 20.sp),
                            color = Color.White
                        )
                        Text(
                            text = if (entitlements.isPro) "Lifetime License Unlocked" else "One-time purchase · Zero subscriptions",
                            style = MaterialTheme.typography.bodySmall,
                            color = NoktColors.TextSecondary
                        )
                    }
                }

                if (!entitlements.isPro) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0x24FFFFFF))
                            .border(0.65.dp, Color(0x4DFFFFFF), RoundedCornerShape(999.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = "€3.99",
                            style = NoktTextStyles.DialValue.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                            color = Color.White
                        )
                    }
                }
            }

            if (!entitlements.isPro && !triggeredFeature.isNullOrBlank()) {
                Text(
                    text = "$triggeredFeature is included in Reticle Pro.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NoktColors.TextSilver
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ProBenefitRow(Icons.Filled.AutoAwesome, "All 14 cinema 3D LUTs & unlimited .cube imports")
                ProBenefitRow(Icons.Filled.CameraAlt, "RAW (DNG) + LUT capture & Virtual ND Long Exposure")
                ProBenefitRow(Icons.Filled.Movie, "Cinema A→B Rack Focus, Flat Log & Anamorphic De-Squeeze")
                ProBenefitRow(Icons.Filled.Tune, "Focus Peaking, False Color IRE, Waveform & C1–C3 Banks")
                ProBenefitRow(Icons.Filled.FilterFrames, "All 4 Optical EXIF frames, custom signature & Batch Lab")
            }

            if (entitlements.isPro && record != null) {
                RangefinderCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = NoktColors.AccentFocusMint, modifier = Modifier.size(16.dp))
                            Text("License Activated on This Device", style = MaterialTheme.typography.titleSmall, color = Color.White)
                        }
                        Text("Key: ${maskLicenseKey(record!!.licenseKey)}", style = NoktTextStyles.Telemetry, color = NoktColors.TextSecondary)
                    }
                }

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            isBusy = true
                            when (val outcome = licenseRepository.deactivate()) {
                                is LicenseActionOutcome.Success -> { statusMessage = outcome.message; isError = false }
                                is LicenseActionOutcome.Error -> { statusMessage = outcome.message; isError = true }
                            }
                            isBusy = false
                        }
                    },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(0.75.dp, NoktColors.BorderHairline),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = NoktColors.TextSilver)
                ) {
                    Text("Deactivate This Device (Transfer License)", style = MaterialTheme.typography.labelMedium)
                }
            } else {
                if (BuildConfig.ALLOW_EXTERNAL_CHECKOUT) {
                    Button(
                        onClick = {
                            val url = BuildConfig.POLAR_CHECKOUT_URL.trim()
                            if (url.isEmpty()) {
                                Toast.makeText(
                                    context,
                                    "Configure polar.checkout.url in local.properties to launch Polar.sh checkout (€3.99).",
                                    Toast.LENGTH_LONG
                                ).show()
                            } else {
                                runCatching {
                                    CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(url))
                                }.onFailure {
                                    Toast.makeText(context, "Unable to open browser", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)
                    ) {
                        Text(
                            text = "Unlock Reticle Pro — €3.99",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    }

                    Text(
                        text = if (showKeyEntry) "Hide license key entry" else "Already have a license key? Activate here",
                        style = MaterialTheme.typography.labelMedium,
                        color = NoktColors.TextSecondary,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .clickable { showKeyEntry = !showKeyEntry }
                            .padding(vertical = 4.dp)
                    )
                }

                AnimatedVisibility(visible = showKeyEntry) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = keyInput,
                            onValueChange = { keyInput = it },
                            placeholder = { Text("RETICLE-XXXX-XXXX-XXXX", style = NoktTextStyles.Telemetry) },
                            leadingIcon = { Icon(Icons.Filled.Key, contentDescription = null, tint = NoktColors.TextSecondary) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = NoktTextStyles.Telemetry,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color.White,
                                unfocusedBorderColor = NoktColors.BorderHairline,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            )
                        )

                        Button(
                            onClick = {
                                scope.launch {
                                    isBusy = true
                                    statusMessage = null
                                    when (val outcome = licenseRepository.activate(keyInput)) {
                                        is LicenseActionOutcome.Success -> { statusMessage = outcome.message; isError = false }
                                        is LicenseActionOutcome.Error -> { statusMessage = outcome.message; isError = true }
                                    }
                                    isBusy = false
                                }
                            },
                            enabled = !isBusy && keyInput.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NoktColors.SurfaceActive,
                                contentColor = Color.White,
                                disabledContainerColor = NoktColors.SurfaceInteractive,
                                disabledContentColor = NoktColors.TextTertiary
                            )
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                            } else {
                                Text("Activate License Key", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }

            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isError) NoktColors.AccentOpticalRed else NoktColors.AccentFocusMint
                )
            }
        }
    }
}

@Composable
private fun ProBenefitRow(icon: ImageVector, text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(NoktColors.SurfaceInteractive)
                .border(0.6.dp, NoktColors.BorderHairline, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
        }
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = NoktColors.TextSilver)
    }
}

private fun maskLicenseKey(key: String): String {
    val clean = key.trim()
    if (clean.length <= 8) return clean
    return "${clean.take(4)}••••${clean.takeLast(4)}"
}
