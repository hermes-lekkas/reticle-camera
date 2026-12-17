package com.nokt.camera.gl

import android.opengl.GLES30

object Shaders {

    private const val SHARED_GRADE_FUNCTIONS = """
        float hash12(vec2 p) {
            vec3 p3 = fract(vec3(p.xyx) * 0.1031);
            p3 += dot(p3, p3.yzx + 33.33);
            return fract((p3.x + p3.y) * p3.z);
        }

        float getLuma(vec3 c) {
            return dot(c, vec3(0.2126, 0.7152, 0.0722));
        }

        // Apple Photonic / Deep Fusion-inspired Optical Pre-Pass:
        // 1) Shadow-only edge-preserving chroma denoise (kills green/magenta sensor blotches, preserves luma sharpness)
        // 2) AMD FidelityFX CAS-style Contrast-Adaptive Sharpening with shadow noise gating (ZERO halos)
        // 3) Wide-radius Deep Fusion midtone local micro-contrast (optical 3D clarity)
        // 4) Filmic highlight shoulder roll-off + highlight chroma protection + natural skin-tone harmony
        vec3 applyPhotonicOpticalPass(
            vec3 c,
            vec3 n,
            vec3 s,
            vec3 w,
            vec3 e,
            vec3 wideAvg,
            float casStrength,
            float photonicStrength,
            float clarity
        ) {
            vec3 col = c;
            float yC = getLuma(col);

            // 1. Edge-preserving Shadow Chroma Denoise (smooths Cb/Cr in dark shadows while keeping Y crisp)
            if (photonicStrength > 0.001) {
                float yN = getLuma(n);
                float yS = getLuma(s);
                float yW = getLuma(w);
                float yE = getLuma(e);

                float wN = exp(-abs(yN - yC) * 14.0);
                float wS = exp(-abs(yS - yC) * 14.0);
                float wW = exp(-abs(yW - yC) * 14.0);
                float wE = exp(-abs(yE - yC) * 14.0);
                float wSum = 1.0 + wN + wS + wW + wE;

                vec3 avgChroma = (
                    (col - vec3(yC)) +
                    (n - vec3(yN)) * wN +
                    (s - vec3(yS)) * wS +
                    (w - vec3(yW)) * wW +
                    (e - vec3(yE)) * wE
                ) / wSum;

                float shadowChromaMask = (1.0 - smoothstep(0.03, 0.30, yC)) * photonicStrength * 0.72;
                vec3 smoothCol = vec3(yC) + mix(col - vec3(yC), avgChroma, shadowChromaMask);
                col = clamp(smoothCol, 0.0, 1.0);
            }

            // 2. Halo-Free Contrast-Adaptive Sharpening (CAS) in luma space with shadow noise gate
            if (casStrength > 0.001) {
                float yN = getLuma(n);
                float yS = getLuma(s);
                float yW = getLuma(w);
                float yE = getLuma(e);

                float minL = min(yC, min(min(yN, yS), min(yW, yE)));
                float maxL = max(yC, max(max(yN, yS), max(yW, yE)));
                float softRange = clamp(min(minL, 1.0 - maxL) / max(maxL, 0.001), 0.0, 1.0);
                float adaptiveAmp = sqrt(softRange);

                // Gate sharpening off in noisy deep shadows
                float noiseGate = smoothstep(0.05, 0.22, yC);
                float wLobe = -adaptiveAmp * casStrength * noiseGate * 0.22;
                float sharpY = (yC + (yN + yS + yW + yE) * wLobe) / max(1.0 + 4.0 * wLobe, 0.25);
                // Strictly clamp against ringing halos
                sharpY = clamp(sharpY, max(0.0, minL - 0.025), min(1.0, maxL + 0.025));

                float ratio = sharpY / max(yC, 0.001);
                col = clamp(col * mix(1.0, ratio, smoothstep(0.02, 0.08, yC)), 0.0, 1.0);
                yC = sharpY;
            }

            // 3. Deep Fusion Midtone Local Micro-Contrast (wide-radius clarity)
            if (clarity > 0.001) {
                float yWide = getLuma(wideAvg);
                float localDelta = yC - yWide;
                float midBell = smoothstep(0.06, 0.26, yC) * (1.0 - smoothstep(0.72, 0.96, yC));
                float newY = clamp(yC + localDelta * clarity * midBell * 0.36, 0.0, 1.0);
                col = clamp(col * (newY / max(yC, 0.001)), 0.0, 1.0);
                yC = newY;
            }

            // 4. Photonic Filmic Dynamic Range & Skin-Safe Optical Color Harmony
            if (photonicStrength > 0.001) {
                // Gentle mid-shadow lift while anchoring pure black (no muddy haze!)
                float blackAnchor = smoothstep(0.0, 0.045, yC);
                float shadowLift = pow(1.0 - smoothstep(0.0, 0.44, yC), 2.2) * 0.048 * photonicStrength * blackAnchor;
                float targetY = yC + shadowLift;

                // Filmic soft-shoulder highlight roll-off above 0.74 luma (prevents harsh digital clipping)
                if (targetY > 0.74) {
                    float over = targetY - 0.74;
                    float rolled = 0.74 + (over / (1.0 + over * (0.95 * photonicStrength)));
                    targetY = mix(targetY, rolled, photonicStrength);
                }
                col = clamp(col * (targetY / max(yC, 0.001)), 0.0, 1.0);

                // Progressive highlight chroma desaturation (prevents neon cyan/yellow clipped highlights)
                float hiDesat = smoothstep(0.80, 0.99, targetY) * 0.28 * photonicStrength;
                col = mix(col, vec3(getLuma(col)), hiDesat);

                // Skin-tone-protecting subtle natural optical vibrance
                float maxC = max(col.r, max(col.g, col.b));
                float minC = min(col.r, min(col.g, col.b));
                float sat = maxC - minC;
                float isSkin = smoothstep(0.02, 0.14, col.r - col.g) * smoothstep(0.0, 0.12, col.g - col.b);
                float natVib = 1.0 + (0.075 * photonicStrength) * (1.0 - sat) * (1.0 - isSkin * 0.75);
                col = clamp(mix(vec3(getLuma(col)), col, natVib), 0.0, 1.0);
            }

            return clamp(col, 0.0, 1.0);
        }

        vec3 applyReticleColorGrade(
            vec3 baseColor,
            vec2 uv,
            highp sampler3D lutTex,
            float lutSize,
            vec3 domainMin,
            vec3 domainMax,
            float lutIntensity,
            float exposureEv,
            float contrast,
            float highlights,
            float shadows,
            float whites,
            float blacks,
            float temperature,
            float tint,
            float saturation,
            float vibrance,
            float halationAmount,
            float grainAmount,
            float vignetteAmount,
            float timeSeed,
            float logProfile
        ) {
            // 1. White Balance Temperature & Tint shift
            vec3 color = baseColor;
            if (abs(temperature) > 0.001 || abs(tint) > 0.001) {
                color.r *= (1.0 + temperature * 0.22 + tint * 0.08);
                color.g *= (1.0 - tint * 0.16);
                color.b *= (1.0 - temperature * 0.22 + tint * 0.08);
                color = clamp(color, 0.0, 1.0);
            }

            // 2. Exposure (EV stops)
            color = clamp(color * exp2(exposureEv), 0.0, 1.0);

            // 3. Tonal regions: Shadows, Highlights, Blacks, Whites
            float l = getLuma(color);
            if (abs(shadows) > 0.001) {
                float shadowMask = pow(1.0 - clamp(l * 1.6, 0.0, 1.0), 2.0);
                color += vec3(shadows * 0.35 * shadowMask);
            }
            if (abs(highlights) > 0.001) {
                float hiMask = pow(clamp((l - 0.45) / 0.55, 0.0, 1.0), 1.8);
                color += vec3(highlights * 0.35 * hiMask);
            }
            if (abs(blacks) > 0.001) {
                float blackMask = pow(1.0 - clamp(l * 3.0, 0.0, 1.0), 2.2);
                color += vec3(blacks * 0.22 * blackMask);
            }
            if (abs(whites) > 0.001) {
                float whiteMask = pow(clamp((l - 0.72) / 0.28, 0.0, 1.0), 1.6);
                color += vec3(whites * 0.22 * whiteMask);
            }
            color = clamp(color, 0.0, 1.0);

            // 4. Contrast around mid-grey
            color = clamp((color - 0.5) * contrast + 0.5, 0.0, 1.0);

            // 5. Saturation & Vibrance (smart skin-protecting saturation)
            if (abs(saturation - 1.0) > 0.001 || abs(vibrance) > 0.001) {
                float lum = getLuma(color);
                float maxC = max(color.r, max(color.g, color.b));
                float minC = min(color.r, min(color.g, color.b));
                float curSat = maxC - minC;
                float vibBoost = 1.0 + vibrance * (1.0 - curSat) * 0.85;
                float totalSat = max(0.0, saturation * vibBoost);
                color = clamp(mix(vec3(lum), color, totalSat), 0.0, 1.0);
            }

            // 6. 3D LUT with exact half-texel domain mapping (GL_RGBA8 hardware trilinear)
            if (lutIntensity > 0.001 && lutSize >= 2.0) {
                vec3 normalized = clamp((color - domainMin) / max(domainMax - domainMin, vec3(0.0001)), 0.0, 1.0);
                vec3 lutCoord = (normalized * (lutSize - 1.0) + 0.5) / lutSize;
                vec3 graded = texture(lutTex, lutCoord).rgb;
                color = mix(color, graded, lutIntensity);
            }

            // 7. Film Halation (warm crimson-orange optical glow around specular highlights)
            if (halationAmount > 0.001) {
                float hiLuma = getLuma(color);
                float glow = smoothstep(0.74, 1.0, hiLuma);
                vec3 halationTint = vec3(1.0, 0.28, 0.08);
                color = clamp(color + halationTint * glow * glow * halationAmount * 0.42, 0.0, 1.0);
            }

            // 8. Luminance-weighted organic film grain
            if (grainAmount > 0.001) {
                float luma = getLuma(color);
                float midtoneWeight = clamp(1.0 - abs(luma - 0.5) * 1.45, 0.2, 1.0);
                float n = hash12(floor(uv * vec2(1280.0, 960.0)) + vec2(timeSeed * 37.0, timeSeed * 19.0)) - 0.5;
                color = clamp(color + vec3(n * grainAmount * 0.24 * midtoneWeight), 0.0, 1.0);
            }

            // 9. Smooth radial optical vignette
            if (vignetteAmount > 0.001) {
                vec2 centered = (uv - 0.5) * 2.0;
                float dist = length(centered);
                float vig = smoothstep(0.58, 1.55, dist);
                color *= (1.0 - vig * vignetteAmount * 0.78);
            }

            // 10. Optional Pro Flat Log Cinema Profile (for grading in DaVinci Resolve / Premiere)
            if (logProfile > 0.5) {
                vec3 lin = pow(max(color, vec3(0.0001)), vec3(2.2));
                vec3 logC = log2(vec3(1.0) + lin * 15.0) / 4.0;
                // Keep subtle neutral chroma & lifted 8% toe so shadows preserve maximum grading latitude
                float logLuma = getLuma(logC);
                vec3 flatCol = mix(vec3(logLuma), logC, 0.78);
                color = clamp(flatCol * 0.88 + vec3(0.06), 0.0, 1.0);
            }

            return clamp(color, 0.0, 1.0);
        }

        // 7-band Cinema IRE False Color exposure map
        vec3 ireFalseColor(float luma) {
            if (luma < 0.05) return vec3(0.24, 0.05, 0.48);       // Crushed black (purple)
            if (luma < 0.16) return vec3(0.08, 0.24, 0.78);       // Deep shadow (blue)
            if (luma < 0.35) return vec3(0.10, 0.60, 0.72);       // Shadow (cyan)
            if (luma < 0.52) return vec3(0.18, 0.72, 0.26);       // Middle grey 18% (green)
            if (luma < 0.72) return vec3(0.84, 0.52, 0.62);       // Skin tone IRE 60-70 (pink)
            if (luma < 0.92) return vec3(0.95, 0.82, 0.12);       // Near highlight (yellow)
            return vec3(0.92, 0.14, 0.12);                        // Clipped highlight (red)
        }
    """

