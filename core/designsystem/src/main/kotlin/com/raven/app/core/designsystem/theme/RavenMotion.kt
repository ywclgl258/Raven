package com.raven.app.core.designsystem.theme

import android.os.Build
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/** Whether frosted blur layers should degrade to a clean opaque dark scrim (`#121216 @ 92%`). */
val LocalReduceTransparency = staticCompositionLocalOf { false }

/** Whether motion/shimmer/spring animations should snap for accessibility or reduced-motion settings. */
val LocalMotionReduced = staticCompositionLocalOf { false }

/**
 * Computed artwork parallax offset, subtle zoom scale, and foreground copy alpha for a single
 * page inside a Hero carousel pager.
 */
@Immutable
data class RavenHeroPageTransform(
    val parallaxFraction: Float,
    val artworkScale: Float,
    val contentAlpha: Float,
)

/**
 * HarmonyOS Design 5-tier optical frosted material levels (`Ultra_Thin` -> `Ultra_Thick`).
 */
enum class RavenMaterialTier {
    ULTRA_THIN,
    THIN,
    REGULAR,
    THICK,
    ULTRA_THICK,
}

/**
 * Optical gradient stops, vertical specular edge rim alphas, and blur radius for a [RavenMaterialTier].
 */
@Immutable
data class RavenMaterialSpec(
    val topAlpha: Float,
    val bottomAlpha: Float,
    val rimTopAlpha: Float,
    val rimBottomAlpha: Float,
    val blurRadius: Dp,
)

object RavenMotion {
    /** Crisp tactile press scale (`0.968f`) with natural gravity spring recovery. */
    const val SPRING_PRESSED_SCALE: Float = 0.968f
    const val AMBIENT_GLOW_MAX_ALPHA: Float = RavenColors.AMBIENT_GLOW_MAX_ALPHA
    val DefaultFrostBlurRadius: Dp = 18.dp

    // Scale changes by only a few percent. The default 0.01 threshold visibly truncates the tail.
    internal val pressScaleSpring = spring(stiffness = 620f, dampingRatio = 0.92f, visibilityThreshold = 0.0004f)
    internal val releaseScaleSpring = spring(stiffness = 380f, dampingRatio = 0.82f, visibilityThreshold = 0.0004f)

    /** HarmonyOS Design official Friction curve `(0.2, 0.0, 0.1, 1.0)` for route, modal, sheet, and tab transitions. */
    val HarmonyDecelerationEasing: CubicBezierEasing = CubicBezierEasing(0.2f, 0.0f, 0.1f, 1.0f)

    /** HarmonyOS Design standard optical easing curve `(0.2, 0.0, 0.0, 1.0)` for micro-emphasis fades and highlights. */
    val HarmonyStandardEasing: CubicBezierEasing = CubicBezierEasing(0.20f, 0f, 0f, 1f)


    /** Finger-tracking / instant press-down gravity spring (`damping = 0.92`, `stiffness = 620`). */
    fun <T> responsiveSpringSpec(): SpringSpec<T> = spring(
        dampingRatio = 0.92f,
        stiffness = 620f,
    )

    /** Control release & state-switch gravity spring (`damping = 0.82`, `stiffness = 380`). */
    fun <T> interactiveSpringSpec(): SpringSpec<T> = spring(
        dampingRatio = 0.82f,
        stiffness = 380f,
    )

    /** Gentle spatial layout & container gravity spring (`damping = 0.88`, `stiffness = 280`). */
    fun <T> gentleSpatialSpringSpec(): SpringSpec<T> = spring(
        dampingRatio = 0.88f,
        stiffness = 280f,
    )

