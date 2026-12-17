package com.nokt.camera.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val NoktDarkColorScheme = darkColorScheme(
    primary = NoktColors.TextPrimary,
    onPrimary = NoktColors.BackgroundPure,
    secondary = NoktColors.TextSilver,
    onSecondary = NoktColors.BackgroundPure,
    tertiary = NoktColors.TextSecondary,
    onTertiary = NoktColors.BackgroundPure,
    background = NoktColors.BackgroundPure,
    onBackground = NoktColors.TextPrimary,
    surface = NoktColors.SurfaceElevated,
    onSurface = NoktColors.TextPrimary,
    surfaceVariant = NoktColors.SurfaceInteractive,
    onSurfaceVariant = NoktColors.TextSecondary,
    outline = NoktColors.BorderHairline,
    outlineVariant = NoktColors.BorderHairline,
    error = NoktColors.TextSilver,
    onError = NoktColors.BackgroundPure
)

@Composable
fun NoktTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NoktDarkColorScheme,
        typography = NoktTypography,
        content = content
    )
}