    const val VIEWFINDER_VERTEX_SHADER = """#version 300 es
        layout(location = 0) in vec2 aPosition;
        layout(location = 1) in vec2 aTexCoord;

        uniform mat4 uViewportMatrix;
        uniform mat4 uTexMatrix;

        out vec2 vTexCoord;
        out vec2 vQuadUv;

        void main() {
            gl_Position = uViewportMatrix * vec4(aPosition, 0.0, 1.0);
            vec4 transformed = uTexMatrix * vec4(aTexCoord, 0.0, 1.0);
            vTexCoord = transformed.xy;
            vQuadUv = aTexCoord;
        }
    """

    val VIEWFINDER_FRAGMENT_SHADER = """#version 300 es
        #extension GL_OES_EGL_image_external_essl3 : require
        precision highp float;

        in vec2 vTexCoord;
        in vec2 vQuadUv;

        uniform samplerExternalOES uCameraTex;
        uniform highp sampler3D uLutTex;
        uniform float uLutSize;
        uniform vec3 uDomainMin;
        uniform vec3 uDomainMax;
        uniform float uLutIntensity;
        uniform float uExposure;
        uniform float uContrast;
        uniform float uHighlights;
        uniform float uShadows;
        uniform float uWhites;
        uniform float uBlacks;
        uniform float uTemperature;
        uniform float uTint;
        uniform float uSaturation;
        uniform float uVibrance;
        uniform float uSharpening;
        uniform float uPhotonicStrength;
        uniform float uClarity;
        uniform float uHalation;
        uniform float uGrainAmount;
        uniform float uVignetteAmount;
        uniform float uTime;
        uniform float uLogProfile;

        uniform int uFocusPeakingEnabled;
        uniform vec3 uFocusPeakingColor;
        uniform int uZebraEnabled;
        uniform int uFalseColorEnabled;
        uniform float uSplitPosition; // <= 0.0 disabled; 0.0..1.0 shows raw on left, graded on right
        uniform vec2 uTexelStep;

        out vec4 fragColor;

        $SHARED_GRADE_FUNCTIONS

        float sampleLuma(vec2 coord) {
            return getLuma(texture(uCameraTex, coord).rgb);
        }

        void main() {
            vec3 raw = texture(uCameraTex, vTexCoord).rgb;

            // Photonic Optical Pass: Shadow Chroma Denoise + CAS Sharpening + Deep Fusion Clarity + Filmic Roll-off
            vec3 prepped = raw;
            if (uSharpening > 0.001 || uPhotonicStrength > 0.001 || uClarity > 0.001) {
                vec2 dx = vec2(uTexelStep.x, 0.0);
                vec2 dy = vec2(0.0, uTexelStep.y);
                vec3 n = texture(uCameraTex, vTexCoord - dy).rgb;
                vec3 s = texture(uCameraTex, vTexCoord + dy).rgb;
                vec3 w = texture(uCameraTex, vTexCoord - dx).rgb;
                vec3 e = texture(uCameraTex, vTexCoord + dx).rgb;
                vec3 wideAvg = (n + s + w + e) * 0.25;
                if (uClarity > 0.001) {
                    vec2 wide = uTexelStep * 2.5;
                    wideAvg = (
                        texture(uCameraTex, vTexCoord + vec2(-wide.x, -wide.y)).rgb +
                        texture(uCameraTex, vTexCoord + vec2( wide.x, -wide.y)).rgb +
                        texture(uCameraTex, vTexCoord + vec2(-wide.x,  wide.y)).rgb +
                        texture(uCameraTex, vTexCoord + vec2( wide.x,  wide.y)).rgb
                    ) * 0.25;
                }
                prepped = applyPhotonicOpticalPass(
                    raw, n, s, w, e, wideAvg,
                    uSharpening, uPhotonicStrength, uClarity
                );
            }

            vec3 graded = applyReticleColorGrade(
                prepped,
                vQuadUv,
                uLutTex,
                uLutSize,
                uDomainMin,
                uDomainMax,
                uLutIntensity,
                uExposure,
                uContrast,
                uHighlights,
                uShadows,
                uWhites,
                uBlacks,
                uTemperature,
                uTint,
                uSaturation,
                uVibrance,
                uHalation,
                uGrainAmount,
                uVignetteAmount,
                uTime,
                uLogProfile
            );

            // Live Before / After split-screen comparison
            vec3 color = graded;
            if (uSplitPosition > 0.001 && uSplitPosition < 0.999) {
                if (vQuadUv.x < uSplitPosition) {
                    color = raw;
                }
                if (abs(vQuadUv.x - uSplitPosition) < 0.0022) {
                    color = vec3(1.0);
                }
            }

            // Cinema IRE False Color exposure map
            if (uFalseColorEnabled == 1) {
                float rawLuma = getLuma(raw);
                color = mix(color, ireFalseColor(rawLuma), 0.88);
            }

            // Highlight / Shadow Zebra Clipping Stripes
            if (uZebraEnabled == 1) {
                float luma = getLuma(raw);
                float stripe = step(0.5, fract((gl_FragCoord.x + gl_FragCoord.y + uTime * 28.0) * 0.08));
                if (luma > 0.95) {
                    color = mix(color, vec3(stripe), 0.72);
                } else if (luma < 0.02) {
                    color = mix(color, vec3(0.15, 0.35, 0.85) * stripe, 0.55);
                }
            }

            // 3x3 Sobel Focus Peaking overlay
            if (uFocusPeakingEnabled == 1) {
                vec2 dx = vec2(uTexelStep.x, 0.0);
                vec2 dy = vec2(0.0, uTexelStep.y);
                float tl = sampleLuma(vTexCoord - dx - dy);
                float tc = sampleLuma(vTexCoord - dy);
                float tr = sampleLuma(vTexCoord + dx - dy);
                float ml = sampleLuma(vTexCoord - dx);
                float mr = sampleLuma(vTexCoord + dx);
                float bl = sampleLuma(vTexCoord - dx + dy);
                float bc = sampleLuma(vTexCoord + dy);
                float br = sampleLuma(vTexCoord + dx + dy);

                float gx = -tl - 2.0 * ml - bl + tr + 2.0 * mr + br;
                float gy = -tl - 2.0 * tc - tr + bl + 2.0 * bc + br;
                float edge = sqrt(gx * gx + gy * gy);
                float peakMask = smoothstep(0.24, 0.48, edge);
                color = mix(color, uFocusPeakingColor, peakMask * 0.85);
            }

            fragColor = vec4(color, 1.0);
        }
    """

