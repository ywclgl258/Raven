package com.raven.app.core.designsystem.motion

/**
 * AGSL program for HarmonyOS Dark × HarmonyOS Brand low-saturation diffuse fluid halo with subtle
 * interleaved gradient noise film grain (prevents 8-bit OLED banding).
 *
 * Outputs premultiplied `half4` strictly bounded to the Raven ambient glow budget (`<= 0.18`).
 */
internal const val RAVEN_FLUID_GLOW_AGSL: String = """
uniform float2 uResolution;
uniform float uTime;
uniform float2 uCenter;
uniform float uRadius;
uniform float uGlowAlpha;
uniform float uGrainIntensity;
uniform float4 uGlowColor;
uniform float4 uCounterColor;

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float maxDim = max(res.x, res.y);
    float2 p = (fragCoord - uCenter * res) / maxDim;

    // Slow domain-warped organic fluid drift (~7s breathing period).
    float slowT = uTime * 0.42;
    float breatheWave = sin(uTime * 0.8975979);
    float2 warp = float2(
        sin(p.y * 2.8 + slowT) * 0.055 + cos(p.x * 2.1 - slowT * 0.73) * 0.035,
        cos(p.x * 2.5 - slowT * 0.85) * 0.055 + sin(p.y * 1.9 + slowT * 0.61) * 0.035
    );

    float r = max(uRadius, 0.1) * (0.97 + 0.05 * breatheWave);
    float rSq = max(r * r, 0.01);

    float distPrimary = length(p + warp);
    float primary = exp(-(distPrimary * distPrimary) / (rSq * 0.46)) * (0.82 + 0.18 * breatheWave);

    float2 lobeOffset = float2(0.14 * cos(slowT * 0.67), 0.10 * sin(slowT * 0.53));
    float distLobe = length(p - lobeOffset + warp * 0.65);
    float secondary = exp(-(distLobe * distLobe) / (rSq * 0.68)) * 0.36;

    // Subtle neutral counter-glow lower in the frame for OLED spatial depth.
    float2 counterCenter = float2(1.0 - uCenter.x * 0.6, 0.86);
    float2 pc = (fragCoord - counterCenter * res) / maxDim;
    float rc = r * 0.70;
    float counter = exp(-(dot(pc, pc)) / max(rc * rc * 0.45, 0.004)) * 0.052;

    float cappedAlpha = clamp(uGlowAlpha, 0.0, 0.18);
    float glowWeight = clamp((primary * 0.84 + secondary * 0.34) * cappedAlpha, 0.0, 0.18);

    float3 rgb = uGlowColor.rgb * glowWeight + uCounterColor.rgb * counter;
    float outAlpha = clamp(glowWeight + counter, 0.0, 0.22);

    // Spatial Interleaved Gradient Noise (IGN) film grain for smooth OLED dark transitions.
    float ign = fract(52.9829189 * fract(dot(floor(fragCoord), float2(0.06711056, 0.00583715))));
    float grainMask = smoothstep(0.0, 0.04, outAlpha) * 0.85 + 0.15;
    float grainDelta = (ign - 0.5) * clamp(uGrainIntensity, 0.0, 0.06) * grainMask;

    float finalAlpha = clamp(outAlpha + max(grainDelta, 0.0), 0.0, 0.24);
    float3 finalRgb = clamp(rgb + uCounterColor.rgb * grainDelta, float3(0.0), float3(finalAlpha));
    return half4(finalRgb, finalAlpha);
}
"""

/**
 * Optional AGSL program for a soft specular micro-glow border sweep (top rim highlight plus
 * slow traveling HarmonyOS Brand glint). Outputs premultiplied `half4`.
 */
internal const val RAVEN_SHIMMER_BORDER_AGSL: String = """
uniform float2 uResolution;
uniform float uTime;
uniform float uPeakAlpha;
uniform float4 uBaseColor;
uniform float4 uAccentColor;

half4 main(float2 fragCoord) {
    float2 res = max(uResolution, float2(1.0));
    float2 uv = fragCoord / res;
    float2 centered = uv - float2(0.5, 0.5);

    float angle = atan(centered.y, centered.x + 1e-5);
    float sweep = 0.5 + 0.5 * cos(angle - uTime * 0.85);
    float focusedSweep = sweep * sweep * sweep;

    // Gentle top specular bias matching Apple HIG / HarmonyOS rim lighting.
    float topRim = smoothstep(0.75, 0.0, uv.y) * 0.55;
    float cappedPeak = clamp(uPeakAlpha, 0.0, 0.36);

    float baseWeight = (0.18 + topRim * 0.55) * cappedPeak;
    float accentWeight = focusedSweep * 0.62 * cappedPeak;

    float outAlpha = clamp(baseWeight + accentWeight, 0.0, cappedPeak);
    float3 rgb = uBaseColor.rgb * baseWeight + uAccentColor.rgb * accentWeight;
    float3 clampedRgb = clamp(rgb, float3(0.0), float3(outAlpha));
    return half4(clampedRgb, outAlpha);
}
"""
