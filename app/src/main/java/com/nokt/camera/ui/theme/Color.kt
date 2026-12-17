package com.nokt.camera.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * ColorOS 17 Living Flow + Hasselblad Master Palette:
 * Deep layered obsidian charcoal & smoked frosted glass (zero harsh yellow/gold),
 * crisp luminous white active states, ColorOS 17 signature blue switches,
 * Cinema Crimson for video recording, and restrained Hasselblad Ember strictly for optical needles.
 */
object NoktColors {
    val BackgroundPure = Color(0xFF000000)         // Pure true AMOLED black (pixels completely off on OLED)
    val BackgroundCamera = Color(0xFF000000)       // Seamless pure AMOLED viewfinder chrome canvas
    val SurfaceElevated = Color(0xFF0D0D10)        // Layered ColorOS 17 card surface over pure black
    val SurfaceInteractive = Color(0xFF17171C)     // Interactive pill / chip fill
    val SurfaceActive = Color(0xFF26262E)          // Elevated active segment
    val BorderHairline = Color(0x18FFFFFF)         // Whisper-thin specular edge
    val BorderActive = Color(0x4DFFFFFF)

    val TextPrimary = Color(0xFFFFFFFF)
    val TextSilver = Color(0xFFD4D4DC)
    val TextSecondary = Color(0xFF90909A)
    val TextTertiary = Color(0xFF5A5A64)

    // ColorOS 17 + Hasselblad Master Hardware Accents
    val AccentOpticalRed = Color(0xFFFF3B30)       // Cinema Record Crimson (REC dot & Video shutter)
    val AccentManualAmber = Color(0xFFFF6B2B)      // Restrained Hasselblad Ember (optical needle, AE/AF lock, manual dot)
    val AccentPrimary = Color(0xFFFFFFFF)          // Crisp Luminous White (active mode, active zoom, active tabs)
    val AccentColorOsBlue = Color(0xFF2B7FFF)      // ColorOS 17 signature switch / active control accent
    val AccentFocusMint = Color(0xFF30D158)        // Level snap / license active

    // ColorOS 17 Liquid Glass Materials
    val GlassSurface = Color(0x8A17171D)
    val GlassSurfaceElevated = Color(0xB81E1E26)
    val GlassSurfaceActive = Color(0xD92E2E38)
    val GlassBorder = Color(0x22FFFFFF)
    val GlassBorderActive = Color(0x5EFFFFFF)
    val ScrimDark = Color(0xCC060608)

    val LiquidGlassSpecularBorder: Brush = Brush.verticalGradient(
        colors = listOf(
            Color(0x3BFFFFFF),
            Color(0x0CFFFFFF),
            Color(0x18FFFFFF)
        )
    )

    val LiquidGlassFill: Brush = Brush.verticalGradient(
        colors = listOf(
            Color(0x9623232B),
            Color(0x8214141A)
        )
    )

    val LiquidGlassActiveFill: Brush = Brush.verticalGradient(
        colors = listOf(
            Color(0xDC383844),
            Color(0xC823232B)
        )
    )
}