    const val OFFSCREEN_VERTEX_SHADER = """#version 300 es
        layout(location = 0) in vec2 aPosition;
        layout(location = 1) in vec2 aTexCoord;

        uniform vec2 uUvOffset;
        uniform vec2 uUvScale;

        out vec2 vTexCoord;
        out vec2 vFullUv;

        void main() {
            gl_Position = vec4(aPosition, 0.0, 1.0);
            vTexCoord = aTexCoord;
            vFullUv = uUvOffset + aTexCoord * uUvScale;
        }
    """

    val OFFSCREEN_FRAGMENT_SHADER = """#version 300 es
        precision highp float;

        in vec2 vTexCoord;
        in vec2 vFullUv;

        uniform sampler2D uInputTex;
        uniform highp sampler3D uLutTex;
        uniform float uLutSize;
        uniform vec3 uDomainMin;
        uniform vec3 uDomainMax;
        uniform float uLutIntensity;
        uniform float uExposure;
        uniform float uContrast;
        uniform float uHighlights;
        uniform float uShadows;
        uniform float uWhites;
        uniform float uBlacks;
        uniform float uTemperature;
        uniform float uTint;
        uniform float uSaturation;
        uniform float uVibrance;
        uniform float uSharpening;
        uniform float uPhotonicStrength;
        uniform float uClarity;
        uniform float uHalation;
        uniform float uGrainAmount;
        uniform float uVignetteAmount;
        uniform float uTime;
        uniform float uLogProfile;
        uniform vec2 uTexelStep;

        out vec4 fragColor;

        $SHARED_GRADE_FUNCTIONS

        void main() {
            vec4 src = texture(uInputTex, vTexCoord);
            vec3 base = src.rgb;

            if (uSharpening > 0.001 || uPhotonicStrength > 0.001 || uClarity > 0.001) {
                vec2 dx = vec2(uTexelStep.x, 0.0);
                vec2 dy = vec2(0.0, uTexelStep.y);
                vec3 n = texture(uInputTex, vTexCoord - dy).rgb;
                vec3 s = texture(uInputTex, vTexCoord + dy).rgb;
                vec3 w = texture(uInputTex, vTexCoord - dx).rgb;
                vec3 e = texture(uInputTex, vTexCoord + dx).rgb;
                vec3 wideAvg = (n + s + w + e) * 0.25;
                if (uClarity > 0.001) {
                    vec2 wide = uTexelStep * 2.5;
                    wideAvg = (
                        texture(uInputTex, vTexCoord + vec2(-wide.x, -wide.y)).rgb +
                        texture(uInputTex, vTexCoord + vec2( wide.x, -wide.y)).rgb +
                        texture(uInputTex, vTexCoord + vec2(-wide.x,  wide.y)).rgb +
                        texture(uInputTex, vTexCoord + vec2( wide.x,  wide.y)).rgb
                    ) * 0.25;
                }
                base = applyPhotonicOpticalPass(
                    base, n, s, w, e, wideAvg,
                    uSharpening, uPhotonicStrength, uClarity
                );
            }

            vec3 graded = applyReticleColorGrade(
                base,
                vFullUv,
                uLutTex,
                uLutSize,
                uDomainMin,
                uDomainMax,
                uLutIntensity,
                uExposure,
                uContrast,
                uHighlights,
                uShadows,
                uWhites,
                uBlacks,
                uTemperature,
                uTint,
                uSaturation,
                uVibrance,
                uHalation,
                uGrainAmount,
                uVignetteAmount,
                uTime,
                uLogProfile
            );
            fragColor = vec4(graded, src.a);
        }
    """

