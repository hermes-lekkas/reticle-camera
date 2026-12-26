# Reticle Camera

An Android camera, film simulation, and darkroom editing application built with Kotlin, Jetpack Compose, Camera2, and OpenGL ES 3.0.

- **Application ID**: `com.reticle.camera`
- **Version**: `2.0.0` (`versionCode = 2`)
- **SDK Support**: `minSdk 26` · `targetSdk 35` · `compileSdk 35`

## Features

- **Camera Modes**: `Photo`, `Portrait`, `Night`, `Long Exp`, `Pro`, `Video`, `Slo-Mo`, `Time-Lapse`, `Filters`, and `Lab`.
- **Real-Time OpenGL ES 3.0 Viewfinder & Processing**:
  - 14 bundled `.cube` 3D LUT assets (`amber_400`, `bleach_bypass`, `classic_chrome`, `emerald_cine`, `kodachrome_64`, `nocturne`, `noir_infrared`, `nokt_authentic`, `nokt_mono_hc`, `nokt_mono_soft`, `nokt_vibrant`, `nordic_cool`, `portra_160`, `vivid_travel`) plus custom `.cube` LUT imports.
  - Film grain, halation, vignette, anamorphic lens options, computational photo engine, and GL video recording/transcoding.
  - On-device ML Kit selfie segmentation (`PortraitBokehProcessor`) and QR frame scanning (`QrFrameScanner`).
- **Pro Tools & Viewfinder HUD**:
  - Manual controls, focus peaking, zebra, false color IRE, live histogram, spirit level, AEB bracketing, RAW capture, camera memory banks, and film recipes.
- **v2.0 Pro-Grade Image Quality Engine** (see `docs/PRO_GRADE_OVERHAUL.md`):
  - **Pristine Pipeline**: bit-perfect, zero-generation-loss saving of the ISP's original file whenever no look/effect is active.
  - **Ultra HDR stills** (10-bit gainmap, Android 14+ capable hardware) with automatic fallback to JPEG.
  - **HEIF/HEIC output** for processed shots (API 28+) alongside JPEG/WebP/PNG.
  - **Configurable JPEG quality** (92/96/100) for both on-sensor capture and re-encode.
  - **Deeper night stacks** (6/8 frames) armed with an EV-matched **Post-RAW sensitivity boost** for cleaner shadows.
  - **Lens distortion correction** (`DISTORTION_CORRECTION_MODE_HIGH_QUALITY`, API 28+).
- **CI/CD**: GitHub Actions builds debug/release APKs and Play/direct AABs on every push; tagging `v*` publishes a GitHub Release with the artifacts attached.
- **Darkroom Lab & Optical EXIF Frames**:
  - Post-capture editing (`Look`, `Tone`, `Color`, `Effects`, `Crop`, `Export`) and EXIF telemetry frame templates (`Classic White`, `Darkroom Black`, `Gallery Polaroid`, `Minimal Stamp`).
- **System Integration**:
  - In-app `ReticleGalleryScreen`, Quick Settings tile (`ReticleQuickTileService`), volume-button shutter, and launcher shortcuts (`Pro Mode`, `Video Mode`, `Reticle Lab`, `Gallery`).

## Tech Stack

- **UI**: Jetpack Compose (BOM `2025.02.00`), Material 3
- **Camera & Sensors**: Android Camera2 API, `ExifInterface`
- **Graphics & Video**: OpenGL ES 3.0, custom GLSL shaders, `.cube` 3D LUT parser
- **ML**: Google ML Kit (`segmentation-selfie`, `barcode-scanning`)
- **Networking & Storage**: Ktor (`3.1.1` + OkHttp), Kotlinx Serialization, AndroidX DataStore, Google Tink (Android Keystore AES256-GCM encrypted license store)

## Project Structure

```text
.
├── app/
│   ├── build.gradle.kts
│   ├── proguard-rules.pro
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── assets/luts/              # Bundled .cube 3D LUT presets
│       │   ├── java/com/nokt/camera/
│       │   │   ├── camera/               # Camera2, lens repo, manual controls, sensors, QR
│       │   │   ├── di/                   # AppContainer
│       │   │   ├── frame/                # EXIF metadata & optical frame compositor
│       │   │   ├── gl/                   # OpenGL renderer, shaders, LUTs, video & bokeh
│       │   │   ├── licensing/            # Polar.sh client & Tink encrypted license store
│       │   │   ├── storage/              # DataStore settings, MediaStore, custom LUTs, recipes
│       │   │   └── ui/                   # Viewfinder, Lab, Gallery, Settings, Diagnostics
│       │   └── res/
│       └── test/java/com/nokt/camera/    # Unit tests
├── gradle/libs.versions.toml
├── scripts/setup_polar.py                # Optional Polar.sh product/checkout helper
├── build.gradle.kts
└── settings.gradle.kts
```

## Build Configuration

### Prerequisites

- JDK 17
- Android SDK Platform 35 (`compileSdk = 35`)

Create a `local.properties` file in the project root (ignored by Git):

```properties
sdk.dir=/path/to/Android/Sdk

# Optional Polar.sh client identifiers
# polar.org.id=
# polar.benefit.id=
# polar.checkout.url=
```

For signed release builds, create an optional `keystore.properties` file (also ignored by Git) with `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`.

### Product Flavors

- **`direct`**: `ALLOW_EXTERNAL_CHECKOUT = true`, `DISTRIBUTION_CHANNEL = "direct"`
- **`play`**: `ALLOW_EXTERNAL_CHECKOUT = false`, `DISTRIBUTION_CHANNEL = "play"`

### Build & Test Commands

```bash
# Run unit tests
./gradlew testDirectDebugUnitTest

# Build APKs / Play Store AAB
./gradlew assembleDirectDebug
./gradlew assembleDirectRelease
./gradlew bundlePlayRelease
```

### Polar.sh Setup (Optional)

`scripts/setup_polar.py` configures the "Reticle Pro" product and license key benefit in Polar.sh using `POLAR_ACCESS_TOKEN` and writes only public client identifiers into `local.properties`:

```bash
POLAR_ACCESS_TOKEN=polar_oat_... python3 scripts/setup_polar.py
```
