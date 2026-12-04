package com.raven.app.core.designsystem

import androidx.compose.ui.geometry.Offset
import com.raven.app.core.designsystem.component.RAVEN_SHEET_SCRIM_ALPHA_BLURRED
import com.raven.app.core.designsystem.component.RAVEN_SHEET_SCRIM_ALPHA_FALLBACK
import com.raven.app.core.designsystem.component.RAVEN_WINDOW_BLUR_MAX_RADIUS_PX
import com.raven.app.core.designsystem.component.RAVEN_WINDOW_BLUR_MIN_SDK
import com.raven.app.core.designsystem.component.RavenAmbientGlowRenderMode
import com.raven.app.core.designsystem.component.RavenWindowBlurConfig
import com.raven.app.core.designsystem.component.clampWindowBlurRadiusPx
import com.raven.app.core.designsystem.component.resolveAmbientGlowRenderMode
import com.raven.app.core.designsystem.component.resolveSheetScrimAlpha
import com.raven.app.core.designsystem.component.resolveWindowBlur
import com.raven.app.core.designsystem.component.shouldRenderAmbientStardust
import com.raven.app.core.designsystem.component.supportsCrossWindowBlur
import com.raven.app.core.designsystem.motion.RAVEN_AGSL_MIN_SDK
import com.raven.app.core.designsystem.motion.RAVEN_BORDER_SWEEP_MAX_ALPHA
import com.raven.app.core.designsystem.motion.RAVEN_FILM_GRAIN_DEFAULT
import com.raven.app.core.designsystem.motion.RAVEN_FILM_GRAIN_MAX
import com.raven.app.core.designsystem.motion.RAVEN_FLUID_GLOW_AGSL
import com.raven.app.core.designsystem.motion.RAVEN_FLUID_GLOW_RADIUS_DEFAULT
import com.raven.app.core.designsystem.motion.RAVEN_FLUID_GLOW_RADIUS_MAX
import com.raven.app.core.designsystem.motion.RAVEN_FLUID_GLOW_RADIUS_MIN
import com.raven.app.core.designsystem.motion.RAVEN_SHADER_TIME_WRAP_SECONDS
import com.raven.app.core.designsystem.motion.RAVEN_SHIMMER_BORDER_AGSL
import com.raven.app.core.designsystem.motion.clampBorderGlowAlpha
import com.raven.app.core.designsystem.motion.clampFilmGrainIntensity
import com.raven.app.core.designsystem.motion.clampFluidGlowRadiusFraction
import com.raven.app.core.designsystem.motion.createRavenFluidGlowShader
import com.raven.app.core.designsystem.motion.createRavenShimmerBorderShader
import com.raven.app.core.designsystem.motion.normalizeShaderTime
import com.raven.app.core.designsystem.motion.resolveFluidGlowUniforms
import com.raven.app.core.designsystem.motion.resolveShimmerBorderUniforms
import com.raven.app.core.designsystem.motion.supportsAgslShaders
import com.raven.app.core.designsystem.theme.RavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenAgslAndBlurTest {

    @Test
    fun `AGSL capability gate requires API 33+ and respects reduceTransparency`() {
        assertEquals(33, RAVEN_AGSL_MIN_SDK)

        assertFalse(supportsAgslShaders(sdkInt = 24, reduceTransparency = false))
        assertFalse(supportsAgslShaders(sdkInt = 31, reduceTransparency = false))
        assertFalse(supportsAgslShaders(sdkInt = 32, reduceTransparency = false))

        assertTrue(supportsAgslShaders(sdkInt = 33, reduceTransparency = false))
        assertTrue(supportsAgslShaders(sdkInt = 34, reduceTransparency = false))
        assertTrue(supportsAgslShaders(sdkInt = 36, reduceTransparency = false))

        assertFalse(supportsAgslShaders(sdkInt = 33, reduceTransparency = true))
        assertFalse(supportsAgslShaders(sdkInt = 36, reduceTransparency = true))

        // Factories return null cleanly below API 33 or under reduced transparency.
        assertNull(createRavenFluidGlowShader(sdkInt = 32, reduceTransparency = false))
        assertNull(createRavenFluidGlowShader(sdkInt = 33, reduceTransparency = true))
        assertNull(createRavenShimmerBorderShader(sdkInt = 32, reduceTransparency = false))
        assertNull(createRavenShimmerBorderShader(sdkInt = 33, reduceTransparency = true))
    }

    @Test
    fun `AGSL shader uniform clamping enforces Dark Obsidian glow and grain budgets`() {
        assertEquals(0f, clampFilmGrainIntensity(-0.2f), 0f)
        assertEquals(0f, clampFilmGrainIntensity(Float.NaN), 0f)
        assertEquals(0f, clampFilmGrainIntensity(Float.POSITIVE_INFINITY), 0f)
        assertEquals(RAVEN_FILM_GRAIN_DEFAULT, clampFilmGrainIntensity(RAVEN_FILM_GRAIN_DEFAULT), 1e-6f)
        assertEquals(RAVEN_FILM_GRAIN_MAX, clampFilmGrainIntensity(0.45f), 1e-6f)

        assertEquals(0f, clampBorderGlowAlpha(-1f), 0f)
        assertEquals(0f, clampBorderGlowAlpha(Float.NaN), 0f)
        assertEquals(0.20f, clampBorderGlowAlpha(0.20f), 1e-6f)
        assertEquals(RAVEN_BORDER_SWEEP_MAX_ALPHA, clampBorderGlowAlpha(0.95f), 1e-6f)

        assertEquals(RAVEN_FLUID_GLOW_RADIUS_DEFAULT, clampFluidGlowRadiusFraction(Float.NaN), 1e-6f)
        assertEquals(RAVEN_FLUID_GLOW_RADIUS_MIN, clampFluidGlowRadiusFraction(0.01f), 1e-6f)
        assertEquals(RAVEN_FLUID_GLOW_RADIUS_MAX, clampFluidGlowRadiusFraction(4.0f), 1e-6f)

        assertEquals(0f, normalizeShaderTime(Float.NaN), 0f)
        assertEquals(0f, normalizeShaderTime(Float.NEGATIVE_INFINITY), 0f)
        assertEquals(12.5f, normalizeShaderTime(12.5f), 1e-5f)
        assertEquals(
            10f,
            normalizeShaderTime(RAVEN_SHADER_TIME_WRAP_SECONDS + 10f),
            1e-4f,
        )
        assertEquals(
            RAVEN_SHADER_TIME_WRAP_SECONDS - 5f,
            normalizeShaderTime(-5f),
            1e-4f,
        )

        val fluid = resolveFluidGlowUniforms(
            width = -20f,
            height = Float.NaN,
            timeSeconds = Float.POSITIVE_INFINITY,
            center = Offset(1.8f, -0.3f),
            radiusFraction = 9f,
            glowAlpha = 0.85f,
            grainIntensity = 0.5f,
            glowColor = RavenColors.Crimson,
            counterColor = RavenColors.InkPrimary,
        )
        assertEquals(1f, fluid.width, 0f)
        assertEquals(1f, fluid.height, 0f)
        assertEquals(0f, fluid.timeSeconds, 0f)
        assertEquals(1f, fluid.centerX, 0f)
        assertEquals(0f, fluid.centerY, 0f)
        assertEquals(RAVEN_FLUID_GLOW_RADIUS_MAX, fluid.radiusFraction, 1e-6f)
        assertEquals(RavenMotion.AMBIENT_GLOW_MAX_ALPHA, fluid.glowAlpha, 1e-6f)
        assertEquals(RAVEN_FILM_GRAIN_MAX, fluid.grainIntensity, 1e-6f)
        assertEquals(RavenColors.Crimson, fluid.glowColor)
        assertEquals(RavenColors.InkPrimary, fluid.counterColor)

        val border = resolveShimmerBorderUniforms(
            width = 0f,
            height = 400f,
            timeSeconds = -10f,
            peakAlpha = 1.0f,
            baseColor = RavenColors.InkPrimary,
            accentColor = RavenColors.Crimson,
        )
        assertEquals(1f, border.width, 0f)
        assertEquals(400f, border.height, 0f)
        assertEquals(RAVEN_SHADER_TIME_WRAP_SECONDS - 10f, border.timeSeconds, 1e-4f)
        assertEquals(RAVEN_BORDER_SWEEP_MAX_ALPHA, border.peakAlpha, 1e-6f)
    }

    @Test
    fun `AGSL shader programs declare valid entrypoints and expected uniforms`() {
        assertTrue(RAVEN_FLUID_GLOW_AGSL.contains("half4 main(float2 fragCoord)"))
        assertTrue(RAVEN_FLUID_GLOW_AGSL.contains("uniform float2 uResolution;"))
        assertTrue(RAVEN_FLUID_GLOW_AGSL.contains("uniform float uTime;"))
        assertTrue(RAVEN_FLUID_GLOW_AGSL.contains("uniform float uGlowAlpha;"))
        assertTrue(RAVEN_FLUID_GLOW_AGSL.contains("uniform float uGrainIntensity;"))

        assertTrue(RAVEN_SHIMMER_BORDER_AGSL.contains("half4 main(float2 fragCoord)"))
        assertTrue(RAVEN_SHIMMER_BORDER_AGSL.contains("uniform float2 uResolution;"))
        assertTrue(RAVEN_SHIMMER_BORDER_AGSL.contains("uniform float uTime;"))
        assertTrue(RAVEN_SHIMMER_BORDER_AGSL.contains("uniform float uPeakAlpha;"))
    }

    @Test
    fun `ambient backdrop render mode upgrades to AGSL on API 33+ and degrades cleanly`() {
        assertEquals(
            RavenAmbientGlowRenderMode.NONE,
            resolveAmbientGlowRenderMode(breathingGlow = false, glowAlpha = 0.14f, sdkInt = 36),
        )
        assertEquals(
            RavenAmbientGlowRenderMode.NONE,
            resolveAmbientGlowRenderMode(breathingGlow = true, glowAlpha = 0f, sdkInt = 36),
        )
        assertEquals(
            RavenAmbientGlowRenderMode.NONE,
            resolveAmbientGlowRenderMode(breathingGlow = true, glowAlpha = Float.NaN, sdkInt = 36),
        )
        assertEquals(
            RavenAmbientGlowRenderMode.RADIAL_GRADIENT_FALLBACK,
            resolveAmbientGlowRenderMode(
                breathingGlow = true,
                glowAlpha = 0.14f,
                sdkInt = 32,
                reduceTransparency = false,
            ),
        )
        assertEquals(
            RavenAmbientGlowRenderMode.AGSL_FLUID_SHADER,
            resolveAmbientGlowRenderMode(
                breathingGlow = true,
                glowAlpha = 0.14f,
                sdkInt = 33,
                reduceTransparency = false,
            ),
        )
        assertEquals(
            RavenAmbientGlowRenderMode.NONE,
            resolveAmbientGlowRenderMode(
                breathingGlow = true,
                glowAlpha = 0.14f,
                sdkInt = 36,
                reduceTransparency = true,
            ),
        )
        assertEquals(
            RavenAmbientGlowRenderMode.NONE,
            resolveAmbientGlowRenderMode(
                breathingGlow = true,
                glowAlpha = 0.14f,
                sdkInt = 32,
                reduceTransparency = true,
            ),
        )
        assertTrue(shouldRenderAmbientStardust(stardust = true, reduceTransparency = false))
        assertFalse(shouldRenderAmbientStardust(stardust = true, reduceTransparency = true))
        assertFalse(shouldRenderAmbientStardust(stardust = false, reduceTransparency = false))
    }

    @Test
    fun `cross-window blur gating, radius clamping, and degradation follow Android 12+ policy`() {
        assertEquals(31, RAVEN_WINDOW_BLUR_MIN_SDK)

        // Platform SDK gating
        assertFalse(
            supportsCrossWindowBlur(sdkInt = 24, reduceTransparency = false, systemCrossWindowBlurEnabled = true),
        )
        assertFalse(
            supportsCrossWindowBlur(sdkInt = 30, reduceTransparency = false, systemCrossWindowBlurEnabled = true),
        )
        assertTrue(
            supportsCrossWindowBlur(sdkInt = 31, reduceTransparency = false, systemCrossWindowBlurEnabled = true),
        )
        assertTrue(
            supportsCrossWindowBlur(sdkInt = 36, reduceTransparency = false, systemCrossWindowBlurEnabled = true),
        )

        // User & system policy overrides
        assertFalse(
            supportsCrossWindowBlur(sdkInt = 36, reduceTransparency = true, systemCrossWindowBlurEnabled = true),
        )
        assertFalse(
            supportsCrossWindowBlur(sdkInt = 36, reduceTransparency = false, systemCrossWindowBlurEnabled = false),
        )

        // Pixel radius clamping
        assertEquals(0, clampWindowBlurRadiusPx(-16))
        assertEquals(0, clampWindowBlurRadiusPx(0))
        assertEquals(48, clampWindowBlurRadiusPx(48))
        assertEquals(RAVEN_WINDOW_BLUR_MAX_RADIUS_PX, clampWindowBlurRadiusPx(999))

        // Full degradation below API 31
        val legacy = resolveWindowBlur(
            blurBehindRadiusPx = 40,
            backgroundBlurRadiusPx = 50,
            dimAmountWhenBlurred = 0.50f,
            sdkInt = 30,
            reduceTransparency = false,
            systemCrossWindowBlurEnabled = true,
        )
        assertFalse(legacy.enabled)
        assertEquals(0, legacy.blurBehindRadiusPx)
        assertEquals(0, legacy.backgroundBlurRadiusPx)
        assertNull(legacy.dimAmount)

        // Full degradation when reduceTransparency is true or system disables blur
        val reduced = resolveWindowBlur(
            blurBehindRadiusPx = 40,
            backgroundBlurRadiusPx = 50,
            dimAmountWhenBlurred = 0.50f,
            sdkInt = 35,
            reduceTransparency = true,
            systemCrossWindowBlurEnabled = true,
        )
        assertFalse(reduced.enabled)
        assertEquals(0, reduced.blurBehindRadiusPx)
        assertEquals(0, reduced.backgroundBlurRadiusPx)
        assertNull(reduced.dimAmount)

        val systemOff = resolveWindowBlur(
            blurBehindRadiusPx = 40,
            backgroundBlurRadiusPx = 50,
            dimAmountWhenBlurred = 0.50f,
            sdkInt = 35,
            reduceTransparency = false,
            systemCrossWindowBlurEnabled = false,
        )
        assertFalse(systemOff.enabled)
        assertEquals(0, systemOff.blurBehindRadiusPx)
        assertEquals(0, systemOff.backgroundBlurRadiusPx)
        assertNull(systemOff.dimAmount)

        // Zero radii produce disabled result even on API 35
        val none = resolveWindowBlur(
            blurBehindRadiusPx = 0,
            backgroundBlurRadiusPx = -5,
            dimAmountWhenBlurred = 0.50f,
            sdkInt = 35,
            reduceTransparency = false,
            systemCrossWindowBlurEnabled = true,
        )
        assertFalse(none.enabled)
        assertNull(none.dimAmount)

        // Active API 31+ resolution clamps oversized radii and dimAmount
        val active = resolveWindowBlur(
            blurBehindRadiusPx = 240,
            backgroundBlurRadiusPx = 64,
            dimAmountWhenBlurred = 1.5f,
            sdkInt = 31,
            reduceTransparency = false,
            systemCrossWindowBlurEnabled = true,
        )
        assertTrue(active.enabled)
        assertEquals(RAVEN_WINDOW_BLUR_MAX_RADIUS_PX, active.blurBehindRadiusPx)
        assertEquals(64, active.backgroundBlurRadiusPx)
        assertEquals(1f, active.dimAmount ?: -1f, 1e-6f)

        // Non-finite dimAmount is ignored safely
        val nanDim = resolveWindowBlur(
            blurBehindRadiusPx = 32,
            backgroundBlurRadiusPx = 32,
            dimAmountWhenBlurred = Float.NaN,
            sdkInt = 34,
            reduceTransparency = false,
            systemCrossWindowBlurEnabled = true,
        )
        assertTrue(nanDim.enabled)
        assertNull(nanDim.dimAmount)

        // Presets and bottom-sheet scrim alpha contrast
        assertTrue(RavenWindowBlurConfig.Dialog.blurBehindRadius.value > 0f)
        assertTrue(RavenWindowBlurConfig.BottomSheet.blurBehindRadius.value > 0f)
        assertEquals(0f, RavenWindowBlurConfig.None.blurBehindRadius.value, 0f)
        assertEquals(RAVEN_SHEET_SCRIM_ALPHA_BLURRED, resolveSheetScrimAlpha(blurActive = true), 1e-6f)
        assertEquals(RAVEN_SHEET_SCRIM_ALPHA_FALLBACK, resolveSheetScrimAlpha(blurActive = false), 1e-6f)
        assertTrue(RAVEN_SHEET_SCRIM_ALPHA_BLURRED < RAVEN_SHEET_SCRIM_ALPHA_FALLBACK)
    }
}