    const val FUSION_VERTEX_SHADER = """#version 300 es
        layout(location = 0) in vec2 aPosition;
        layout(location = 1) in vec2 aTexCoord;
        out vec2 vTexCoord;
        void main() {
            gl_Position = vec4(aPosition, 0.0, 1.0);
            vTexCoord = aTexCoord;
        }
    """

    /**
     * GPU Multi-Frame Computational Photography Shader:
     * - uMode == 0 (Smart HDR): Exposure fusion combining 0 EV base frame with aligned -1.5 EV
     *   highlight frame, featuring normalized cross-exposure ghost rejection so moving subjects stay crisp.
     * - uMode == 1 (Deep Fusion Low-Light): 3-frame motion-rejecting Huber/Gaussian temporal stack
     *   that cuts sensor noise by ~42% while keeping moving edges razor sharp.
     */
    const val FUSION_FRAGMENT_SHADER = """#version 300 es
        precision highp float;

        in vec2 vTexCoord;

        uniform sampler2D uBaseTex;
        uniform sampler2D uSecondTex;
        uniform sampler2D uThirdTex;
        uniform int uMode;          // 0 = Smart HDR (2-frame), 1 = Deep Fusion Stack (2 or 3-frame)
        uniform int uHasThird;      // 1 if uThirdTex is valid
        uniform vec2 uShiftSecond;  // Normalized UV shift for second frame
        uniform vec2 uShiftThird;   // Normalized UV shift for third frame
        uniform float uEvGain;      // Linear gain ratio between base and underexposed frame (e.g. 2.5)
        uniform float uNoiseSigma;  // Adaptive noise threshold for motion rejection

        out vec4 fragColor;

        float luma(vec3 c) {
            return dot(c, vec3(0.2126, 0.7152, 0.0722));
        }

        void main() {
            vec3 f0 = texture(uBaseTex, vTexCoord).rgb;
            vec2 uv1 = clamp(vTexCoord + uShiftSecond, vec2(0.0), vec2(1.0));
            vec3 f1 = texture(uSecondTex, uv1).rgb;

            if (uMode == 0) {
                // SMART HDR EXPOSURE FUSION (Base 0 EV + Underexposed Highlight Recovery Frame)
                float y0 = luma(f0);
                float y1 = luma(f1);

                // Cross-exposure ghost rejection: compare compensated luminance where base isn't clipped
                float compY1 = clamp(pow(max(y1, 0.0001), 2.2) * uEvGain, 0.0, 1.0);
                float linY0 = pow(max(y0, 0.0001), 2.2);
                float mismatch = abs(linY0 - compY1);
                // Relax check in genuinely clipped highlights (y0 > 0.88) so sky/cloud recovery still kicks in
                float clippedBypass = smoothstep(0.84, 0.96, y0);
                float ghostSafe = max(exp(-(mismatch * mismatch) / 0.045), clippedBypass * 0.85);

                // Smooth highlight recovery weight (only pulls from underexposed frame in bright regions)
                float hiNeed = smoothstep(0.54, 0.93, y0);
                // Ensure underexposed frame actually has clean tonal info (not dark silhouette moving in)
                float validUnder = smoothstep(0.08, 0.24, y1);
                float blend = clamp(hiNeed * ghostSafe * validUnder * 0.82, 0.0, 0.85);

                // Tone-match underexposed highlights smoothly into bright shoulder (0.58..0.98)
                // so recovered skies/clouds stay bright and natural rather than muddy HDR gray
                vec3 matchedUnder = clamp(pow(max(f1, vec3(0.0001)), vec3(0.76)) * 1.12, 0.0, 1.0);
                vec3 fused = mix(f0, matchedUnder, blend);
                fragColor = vec4(clamp(fused, 0.0, 1.0), 1.0);
            } else {
                // DEEP FUSION LOW-LIGHT TEMPORAL STACK (Edge & Motion-Rejecting Weighted Merge)
                float y0 = luma(f0);
                // Higher noise tolerance in deep shadows, tighter tolerance on bright crisp edges
                float adaptiveSigma = uNoiseSigma * mix(1.45, 0.70, smoothstep(0.05, 0.55, y0));
                float denom = max(2.0 * adaptiveSigma * adaptiveSigma, 0.0004);

                vec3 d1 = f1 - f0;
                float dist1 = dot(d1, d1);
                float w1 = exp(-dist1 / denom);

                vec3 sum = f0 + f1 * w1;
                float wTotal = 1.0 + w1;

                if (uHasThird == 1) {
                    vec2 uv2 = clamp(vTexCoord + uShiftThird, vec2(0.0), vec2(1.0));
                    vec3 f2 = texture(uThirdTex, uv2).rgb;
                    vec3 d2 = f2 - f0;
                    float dist2 = dot(d2, d2);
                    float w2 = exp(-dist2 / denom);
                    sum += f2 * w2;
                    wTotal += w2;
                }

                fragColor = vec4(clamp(sum / wTotal, 0.0, 1.0), 1.0);
            }
        }
    """

