package com.nokt.camera.ui.lab

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.nokt.camera.frame.FrameTemplate
import com.nokt.camera.ui.theme.NoktColors
import com.nokt.camera.ui.theme.NoktTextStyles

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FramePickerSheet(
    selectedTemplate: FrameTemplate,
    photographerSignature: String,
    isProUnlocked: Boolean,
    onSelectTemplate: (FrameTemplate) -> Unit,
    onUpdateSignature: (String) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = NoktColors.SurfaceElevated,
        contentColor = NoktColors.TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "OPTICAL EXIF FRAMES",
                style = NoktTextStyles.SectionHeader,
                color = NoktColors.TextPrimary
            )
            Text(
                text = "Prints authentic camera optics, focal length, and exposure metadata.",
                style = MaterialTheme.typography.bodySmall,
                color = NoktColors.TextSecondary
            )

            Spacer(modifier = Modifier.height(4.dp))

            FrameTemplate.entries.forEach { template ->
                val selected = template == selectedTemplate
                val locked = template.isPro && !isProUnlocked
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (selected) NoktColors.SurfaceInteractive else NoktColors.BackgroundPure
                        )
                        .border(
                            BorderStroke(
                                width = if (selected) 1.dp else 0.75.dp,
                                color = if (selected) NoktColors.TextPrimary else NoktColors.BorderHairline
                            ),
                            RoundedCornerShape(12.dp)
                        )
                        .clickable { onSelectTemplate(template) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = template.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            color = NoktColors.TextPrimary
                        )
                        Text(
                            text = template.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = NoktColors.TextSecondary
                        )
                    }

                    when {
                        locked -> Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = "Pro Frame",
                            tint = NoktColors.TextSilver,
                            modifier = Modifier.size(18.dp)
                        )
                        selected -> Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = "Selected",
                            tint = NoktColors.TextPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (isProUnlocked && selectedTemplate == FrameTemplate.ASYMMETRIC_POLAROID) {
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = photographerSignature,
                    onValueChange = onUpdateSignature,
                    label = { Text("Photographer Signature (e.g. Shot by Alex)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NoktColors.TextPrimary,
                        unfocusedBorderColor = NoktColors.BorderHairline,
                        focusedTextColor = NoktColors.TextPrimary,
                        unfocusedTextColor = NoktColors.TextPrimary,
                        focusedLabelColor = NoktColors.TextSecondary,
                        unfocusedLabelColor = NoktColors.TextSecondary
                    )
                )
            }
        }
    }
}
