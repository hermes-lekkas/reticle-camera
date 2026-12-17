package com.nokt.camera.frame

enum class FrameTemplate(
    val displayName: String,
    val shortName: String,
    val description: String,
    val isPro: Boolean
) {
    NONE(
        displayName = "No Frame",
        shortName = "NONE",
        description = "Full-bleed image without border or stamp",
        isPro = false
    ),
    CLASSIC_WHITE(
        displayName = "Classic White",
        shortName = "WHITE",
        description = "Museum-white border with optical telemetry footer",
        isPro = false
    ),
    DARKROOM_BLACK(
        displayName = "Darkroom Black",
        shortName = "DARK",
        description = "Pure AMOLED black mat with silver monospace EXIF",
        isPro = true
    ),
    ASYMMETRIC_POLAROID(
        displayName = "Gallery Polaroid",
        shortName = "GALLERY",
        description = "Weighted print mat with custom photographer signature",
        isPro = true
    ),
    MINIMAL_CORNER_STAMP(
        displayName = "Minimal Stamp",
        shortName = "STAMP",
        description = "Borderless rangefinder date & lens corner imprint",
        isPro = true
    )
}