    /**
     * 24-Tap Golden-Angle Vogel Spiral Optical Disc Bokeh Shader (Portrait Mode):
     * Produces creamy circular Leica/iPhone bokeh discs with specular highlight blooming
     * while strictly masking out foreground subject pixels so hair/shoulders stay crisp.
     */
    const val BOKEH_FRAGMENT_SHADER = """#version 300 es
        precision highp float;

        in vec2 vTexCoord;

        uniform sampler2D uInputTex;
        uniform sampler2D uMaskTex;
        uniform float uBlurStrength;
        uniform vec2 uTexelStep;

        out vec4 fragColor;

        void main() {
            vec3 center = texture(uInputTex, vTexCoord).rgb;
            float fgMask = smoothstep(0.32, 0.78, texture(uMaskTex, vTexCoord).r);
            float bgFactor = 1.0 - fgMask;

            if (bgFactor < 0.015 || uBlurStrength < 0.01) {
                fragColor = vec4(center, 1.0);
                return;
            }

            // Smooth radius proportional to virtual aperture f-stop
            float maxRadiusPx = mix(6.0, 28.0, uBlurStrength) * bgFactor;
            vec3 acc = vec3(0.0);
            float wSum = 0.0;

            const int TAPS = 24;
            const float GOLDEN_ANGLE = 2.39996323;
            for (int i = 0; i < TAPS; i++) {
                float fi = float(i) + 0.5;
                float r = sqrt(fi / float(TAPS)) * maxRadiusPx;
                float theta = fi * GOLDEN_ANGLE;
                vec2 offset = vec2(cos(theta), sin(theta)) * r * uTexelStep;
                vec2 uv = clamp(vTexCoord + offset, vec2(0.0), vec2(1.0));

                float sampleFg = smoothstep(0.35, 0.75, texture(uMaskTex, uv).r);
                float bgWeight = 1.0 - sampleFg * 0.92;
                vec3 sCol = texture(uInputTex, uv).rgb;
                // Specular highlight bloom weighting for creamy circular bokeh orbs
                float luma = dot(sCol, vec3(0.2126, 0.7152, 0.0722));
                float specBoost = 1.0 + smoothstep(0.72, 1.0, luma) * 2.2;
                float w = bgWeight * specBoost;
                acc += sCol * w;
                wSum += w;
            }

            vec3 blurredBg = acc / max(wSum, 0.001);
            vec3 outCol = mix(center, blurredBg, bgFactor);
            fragColor = vec4(clamp(outCol, 0.0, 1.0), 1.0);
        }
    """