    /** Maps each [RavenMaterialTier] to deterministic translucency and optical rim light parameters. */
    fun materialSpec(tier: RavenMaterialTier): RavenMaterialSpec = when (tier) {
        RavenMaterialTier.ULTRA_THIN -> RavenMaterialSpec(
            topAlpha = 0.48f,
            bottomAlpha = 0.60f,
            rimTopAlpha = 0.22f,
            rimBottomAlpha = 0.06f,
            blurRadius = 14.dp,
        )
        RavenMaterialTier.THIN -> RavenMaterialSpec(
            topAlpha = 0.60f,
            bottomAlpha = 0.72f,
            rimTopAlpha = 0.20f,
            rimBottomAlpha = 0.05f,
            blurRadius = 16.dp,
        )
        RavenMaterialTier.REGULAR -> RavenMaterialSpec(
            topAlpha = 0.72f,
            bottomAlpha = 0.84f,
            rimTopAlpha = 0.18f,
            rimBottomAlpha = 0.04f,
            blurRadius = 18.dp,
        )
        RavenMaterialTier.THICK -> RavenMaterialSpec(
            topAlpha = 0.80f,
            bottomAlpha = 0.90f,
            rimTopAlpha = 0.15f,
            rimBottomAlpha = 0.04f,
            blurRadius = 22.dp,
        )
        RavenMaterialTier.ULTRA_THICK -> RavenMaterialSpec(
            topAlpha = 0.86f,
            bottomAlpha = 0.94f,
            rimTopAlpha = 0.12f,
            rimBottomAlpha = 0.03f,
            blurRadius = 26.dp,
        )
    }

    /** Navigation choreography timing & parallax constants. */
    const val TAB_TRANSITION_DURATION_MS: Int = 220
    const val PUSH_TRANSITION_DURATION_MS: Int = 320
    const val POP_TRANSITION_DURATION_MS: Int = 280
    const val CHIP_TRANSITION_DURATION_MS: Int = 180
    const val IMAGE_CROSSFADE_MILLIS: Int = 220

    /**
     * Rhythm budget. Every state change gets the shortest animation that still reads as a change:
     * taps answer instantly, labels swap within one glance, content reveals stay under ~0.3s so a
     * list never feels like it is "loading itself" in front of the user.
     */
    const val LABEL_EXIT_MS: Int = 110
    const val LABEL_SWAP_MS: Int = 180
    const val CONTENT_REVEAL_MS: Int = 260
    const val STAGGER_STEP_MS: Int = 34
    const val STAGGER_MAX_ITEMS: Int = 8
    const val LABEL_SWAP_SLIDE_DP: Int = 6

    /**
     * Delay for the [index]th item in an initial reveal. Items past the budget use no delay.
     */
    fun listStaggerDelayMs(
        index: Int,
        stepMs: Int = STAGGER_STEP_MS,
        maxItems: Int = STAGGER_MAX_ITEMS,
    ): Int {
        if (index <= 0 || stepMs <= 0 || maxItems <= 0) return 0
        // Only the first screenful is choreographed; later rows (scrolled in) must appear instantly.
        if (index >= maxItems) return 0
        return stepMs * index
    }

    const val TAB_ENTER_INITIAL_SCALE: Float = 0.985f
    const val TAB_SLIDE_OFFSET_FRACTION: Float = 0.055f
    const val PUSH_EXIT_PARALLAX_FRACTION: Float = 0.18f
    const val PUSH_EXIT_ALPHA: Float = 0.72f
    const val PUSH_PARENT_EXIT_SCALE: Float = 0.965f
    const val POP_ENTER_PARALLAX_DIVISOR: Int = 5
    const val MODAL_ENTER_DURATION_MS: Int = 300
    const val MODAL_EXIT_DURATION_MS: Int = 240
    const val MODAL_INITIAL_SCALE: Float = 0.965f

    /** Hero pager parallax tuning constants. */
    const val HERO_PARALLAX_FACTOR: Float = 0.22f
    const val HERO_MAX_EXTRA_SCALE: Float = 0.045f

    /** Clamps any requested ambient hero glow alpha strictly into `0f..0.18f`. */
    fun clampAmbientGlowAlpha(alpha: Float): Float {
        if (!alpha.isFinite()) return 0f
        return alpha.coerceIn(0f, AMBIENT_GLOW_MAX_ALPHA)
    }

    /** Returns true when native API 31+ RenderEffect blur can be applied cleanly. */
    fun supportsNativeBlur(
        sdkInt: Int = Build.VERSION.SDK_INT,
        reduceTransparency: Boolean = false,
    ): Boolean = !reduceTransparency && sdkInt >= Build.VERSION_CODES.S

    /**
     * Returns true when multi-stop optical translucent gradients and top specular refraction rims
     * should be rendered. Pure optical gradients work on all API levels (24+) and are gated solely
     * by [reduceTransparency].
     */
    fun supportsOpticalFrost(
        reduceTransparency: Boolean = false,
    ): Boolean = !reduceTransparency

