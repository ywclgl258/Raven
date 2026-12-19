package com.raven.app.core.designsystem.component

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import com.raven.app.core.designsystem.motion.RAVEN_AMBIENT_MICRO_TARGET_FPS
import com.raven.app.core.designsystem.motion.RAVEN_FILM_GRAIN_DEFAULT
import com.raven.app.core.designsystem.motion.RavenFluidGlowShader
import com.raven.app.core.designsystem.motion.breathingWave
import com.raven.app.core.designsystem.motion.createRavenFluidGlowShader
import com.raven.app.core.designsystem.motion.generateStardust
import com.raven.app.core.designsystem.motion.rememberRavenAmbientTime
import com.raven.app.core.designsystem.motion.resolveFluidGlowUniforms
import com.raven.app.core.designsystem.motion.starAlphaAt
import com.raven.app.core.designsystem.motion.starXAt
import com.raven.app.core.designsystem.motion.starYAt
import com.raven.app.core.designsystem.motion.stardustCount
import com.raven.app.core.designsystem.motion.supportsAgslShaders
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenMotion

/** Render backend selected for the breathing glow layer of [RavenAmbientBackdrop]. */
enum class RavenAmbientGlowRenderMode {
    NONE,
    AGSL_FLUID_SHADER,
    RADIAL_GRADIENT_FALLBACK,
}

/**
 * Resolves the ambient glow rendering path across API levels and transparency settings:
 * - Disabled, zero alpha, or `reduceTransparency == true` -> [RavenAmbientGlowRenderMode.NONE]
 *   (aligned with `ambientHeroGlow`)
 * - API 33+ and `!reduceTransparency` -> [RavenAmbientGlowRenderMode.AGSL_FLUID_SHADER]
 * - API < 33 and `!reduceTransparency` -> [RavenAmbientGlowRenderMode.RADIAL_GRADIENT_FALLBACK]
 */
fun resolveAmbientGlowRenderMode(
    breathingGlow: Boolean,
    glowAlpha: Float,
    sdkInt: Int = Build.VERSION.SDK_INT,
    reduceTransparency: Boolean = false,
    motionReduced: Boolean = false,
): RavenAmbientGlowRenderMode {
    if (reduceTransparency || motionReduced || !breathingGlow || RavenMotion.clampAmbientGlowAlpha(glowAlpha) <= 0f) {
        return RavenAmbientGlowRenderMode.NONE
    }
    return if (supportsAgslShaders(sdkInt = sdkInt, reduceTransparency = false)) {
        RavenAmbientGlowRenderMode.AGSL_FLUID_SHADER
    } else {
        RavenAmbientGlowRenderMode.RADIAL_GRADIENT_FALLBACK
    }
}

/** Resolves whether decorative stardust particles should render (disabled under reduced transparency). */
internal fun shouldRenderAmbientStardust(
    stardust: Boolean,
    reduceTransparency: Boolean,
): Boolean = stardust && !reduceTransparency

/** Visual tuning for [RavenAmbientBackdrop]. Defaults stay inside the HarmonyOS Dark glow budget. */
@Immutable
data class RavenAmbientBackdropStyle(
    val stardust: Boolean = true,
    val breathingGlow: Boolean = true,
    /** Star density multiplier in `0..2` (1 ≈ one star per 2600dp²). */
    val starDensity: Float = 1f,
    /** Glow center as a fraction of the backdrop size. */
    val glowCenter: Offset = Offset(0.5f, 0.28f),
    /** Glow radius as a fraction of the larger backdrop side. */
    val glowRadiusFraction: Float = 0.62f,
    /** Peak glow alpha; clamped to [RavenMotion.AMBIENT_GLOW_MAX_ALPHA]. */
    val glowAlpha: Float = 0.14f,
    val seed: Long = 7L,
    /** Subtle OLED anti-banding film grain applied on API 33+ AGSL shader path. */
    val filmGrainIntensity: Float = RAVEN_FILM_GRAIN_DEFAULT,
)

/**
 * Decorative "stardust + breathing glow" backdrop inspired by animate-ui's stars background,
 * re-tuned for HarmonyOS Dark: neutral ink stars with a sparse HarmonyOS Brand accent, slow upward
 * parallax drift, twinkling, and a crimson halo that breathes on a 7s cycle.
 *
 * On Android 13+ (API 33+) when [LocalReduceTransparency] is `false`, the breathing halo upgrades
 * to a GPU-accelerated AGSL diffuse fluid shader with subtle cinema film grain while respecting
 * the `glowAlpha <= 0.18f` cap. Below API 33 or under reduced transparency, it preserves the
 * lightweight Compose radial gradient fallback.
 *
 * Place it as the first child of a container with `Modifier.matchParentSize()`. It owns its graphics
 * layer and advances at ~30fps only while the host is visible; under reduced motion the sky and
 * glow freeze in place with zero frame loop. No semantics: purely decorative.
 */