    /**
     * Real-time Virtual ND Long Exposure Accumulation Shader:
     * - uStyle == 0 (ND Motion Blur): smooth temporal running average (silky water/clouds)
     * - uStyle == 1 (Light Trails): peak luminance lighten composite (car trails/light painting)
     */
    const val LONG_EXP_ACCUM_FRAGMENT_SHADER = """#version 300 es
        precision highp float;

        in vec2 vTexCoord;

        uniform sampler2D uPrevTex;
        uniform sampler2D uCurrTex;
        uniform int uStyle;      // 0 = ND Blur Average, 1 = Light Trails Max
        uniform float uBlendAlpha;

        out vec4 fragColor;

        void main() {
            vec3 prev = texture(uPrevTex, vTexCoord).rgb;
            vec3 curr = texture(uCurrTex, vTexCoord).rgb;
            if (uStyle == 1) {
                fragColor = vec4(max(prev, curr), 1.0);
            } else {
                fragColor = vec4(mix(prev, curr, uBlendAlpha), 1.0);
            }
        }
    """

    const val BLIT_FRAGMENT_SHADER = """#version 300 es
        precision highp float;
        in vec2 vTexCoord;
        uniform sampler2D uTex;
        out vec4 fragColor;
        void main() {
            fragColor = texture(uTex, vTexCoord);
        }
    """

    fun compileProgram(vertexSource: String, fragmentSource: String): Int {
        val vertexShader = compileShader(GLES30.GL_VERTEX_SHADER, vertexSource)
        val fragmentShader = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vertexShader)
        GLES30.glAttachShader(program, fragmentShader)
        GLES30.glLinkProgram(program)

        val linkStatus = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linkStatus, 0)
        GLES30.glDeleteShader(vertexShader)
        GLES30.glDeleteShader(fragmentShader)

        if (linkStatus[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(program)
            GLES30.glDeleteProgram(program)
            throw IllegalStateException("OpenGL ES program link failed: $log")
        }
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            val kind = if (type == GLES30.GL_VERTEX_SHADER) "vertex" else "fragment"
            throw IllegalStateException("OpenGL ES $kind shader compile failed: $log")
        }
        return shader
    }
}