    /**
     * Computes horizontal parent offset in pixels during an iOS-style push transition (`-18%`).
     */
    fun computeNavPushParentExitOffset(fullWidth: Int): Int {
        if (fullWidth <= 0) return 0
        return -(fullWidth * PUSH_EXIT_PARALLAX_FRACTION).roundToInt()
    }

    /**
     * Computes horizontal parent entry offset in pixels during an iOS-style pop transition (`-20%`).
     */
    fun computeNavPopParentEnterOffset(fullWidth: Int): Int {
        if (fullWidth <= 0) return 0
        return -(fullWidth / POP_ENTER_PARALLAX_DIVISOR)
    }

    /**
     * Computes signed direction (`1` forward, `-1` backward, `0` neutral) between two top-level tabs.
     */
    fun computeTabSlideDirection(fromIndex: Int?, toIndex: Int?): Int {
        if (fromIndex == null || toIndex == null || fromIndex == toIndex) return 0
        return if (toIndex > fromIndex) 1 else -1
    }

    /**
     * Computes subtle pixel slide distance for directional top-level tab switching.
     */
    fun computeTabSlideOffset(fullWidth: Int, direction: Int): Int {
        if (fullWidth <= 0 || direction == 0) return 0
        return (fullWidth * TAB_SLIDE_OFFSET_FRACTION * direction).roundToInt()
    }

    /**
     * Computes Apple TV+ / Netflix Hero carousel artwork parallax fraction, subtle zoom scale, and
     * foreground alpha from a signed page offset (`pagerState.getOffsetDistanceInPages(page)`).
     *
     * Because `|parallaxFraction| <= HERO_PARALLAX_FACTOR * |offset| < |offset|`, opposing artwork
     * edges never enter the clipped viewport during swipes.
     */
    fun computeHeroPageTransform(pageOffset: Float): RavenHeroPageTransform {
        if (!pageOffset.isFinite()) {
            return RavenHeroPageTransform(
                parallaxFraction = 0f,
                artworkScale = 1f,
                contentAlpha = 1f,
            )
        }
        val clamped = pageOffset.coerceIn(-1f, 1f)
        val absOffset = abs(clamped)
        val rawParallax = -clamped * HERO_PARALLAX_FACTOR
        return RavenHeroPageTransform(
            parallaxFraction = if (rawParallax == 0f) 0f else rawParallax,
            artworkScale = 1f + (absOffset * HERO_MAX_EXTRA_SCALE),
            contentAlpha = (1f - absOffset * 0.65f).coerceIn(0.35f, 1f),
        )
    }
}

/**
 * Applies a refined dark optical frosted surface styling directly onto a container holding
 * foreground content without blurring child text/icons.
 *
 * - When `reduceTransparency == false` (API 24+): multi-stop translucent optical frost tuned by
 *   [tier] (`Ultra_Thin` -> `Ultra_Thick`) with top-lit specular refraction rim.
 * - When `reduceTransparency == true`: clean `#121216 @ 92%` scrim + [RavenColors.Hairline] border.
 *
 * For surfaces that also render a dedicated backdrop layer behind crisp foreground content, use [RavenFrostedBox].
 */
fun Modifier.ravenFrostedSurface(
    reduceTransparency: Boolean = false,
    shape: Shape = RavenShapes.CardShape,
    borderColor: Color = RavenColors.Hairline,
    borderWidth: Dp = 1.dp,
    tier: RavenMaterialTier = RavenMaterialTier.REGULAR,
): Modifier {
    val frosted = RavenMotion.supportsOpticalFrost(reduceTransparency = reduceTransparency)
    val spec = RavenMotion.materialSpec(tier)
    val backgroundModifier = if (frosted) {
        Modifier.background(
            brush = Brush.verticalGradient(
                colors = listOf(
                    RavenColors.Surface2.copy(alpha = spec.topAlpha),
                    RavenColors.Surface1.copy(alpha = spec.bottomAlpha),
                ),
            ),
            shape = shape,
        )
    } else {
        Modifier.background(
            color = RavenColors.FrostedFallbackScrim,
            shape = shape,
        )
    }
    val rimBorderModifier = if (frosted) {
        Modifier.border(
            width = borderWidth,
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = spec.rimTopAlpha),
                    Color.White.copy(alpha = spec.rimBottomAlpha),
                ),
            ),
            shape = shape,
        )
    } else {
        Modifier.border(
            width = borderWidth,
            color = borderColor,
            shape = shape,
        )
    }
    return this
        .clip(shape)
        .then(backgroundModifier)
        .then(rimBorderModifier)
}

