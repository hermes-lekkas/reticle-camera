# Reticle Camera — Pro-Grade Image Quality Overhaul (v2.0)

This document is the engineering record of the v2.0 "pro-grade" overhaul: what was audited,
what evidence justified each change, and exactly how each enhancement is implemented.
Every change is grounded in the Android platform documentation and in the behavior of
first-party pro camera pipelines (Google Camera, Apple Camera/Halide-class apps).

---

## 1. Audit summary of v1.0.0

Reticle Camera 1.0.0 already shipped a strong pro foundation:

| Area | Already present in v1.0.0 |
| --- | --- |
| Capture pipeline | Full custom Camera2 controller, logical multi-camera, `CONTROL_ZOOM_RATIO`, quad-bayer `SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION` (48–200 MP), OIS, preview EIS (API 33+) |
| ISP quality keys | `NOISE_REDUCTION/EDGE/ABERRATION/HOT_PIXEL/SHADING/TONEMAP_MODE` HIGH_QUALITY on stills |
| Manual controls | Manual ISO/shutter/WB (Kelvin→RGGB gains)/focus, AE compensation, AE/AF lock, 180° shutter lock, tap-to-focus with precapture |
| Computational | GPU Deep Fusion low-light stack, Smart HDR 2-frame fusion, AEB bracketing |
| RAW | RAW_SENSOR + DNGCreator (RAW and RAW+JPEG) |
| Monitoring | Luma/RGB histogram, luma waveform, zebra, false-color IRE, focus peaking, spirit level |
| Video | GL pipeline recording, H.264/HEVC to 8K, 50 Mbps tier, log profile |

### Gaps found (the "why" of this overhaul)

1. **Every photo suffered a JPEG decode → GPU pass → re-encode at quality 95** — even with no
   look applied. This is a full generation-loss step (8-bit DCT re-quantization + chroma
   re-subsampling) on top of the ISP's own encode. Pro cameras never re-encode a file the user
   didn't ask to modify.
2. **No 10-bit HDR still capture.** Android 14 added `ImageFormat.JPEG_R` (Ultra HDR gainmap
   stills) for devices advertising 10-bit dynamic range support; the app never used it.
3. **No HEIF output.** Modern sensors produce 12–200 MP files; HEVC-in-HEIF halves size at
   equal or better quality vs JPEG.
4. **JPEG quality was hardcoded** (98 still / 97 burst / 95 re-encode) with no user control.
5. **Night stacks capped at 6 frames** and ignored `CONTROL_POST_RAW_SENSITIVITY_BOOST`, the
   classic first-party "exposure shift + post-RAW digital gain" low-light technique.
6. **`DISTORTION_CORRECTION_MODE` (API 28+) never requested** — ultra-wide auxiliary lenses and
   RAW workflows keep barrel distortion that the ISP could correct.

---

## 2. What v2.0 implements

### 2.1 Pristine Pipeline (bit-perfect capture) — *the headline quality fix*

- **What:** When no pixel-modifying look is active (no LUT, grain, halation, bokeh, anamorphic
  desqueeze, non-native aspect crop, optical frame, front-mirror) the ISP's original JPEG
  payload is persisted **byte-for-byte**. Zero decode, zero re-encode, zero generation loss.
- **Where:** `PristineCapturePolicy` (pure, unit-tested decision function) +
  `ViewfinderViewModel.processAndSaveCapture` + `MediaStoreSaver.saveJpegBytes`.
- **Design notes:** Subtle auto-enhancements (default vignette, base sharpening) are treated as
  non-blocking: in pristine mode they are skipped because the user never explicitly requested
  them — this mirrors how first-party cameras behave when no look is engaged. Any *explicit*
  look routes through the full GPU pipeline exactly as before. GPS geotagging remains available
  (metadata-only EXIF append; the JPEG bitstream is untouched). EXIF-stripping (privacy)
  intentionally disqualifies pristine because it requires a metadata rewrite.
- **Default:** ON.

### 2.2 Ultra HDR stills (10-bit, gainmap)

- **What:** On Android 14+ devices with `REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT`
  and non-empty `JPEG_R` output sizes, the still-capture `ImageReader` is created with
  `ImageFormat.JPEG_R`. Captures become 10-bit HDR Ultra HDR images (backward-compatible JPEG
  base + gainmap), saved bit-perfect by the Pristine Pipeline.
- **Where:** `CameraCapabilities.supportsUltraHdr` probe, `Camera2Controller` session builder,
  `setUltraHdrStillCapture()`.
