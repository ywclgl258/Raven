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

/** Whether frosted blur layers should degrade to a clean opaque dark scrim (`#16151A @ 92%`). */
val LocalReduceTransparency = staticCompositionLocalOf { false }

/** Whether motion/shimmer/spring animations should snap for accessibility or reduced-motion settings. */
val LocalMotionReduced = staticCompositionLocalOf { false }

/** Eight semantic motion duration tiers for Raven Design System v3.1. */
object RavenDuration {
    const val Micro: Int = RavenMotion.MICRO_TRANSITION_DURATION_MS
    const val MicroFast: Int = RavenMotion.LABEL_EXIT_MS
    const val State: Int = RavenMotion.NAV_TRANSITION_DURATION_MS
    const val StateLong: Int = RavenMotion.TAB_TRANSITION_DURATION_MS
    const val Enter: Int = RavenMotion.CONTENT_REVEAL_MS
    const val EnterStaggerMs: Float = RavenMotion.RAVEN_FRAME_ALIGNED_STEP_MS
    const val Transition: Int = RavenMotion.PUSH_TRANSITION_DURATION_MS
    const val Exit: Int = RavenMotion.HUD_DISMISS_DURATION_MS
}

/**
 * Single source of truth for Raven's HarmonyOS motion curves, gravity springs, optical material
 * tiers, and shared transition presets. Heavy math and transition builders live in
 * `RavenMotionGeometry.kt` and `RavenMotionTransitions.kt`.
 */
object RavenMotion {
    /** Crisp tactile press scale (`0.960f`) with natural gravity spring recovery. */
    const val SPRING_PRESSED_SCALE: Float = 0.960f
    const val AMBIENT_GLOW_MAX_ALPHA: Float = RavenColors.AMBIENT_GLOW_MAX_ALPHA
    val DefaultFrostBlurRadius: Dp = 18.dp

    // Scale changes by only a few percent. The default 0.01 threshold visibly truncates the tail.
    internal val pressScaleSpring = spring(stiffness = 900f, dampingRatio = 0.90f, visibilityThreshold = 0.0004f)
    internal val releaseScaleSpring = spring(stiffness = 460f, dampingRatio = 0.90f, visibilityThreshold = 0.0004f)

    /** HarmonyOS Design official Friction curve `(0.2, 0.0, 0.1, 1.0)` for route, modal, sheet, and tab transitions. */
    val HarmonyDecelerationEasing: CubicBezierEasing = CubicBezierEasing(0.2f, 0.0f, 0.1f, 1.0f)

    /** HarmonyOS Design acceleration curve `(0.3, 0.0, 0.8, 0.15)` for exits and dismissals. */
    val HarmonyAccelerationEasing: CubicBezierEasing = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

    /** Emphasized deceleration curve `(0.05, 0.7, 0.1, 1.0)` for expressive hero/modal reveals. */
    val HarmonyEmphasizedEasing: CubicBezierEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)

    /** HarmonyOS Design standard optical easing curve `(0.2, 0.0, 0.0, 1.0)` for micro-emphasis fades and highlights. */
    val HarmonyStandardEasing: CubicBezierEasing = CubicBezierEasing(0.20f, 0f, 0f, 1f)

    /** v4.0 strong ease-out curve `(0.23, 1, 0.32, 1)` for UI entrances and expansions. */
    val FluidEaseOut: CubicBezierEasing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

    /** v4.0 sheet drawer curve `(0.32, 0.72, 0, 1)` for bottom sheet settles. */
    val SheetFluidCurve: CubicBezierEasing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

    /** v4.0 in-screen morph/translate curve `(0.77, 0, 0.175, 1)`. */
    val FluidEaseInOut: CubicBezierEasing = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)

    /** v4.0 exit acceleration curve `(0.3, 0, 0.8, 0.15)`. */
    val FluidEaseInExit: CubicBezierEasing = HarmonyAccelerationEasing

    /**
     * Navigation choreography & rhythm timing constants, aligned to the HarmonyOS motion guide:
     * simple color 100ms · small-range 150ms · list row 200ms · route 250ms · full-screen 300ms ·
     * long distance <= 350ms.
     */
    const val NAV_TRANSITION_DURATION_MS: Int = 200
    const val TAB_TRANSITION_DURATION_MS: Int = 250
    const val PUSH_TRANSITION_DURATION_MS: Int = 300
    const val CHIP_TRANSITION_DURATION_MS: Int = 150
    const val MICRO_TRANSITION_DURATION_MS: Int = 100
    const val HUD_DISMISS_DURATION_MS: Int = 350
    const val IMAGE_CROSSFADE_MILLIS: Int = 200

    const val LABEL_EXIT_MS: Int = 100
    const val LABEL_SWAP_MS: Int = 150
    const val CONTENT_REVEAL_MS: Int = 200
    const val STAGGER_STEP_MS: Int = 33
    const val RAVEN_FRAME_ALIGNED_STEP_MS: Float = 33.33f
    const val LABEL_SWAP_START_MS: Int = 70
    const val CONTENT_REVEAL_START_MS: Int = 110
    const val VERTICAL_RHYTHM_TOTAL_MS: Int = 370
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

    /** Finger-tracking / instant press-down gravity spring (`damping = 0.90`, `stiffness = 900`). */
    fun <T> responsiveSpringSpec(): SpringSpec<T> = spring(dampingRatio = 0.90f, stiffness = 900f)

    /** Control release & state-switch gravity spring (`damping = 0.90`, `stiffness = 460`). */
    fun <T> interactiveSpringSpec(): SpringSpec<T> = spring(dampingRatio = 0.90f, stiffness = 460f)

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

    /**
     * Item-count-aware stagger delay: per-item for `<= 16` items (floor `17ms`), batched into
     * `ceil(itemCount / 16)` groups at `33.33ms` per batch for larger lists.
     */
    fun listStaggerDelayMs(index: Int, itemCount: Int): Int =
        computeListStaggerDelayMs(index, itemCount)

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

    /** Computes horizontal parent offset in pixels during an iOS-style push transition (`-18%`, or `0` under reduced motion). */
    fun computeNavPushParentExitOffset(fullWidth: Int, motionReduced: Boolean = false): Int =
        computeNavPushParentExitOffsetPx(fullWidth, motionReduced)

    /** Computes horizontal parent entry offset in pixels during an iOS-style pop transition (`-20%`, or `0` under reduced motion). */
    fun computeNavPopParentEnterOffset(fullWidth: Int, motionReduced: Boolean = false): Int =
        computeNavPopParentEnterOffsetPx(fullWidth, motionReduced)

    /** Computes signed direction (`1` forward, `-1` backward, `0` neutral) between two top-level tabs. */
    fun computeTabSlideDirection(fromIndex: Int?, toIndex: Int?): Int = computeTabSlideDirectionValue(fromIndex, toIndex)

    /** Computes subtle pixel slide distance for directional top-level tab switching. */
    fun computeTabSlideOffset(fullWidth: Int, direction: Int): Int = computeTabSlideOffsetPx(fullWidth, direction)

    /** Computes Hero carousel artwork parallax fraction, subtle zoom scale, and foreground alpha (identity under reduced motion). */
    fun computeHeroPageTransform(pageOffset: Float, motionReduced: Boolean = false): RavenHeroPageTransform =
        computeHeroPageTransformValue(pageOffset, motionReduced)
}
