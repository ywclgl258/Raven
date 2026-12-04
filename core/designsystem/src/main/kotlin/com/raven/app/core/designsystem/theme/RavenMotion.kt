package com.raven.app.core.designsystem.theme

import android.os.Build
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Whether frosted blur layers should degrade to a clean opaque dark scrim (`#121216 @ 92%`). */
val LocalReduceTransparency = staticCompositionLocalOf { false }

/** Whether motion/shimmer/spring animations should snap for accessibility or reduced-motion settings. */
val LocalMotionReduced = staticCompositionLocalOf { false }

/**
 * Single source of truth for Raven's HarmonyOS motion curves, gravity springs, optical material
 * tiers, and shared transition presets. Heavy math and transition builders live in
 * `RavenMotionGeometry.kt` and `RavenMotionTransitions.kt`.
 */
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

    /** Navigation choreography & rhythm timing constants. */
    const val NAV_TRANSITION_DURATION_MS: Int = 180
    const val TAB_TRANSITION_DURATION_MS: Int = 220
    const val PUSH_TRANSITION_DURATION_MS: Int = 320
    const val CHIP_TRANSITION_DURATION_MS: Int = 180
    const val MICRO_TRANSITION_DURATION_MS: Int = 120
    const val HUD_DISMISS_DURATION_MS: Int = 480
    const val IMAGE_CROSSFADE_MILLIS: Int = 220

    const val LABEL_EXIT_MS: Int = 110
    const val LABEL_SWAP_MS: Int = 180
    const val CONTENT_REVEAL_MS: Int = 260
    const val STAGGER_STEP_MS: Int = 34
    const val STAGGER_MAX_ITEMS: Int = 8
    const val LABEL_SWAP_SLIDE_DP: Int = 6

    const val TAB_ENTER_INITIAL_SCALE: Float = 0.985f
    const val TAB_SLIDE_OFFSET_FRACTION: Float = 0.055f
    const val PUSH_EXIT_PARALLAX_FRACTION: Float = 0.18f
    const val PUSH_EXIT_ALPHA: Float = 0.72f
    const val POP_ENTER_PARALLAX_DIVISOR: Int = 5

    /** Hero pager parallax tuning constants. */
    const val HERO_PARALLAX_FACTOR: Float = 0.22f
    const val HERO_MAX_EXTRA_SCALE: Float = 0.045f

    /** Toolbars and transient controls over video and reading surfaces. */
    fun mediaChromeEnter(motionReduced: Boolean): EnterTransition = ravenMediaChromeEnter(motionReduced)
    fun mediaChromeExit(motionReduced: Boolean): ExitTransition = ravenMediaChromeExit(motionReduced)

    /** Standard fade preset for HUDs, floating scrims, and inline overlays. */
    fun overlayFadeEnter(
        motionReduced: Boolean = false,
        durationMillis: Int = CHIP_TRANSITION_DURATION_MS,
    ): EnterTransition = ravenOverlayFadeEnter(motionReduced, durationMillis)

    fun overlayFadeExit(
        motionReduced: Boolean = false,
        durationMillis: Int = MICRO_TRANSITION_DURATION_MS,
    ): ExitTransition = ravenOverlayFadeExit(motionReduced, durationMillis)

    /** Standard vertical expand + fade preset for banners, filter panels, and collapsible sections. */
    fun sectionExpandEnter(
        motionReduced: Boolean = false,
        durationMillis: Int = CHIP_TRANSITION_DURATION_MS,
    ): EnterTransition = ravenSectionExpandEnter(motionReduced, durationMillis)

    fun sectionExpandExit(
        motionReduced: Boolean = false,
        durationMillis: Int = CHIP_TRANSITION_DURATION_MS,
    ): ExitTransition = ravenSectionExpandExit(motionReduced, durationMillis)

    /** Standard color transition spec for chips, pills, and state-driven containers. */
    fun chipColorTween(
        motionReduced: Boolean = false,
        durationMillis: Int = CHIP_TRANSITION_DURATION_MS,
    ): FiniteAnimationSpec<Color> = ravenChipColorTween(motionReduced, durationMillis)

    /** Standard `HarmonyDecelerationEasing` route transition tween for `NavHost` and page fades. */
    fun navTransitionSpec(durationMillis: Int = NAV_TRANSITION_DURATION_MS): TweenSpec<Float> =
        ravenNavTransitionSpec(durationMillis)

    fun routeFadeEnter(
        motionReduced: Boolean = false,
        durationMillis: Int = NAV_TRANSITION_DURATION_MS,
    ): EnterTransition = ravenRouteFadeEnter(motionReduced, durationMillis)

    fun routeFadeExit(
        motionReduced: Boolean = false,
        durationMillis: Int = NAV_TRANSITION_DURATION_MS,
    ): ExitTransition = ravenRouteFadeExit(motionReduced, durationMillis)

    /** Finger-tracking / instant press-down gravity spring (`damping = 0.92`, `stiffness = 620`). */
    fun <T> responsiveSpringSpec(): SpringSpec<T> = spring(dampingRatio = 0.92f, stiffness = 620f)

    /** Control release & state-switch gravity spring (`damping = 0.82`, `stiffness = 380`). */
    fun <T> interactiveSpringSpec(): SpringSpec<T> = spring(dampingRatio = 0.82f, stiffness = 380f)

    /** Gentle spatial layout & container gravity spring (`damping = 0.88`, `stiffness = 280`). */
    fun <T> gentleSpatialSpringSpec(): SpringSpec<T> = spring(dampingRatio = 0.88f, stiffness = 280f)

    /** Maps each [RavenMaterialTier] to deterministic translucency and optical rim light parameters. */
    fun materialSpec(tier: RavenMaterialTier): RavenMaterialSpec = resolveRavenMaterialSpec(tier)

    /** Delay for the [index]th item in an initial reveal. Items past the budget use no delay. */
    fun listStaggerDelayMs(
        index: Int,
        stepMs: Int = STAGGER_STEP_MS,
        maxItems: Int = STAGGER_MAX_ITEMS,
    ): Int = computeListStaggerDelayMs(index, stepMs, maxItems)

    /** Clamps any requested ambient hero glow alpha strictly into `0f..0.18f`. */
    fun clampAmbientGlowAlpha(alpha: Float): Float =
        if (!alpha.isFinite()) 0f else alpha.coerceIn(0f, AMBIENT_GLOW_MAX_ALPHA)

    /** Returns true when native API 31+ RenderEffect blur can be applied cleanly. */
    fun supportsNativeBlur(
        sdkInt: Int = Build.VERSION.SDK_INT,
        reduceTransparency: Boolean = false,
    ): Boolean = !reduceTransparency && sdkInt >= Build.VERSION_CODES.S

    /** Returns true when multi-stop optical translucent gradients and top specular rims should render. */
    fun supportsOpticalFrost(reduceTransparency: Boolean = false): Boolean = !reduceTransparency

    /** Computes horizontal parent offset in pixels during an iOS-style push transition (`-18%`). */
    fun computeNavPushParentExitOffset(fullWidth: Int): Int = computeNavPushParentExitOffsetPx(fullWidth)

    /** Computes horizontal parent entry offset in pixels during an iOS-style pop transition (`-20%`). */
    fun computeNavPopParentEnterOffset(fullWidth: Int): Int = computeNavPopParentEnterOffsetPx(fullWidth)

    /** Computes signed direction (`1` forward, `-1` backward, `0` neutral) between two top-level tabs. */
    fun computeTabSlideDirection(fromIndex: Int?, toIndex: Int?): Int = computeTabSlideDirectionValue(fromIndex, toIndex)

    /** Computes subtle pixel slide distance for directional top-level tab switching. */
    fun computeTabSlideOffset(fullWidth: Int, direction: Int): Int = computeTabSlideOffsetPx(fullWidth, direction)

    /** Computes Hero carousel artwork parallax fraction, subtle zoom scale, and foreground alpha. */
    fun computeHeroPageTransform(pageOffset: Float): RavenHeroPageTransform = computeHeroPageTransformValue(pageOffset)
}