- **Fallbacks:** automatically disabled for RAW modes, MAX-resolution pixel mode, unsupported
  hardware, and if an OEM HAL rejects the JPEG_R stream combo (sticky per-session fallback
  rebuilds with standard JPEG — zero user-facing failure).

### 2.3 HEIF/HEIC output for processed shots

- **What:** When a look *does* require re-encoding, output can now be HEIF
  (HEVC intra, via `androidx.heifwriter`) — roughly half the size of JPEG at equal quality.
- **Where:** `ProOutputFormat` setting, `MediaStoreSaver.encodeHeif`, Lab export picker also
  gains HEIC (silently normalized to JPEG on API < 28).
- **Note:** HEIF carries no EXIF in this path (library limitation); JPEG output keeps full EXIF.

### 2.4 Configurable JPEG quality (sensor + re-encode)

- **What:** New `JpegQualityPreset` (92 / 96 / 100) drives both
  `CaptureRequest.JPEG_QUALITY` (what the ISP encodes on-sensor, previously hardcoded 98/97)
  and the re-encode quality of processed shots (previously hardcoded 95). Default: 100.
- **Where:** `Camera2Controller.setJpegQualityPreset`, `MediaStoreSaver.saveBitmap(quality=…)`.

### 2.5 Deeper night stacks + Post-RAW sensitivity boost

- **What:**
  - Night stack depth is now user-selectable (6 or 8 frames); the GPU stacker was generalized
    to N frames with bounded memory (never more than 3 full-res bitmaps live).
  - Night bursts are armed with `CONTROL_POST_RAW_SENSITIVITY_BOOST` (capped at 4x) paired with
    a **matched negative AE compensation** so midtones stay metered: shadows are amplified
    inside the ISP's higher-bit-depth pipeline *after* on-sensor noise reduction instead of
    after 8-bit JPEG quantization — the same exposure-shift + digital-gain trick first-party
    night modes use. Highlights keep their headroom.
- **Where:** `Camera2Controller.applyControlsToBuilder`, `ComputationalPhotoEngine.fuseNightStack`,
  `NightStackDepth` setting.

### 2.6 Lens distortion correction

- **What:** `DISTORTION_CORRECTION_MODE_HIGH_QUALITY` on stills, `FAST` on preview, `OFF` when
  the user disables it — critical geometry fix for ultra-wide auxiliaries and RAW-first
  workflows on API 28+.
- **Where:** capability probe `supportsDistortionCorrection` + request-key wiring.

### 2.7 Engineering & delivery

- Version 2.0.0 (`versionCode 2`).
- New unit tests: `ProQualityPolicyTest` (15 tests covering the pristine decision matrix,
  quality presets, stack depth bounds).
- **CI/CD:** `.github/workflows/android-build.yml` runs unit tests and builds debug APK,
  release APK and both AABs on every push/PR; pushing a `v*` tag publishes a GitHub Release
  with the APK + AABs attached automatically.

---

## 3. Settings reference (Settings → IMAGE QUALITY ENGINE)

| Setting | Values | Default | Effect |
| --- | --- | --- | --- |
| Pristine Pipeline | on/off | on | Bit-perfect save when no look is active |
| Ultra HDR Stills | on/off | on | 10-bit gainmap stills (Android 14+ capable devices) |
| Output Format (Processed) | JPEG / HEIF | JPEG | Container for re-encoded shots |
| JPEG Quality | 92 / 96 / 100 | 100 | Sensor encode + re-encode quality |
| Night Stack Depth | 6f / 8f | 6f | Deep Fusion burst frame count |
| Night ISO Boost | on/off | on | Post-RAW gain, EV-matched |
| Lens Distortion Correction | on/off | on | ISP geometry correction (API 28+) |

---

## 4. Verification

- `./gradlew testDirectDebugUnitTest` — all unit tests including the new policy matrix.
- `./gradlew assembleDirectDebug assembleDirectRelease bundleDirectRelease bundlePlayRelease`.
- CI reproduces the full matrix on every push (see workflow above).

## 5. Future roadmap (not in this drop)

1. RAW-domain multi-frame night fusion (fuse before the 8-bit JPEG boundary).
2. ZSL via `TEMPLATE_ZERO_SHUTTER_LAG` + reprocess sessions where the HAL supports
   `PRIVATE_REPROCESSING`.
3. 10-bit HLG/PQ video via `DynamicRangeProfiles` (API 33+) and `COLOR_PROFILE` requests.
4. Photo intervalometer (star-trail stacking) building on the generalized stacker.
5. Focus bracketing / macro stacking.