/**
 * Optical frosted backdrop layer for dedicated background-only composables (placed behind crisp
 * unblurred foreground content inside [RavenFrostedBox]). Works across API 24+ and falls back to
 * `#121216 @ 92%` when [reduceTransparency] is enabled. Zero third-party backdrop dependencies.
 */
fun Modifier.ravenFrostedBackdropLayer(
    reduceTransparency: Boolean = false,
    shape: Shape = RavenShapes.CardShape,
    @Suppress("UNUSED_PARAMETER") blurRadius: Dp = RavenMotion.DefaultFrostBlurRadius,
    tier: RavenMaterialTier = RavenMaterialTier.REGULAR,
): Modifier {
    val spec = RavenMotion.materialSpec(tier)
    return if (RavenMotion.supportsOpticalFrost(reduceTransparency = reduceTransparency)) {
        this
            .clip(shape)
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        RavenColors.Surface2.copy(alpha = spec.topAlpha),
                        RavenColors.Surface1.copy(alpha = spec.bottomAlpha),
                    ),
                ),
                shape = shape,
            )
    } else {
        this
            .clip(shape)
            .background(color = RavenColors.FrostedFallbackScrim, shape = shape)
    }
}

/**
 * Frosted obsidian container pairing an optical frosted backdrop layer tuned by [tier]
 * (with API 24–30 / `reduceTransparency` fallback) beneath razor-sharp foreground [content]
 * and a top-lit vertical specular rim.
 */
@Composable
fun RavenFrostedBox(
    modifier: Modifier = Modifier,
    shape: Shape = RavenShapes.CardShape,
    reduceTransparency: Boolean = LocalReduceTransparency.current,
    blurRadius: Dp = RavenMotion.DefaultFrostBlurRadius,
    borderColor: Color = RavenColors.Hairline,
    borderWidth: Dp = 1.dp,
    tier: RavenMaterialTier = RavenMaterialTier.REGULAR,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    val frosted = RavenMotion.supportsOpticalFrost(reduceTransparency = reduceTransparency)
    val spec = RavenMotion.materialSpec(tier)
    val borderModifier = when {
        borderWidth <= 0.dp || borderColor == Color.Transparent -> Modifier
        frosted -> Modifier.border(
            width = borderWidth,
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = spec.rimTopAlpha),
                    Color.White.copy(alpha = spec.rimBottomAlpha),
                ),
            ),
            shape = shape,
        )
        else -> Modifier.border(
            width = borderWidth,
            color = borderColor,
            shape = shape,
        )
    }
    Box(
        modifier = modifier
            .clip(shape)
            .then(borderModifier),
        contentAlignment = contentAlignment,
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .ravenFrostedBackdropLayer(
                    reduceTransparency = reduceTransparency,
                    shape = shape,
                    blurRadius = blurRadius,
                    tier = tier,
                ),
        )
        content()
    }
}

/**
 * Low-saturation ambient top hero/detail glow strictly capped at `alpha <= 0.18f`.
 * Never mutates global [RavenDarkColorScheme] or floods full-screen backgrounds.
 */
fun Modifier.ambientHeroGlow(
    tint: Color = RavenColors.Crimson,
    alpha: Float = 0.14f,
): Modifier {
    val clampedAlpha = RavenMotion.clampAmbientGlowAlpha(alpha)
    if (clampedAlpha <= 0f) return this
    return this.drawWithCache {
        val radius = maxOf(size.width, size.height).coerceAtLeast(1f) * 0.85f
        val center = Offset(x = size.width * 0.68f, y = size.height * 0.18f)
        val glowBrush = Brush.radialGradient(
            colors = listOf(
                tint.copy(alpha = clampedAlpha),
                tint.copy(alpha = clampedAlpha * 0.35f),
                Color.Transparent,
            ),
            center = center,
            radius = radius,
        )
        onDrawBehind {
            drawRect(brush = glowBrush)
        }
    }
}
