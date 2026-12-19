package com.raven.app.core.designsystem

import androidx.compose.ui.geometry.Offset
import com.raven.app.core.designsystem.component.RavenAmbientGlowRenderMode
import com.raven.app.core.designsystem.component.resolveAmbientGlowRenderMode
import com.raven.app.core.designsystem.component.shouldRenderAmbientStardust
import com.raven.app.core.designsystem.motion.RAVEN_AGSL_MIN_SDK
import com.raven.app.core.designsystem.motion.RAVEN_BORDER_SWEEP_MAX_ALPHA
import com.raven.app.core.designsystem.motion.RAVEN_FILM_GRAIN_DEFAULT
import com.raven.app.core.designsystem.motion.RAVEN_FILM_GRAIN_MAX
import com.raven.app.core.designsystem.motion.RAVEN_FLUID_GLOW_AGSL
import com.raven.app.core.designsystem.motion.RAVEN_GLASS_FRESNEL_MAX_ALPHA
import com.raven.app.core.designsystem.motion.RAVEN_GLASS_REFRACTION_AGSL
import com.raven.app.core.designsystem.motion.RAVEN_GLASS_REFRACTION_MAX_STRENGTH
import com.raven.app.core.designsystem.motion.RAVEN_GLASS_TOUCH_HIGHLIGHT_MAX_ALPHA
import com.raven.app.core.designsystem.motion.RAVEN_LIVE_BACKDROP_MAX_BLUR
import com.raven.app.core.designsystem.motion.clampGlassFresnelAlpha
import com.raven.app.core.designsystem.motion.clampGlassRefractionStrength
import com.raven.app.core.designsystem.motion.clampGlassTouchHighlight
import com.raven.app.core.designsystem.motion.createRavenGlassRefractionShader
import com.raven.app.core.designsystem.motion.quantizeGlassRefractionUniforms
import com.raven.app.core.designsystem.motion.resolveGlassRefractionUniforms
import com.raven.app.core.designsystem.motion.shouldUseLiveGlassRefraction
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
    fun `AGSL shader uniform clamping enforces HarmonyOS Dark glow and grain budgets`() {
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
    fun `glass refraction AGSL declares the content shader and capability gate`() {
        listOf(
            "uniform shader content;",
            "half4 main(float2 fragCoord)",
            "content.eval(",
            "uniform float2 uSize;",
            "uniform float uCornerRadius;",
            "uniform float uRefractionStrength;",
            "uniform float2 uTouchPos;",
            "uniform float uTouchStrength;",
            "uniform float4 uHighlightColor;",
            "uniform float uFresnelAlpha;",
        ).forEach { marker ->
            assertTrue("glass refraction AGSL must declare $marker", RAVEN_GLASS_REFRACTION_AGSL.contains(marker))
        }
        assertNull(createRavenGlassRefractionShader(sdkInt = 32, reduceTransparency = false))
        assertNull(createRavenGlassRefractionShader(sdkInt = 33, reduceTransparency = true))
        assertFalse(shouldUseLiveGlassRefraction(sdkInt = 32, reduceTransparency = false, liveGlass = true))
        assertTrue(shouldUseLiveGlassRefraction(sdkInt = 33, reduceTransparency = false, liveGlass = true))
        assertFalse(shouldUseLiveGlassRefraction(sdkInt = 33, reduceTransparency = true, liveGlass = true))
        assertFalse(shouldUseLiveGlassRefraction(sdkInt = 33, reduceTransparency = false, liveGlass = false))
    }

    @Test
    fun `glass refraction uniforms clamp strength radius and touch highlight`() {
        assertEquals(0f, clampGlassRefractionStrength(Float.NaN), 0f)
        assertEquals(RAVEN_GLASS_REFRACTION_MAX_STRENGTH, clampGlassRefractionStrength(9f), 1e-6f)
        assertEquals(0f, clampGlassTouchHighlight(-1f), 0f)
        assertEquals(RAVEN_GLASS_TOUCH_HIGHLIGHT_MAX_ALPHA, clampGlassTouchHighlight(2f), 1e-6f)
        assertEquals(0f, clampGlassFresnelAlpha(Float.NEGATIVE_INFINITY), 0f)
        assertEquals(RAVEN_GLASS_FRESNEL_MAX_ALPHA, clampGlassFresnelAlpha(3f), 1e-6f)

        val uniforms = resolveGlassRefractionUniforms(
            width = -10f,
            height = Float.NaN,
            cornerRadiusPx = 999f,
            refractionStrength = 5f,
            touch = Offset(Float.NaN, -4f),
            touchStrength = 3f,
            fresnelAlpha = 2f,
            highlightColor = RavenColors.OpticalRim,
        )
        assertEquals(1f, uniforms.width, 0f)
        assertEquals(1f, uniforms.height, 0f)
        assertEquals(0.5f, uniforms.cornerRadiusPx, 1e-6f)
        assertEquals(RAVEN_GLASS_REFRACTION_MAX_STRENGTH, uniforms.refractionStrength, 1e-6f)
        assertEquals(0f, uniforms.touchX, 0f)
        assertEquals(0f, uniforms.touchY, 0f)
        assertEquals(RAVEN_GLASS_TOUCH_HIGHLIGHT_MAX_ALPHA, uniforms.touchStrength, 1e-6f)
        assertEquals(RAVEN_GLASS_FRESNEL_MAX_ALPHA, uniforms.fresnelAlpha, 1e-6f)
        assertEquals(RavenColors.OpticalRim, uniforms.highlightColor)

        val valid = resolveGlassRefractionUniforms(
            width = 200f,
            height = 80f,
            cornerRadiusPx = 40f,
            touch = Offset(120f, 40f),
            touchStrength = 0.2f,
        )
        assertEquals(40f, valid.cornerRadiusPx, 0f)
        assertEquals(120f, valid.touchX, 0f)
        assertEquals(40f, valid.touchY, 0f)
        assertEquals(0.2f, valid.touchStrength, 1e-6f)

        val idleA = quantizeGlassRefractionUniforms(valid.copy(touchX = 12.2f, touchY = 18.8f, touchStrength = 0.0005f))
        val idleB = quantizeGlassRefractionUniforms(valid.copy(touchX = 99.4f, touchY = 1.1f, touchStrength = 0f))
        assertEquals(idleA, idleB)
        assertEquals(0f, idleA.touchStrength, 0f)
        assertTrue(RAVEN_LIVE_BACKDROP_MAX_BLUR.value in 12f..24f)
    }

    @Test
    fun `glass surface wires the runtime shader layer and pointer observer`() {
        val root = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { java.io.File(it, "settings.gradle.kts").isFile }
        val surface = java.io.File(
            root,
            "core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenOpticalSurface.kt",
        ).readText()
        val layer = java.io.File(
            root,
            "core/designsystem/src/main/kotlin/com/raven/app/core/designsystem/theme/RavenGlassRefractionLayer.kt",
        ).readText()
        assertTrue("glass surface must remember the refraction state", surface.contains("rememberRavenGlassRefractionState("))
        assertTrue("glass surface must attach the refraction layer", surface.contains("ravenGlassRefractionLayer("))
        assertTrue("refraction layer must apply the RenderEffect", layer.contains("applyRavenGlassRefractionEffect("))
        assertTrue("refraction layer must update uniforms in the draw phase", layer.contains("graphicsLayer"))
        assertTrue("touch highlight must observe pointers in the initial pass", layer.contains("PointerEventPass.Initial"))
        assertTrue("touch highlight must be observed without consuming", layer.contains("requireUnconsumed = false"))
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
}