@Composable
fun RavenAmbientBackdrop(
    modifier: Modifier = Modifier,
    style: RavenAmbientBackdropStyle = RavenAmbientBackdropStyle(),
    glowColor: Color = Color.Unspecified,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    val renderStardust = shouldRenderAmbientStardust(style.stardust, reduceTransparency)
    val glowRenderMode = resolveAmbientGlowRenderMode(
        breathingGlow = style.breathingGlow,
        glowAlpha = style.glowAlpha,
        reduceTransparency = reduceTransparency,
        motionReduced = motionReduced,
    )
    val time = rememberRavenAmbientTime(
        enabled = renderStardust || glowRenderMode != RavenAmbientGlowRenderMode.NONE,
        targetFps = RAVEN_AMBIENT_MICRO_TARGET_FPS,
    )
    val resolvedGlow = if (glowColor == Color.Unspecified) colors.crimson else glowColor
    val fluidShader = remember(glowRenderMode, reduceTransparency) {
        if (glowRenderMode == RavenAmbientGlowRenderMode.AGSL_FLUID_SHADER) {
            createRavenFluidGlowShader(reduceTransparency = reduceTransparency)
        } else {
            null
        }
    }

    val backdropModifier = if (reduceTransparency) {
        modifier
    } else {
        modifier
            .graphicsLayer()
            .ravenAmbientBackdrop(
                time = time,
                style = style,
                starColor = colors.inkPrimary,
                accentColor = colors.crimson,
                glowColor = resolvedGlow,
                fluidShader = fluidShader,
                renderStardust = renderStardust,
                glowRenderMode = glowRenderMode,
            )
    }
    Box(modifier = backdropModifier)
}

private fun Modifier.ravenAmbientBackdrop(
    time: State<Float>,
    style: RavenAmbientBackdropStyle,
    starColor: Color,
    accentColor: Color,
    glowColor: Color,
    fluidShader: RavenFluidGlowShader?,
    renderStardust: Boolean,
    glowRenderMode: RavenAmbientGlowRenderMode,
): Modifier = drawWithCache {
    val widthDp = size.width / density
    val heightDp = size.height / density
    val stars = if (renderStardust) {
        generateStardust(stardustCount(widthDp, heightDp, style.starDensity), style.seed)
    } else {
        emptyList()
    }
    val peakAlpha = RavenMotion.clampAmbientGlowAlpha(style.glowAlpha)
    val useAgsl = fluidShader != null && glowRenderMode == RavenAmbientGlowRenderMode.AGSL_FLUID_SHADER && peakAlpha > 0f
    val useRadial = glowRenderMode == RavenAmbientGlowRenderMode.RADIAL_GRADIENT_FALLBACK && peakAlpha > 0f

    val glowCenterPx = Offset(size.width * style.glowCenter.x, size.height * style.glowCenter.y)
    val glowRadius = maxOf(size.width, size.height).coerceAtLeast(1f) * style.glowRadiusFraction.coerceIn(0.1f, 1.5f)
    val glowBrush = if (useRadial) {
        Brush.radialGradient(
            colors = listOf(glowColor, glowColor.copy(alpha = 0.35f), Color.Transparent),
            center = glowCenterPx,
            radius = glowRadius,
        )
    } else {
        null
    }
    // A faint neutral counter-glow lower in the frame adds depth without a second accent color.
    val counterCenter = Offset(size.width * (1f - style.glowCenter.x * 0.6f), size.height * 0.86f)
    val counterRadius = glowRadius * 0.7f
    val counterBrush = if (useRadial) {
        Brush.radialGradient(
            colors = listOf(starColor.copy(alpha = 0.05f), Color.Transparent),
            center = counterCenter,
            radius = counterRadius,
        )
    } else {
        null
    }

    onDrawBehind {
        val t = time.value
        if (useAgsl) {
            val uniforms = resolveFluidGlowUniforms(
                width = size.width,
                height = size.height,
                timeSeconds = t,
                center = style.glowCenter,
                radiusFraction = style.glowRadiusFraction,
                glowAlpha = peakAlpha,
                grainIntensity = style.filmGrainIntensity,
                glowColor = glowColor,
                counterColor = starColor,
            )
            fluidShader.updateUniforms(uniforms)
            drawRect(brush = fluidShader.brush)
        } else if (useRadial && glowBrush != null && counterBrush != null) {
            val wave = breathingWave(t)
            scale(scale = 1f + 0.05f * wave, pivot = glowCenterPx) {
                drawCircle(
                    brush = glowBrush,
                    radius = glowRadius,
                    center = glowCenterPx,
                    alpha = peakAlpha * (0.78f + 0.22f * wave),
                )
            }
            scale(scale = 1f - 0.04f * wave, pivot = counterCenter) {
                drawCircle(brush = counterBrush, radius = counterRadius, center = counterCenter)
            }
        }
        for (star in stars) {
            val alpha = starAlphaAt(star, t)
            if (alpha <= 0.01f) continue
            val center = Offset(starXAt(star, t) * size.width, starYAt(star, t) * size.height)
            val radius = star.radiusDp * density
            val tint = if (star.accent) accentColor else starColor
            if (star.radiusDp > 1.2f) {
                drawCircle(color = tint, radius = radius * 3.2f, center = center, alpha = alpha * 0.14f)
            }
            drawCircle(color = tint, radius = radius, center = center, alpha = alpha)
        }
    }
}
