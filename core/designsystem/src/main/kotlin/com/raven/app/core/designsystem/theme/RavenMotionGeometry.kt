package com.raven.app.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/** Maps each [RavenMaterialTier] to deterministic translucency and optical rim light parameters. */
internal fun resolveRavenMaterialSpec(tier: RavenMaterialTier): RavenMaterialSpec = when (tier) {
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

/** Delay for the [index]th item in an initial reveal. Items past the budget use no delay. */
internal fun computeListStaggerDelayMs(
    index: Int,
    stepMs: Int = RavenMotion.STAGGER_STEP_MS,
    maxItems: Int = RavenMotion.STAGGER_MAX_ITEMS,
): Int {
    if (index <= 0 || stepMs <= 0 || maxItems <= 0) return 0
    if (index >= maxItems) return 0
    return stepMs * index
}

/** Computes signed direction (`1` forward, `-1` backward, `0` neutral) between two top-level tabs. */
internal fun computeTabSlideDirectionValue(fromIndex: Int?, toIndex: Int?): Int {
    if (fromIndex == null || toIndex == null || fromIndex == toIndex) return 0
    return if (toIndex > fromIndex) 1 else -1
}

/** Computes subtle pixel slide distance for directional top-level tab switching. */
internal fun computeTabSlideOffsetPx(fullWidth: Int, direction: Int): Int {
    if (fullWidth <= 0 || direction == 0) return 0
    return (fullWidth * RavenMotion.TAB_SLIDE_OFFSET_FRACTION * direction).roundToInt()
}

/** Computes horizontal parent offset in pixels during an iOS-style push transition (`-18%`). */
internal fun computeNavPushParentExitOffsetPx(fullWidth: Int): Int {
    if (fullWidth <= 0) return 0
    return -(fullWidth * RavenMotion.PUSH_EXIT_PARALLAX_FRACTION).roundToInt()
}

/** Computes horizontal parent entry offset in pixels during an iOS-style pop transition (`-20%`). */
internal fun computeNavPopParentEnterOffsetPx(fullWidth: Int): Int {
    if (fullWidth <= 0) return 0
    return -(fullWidth / RavenMotion.POP_ENTER_PARALLAX_DIVISOR)
}

/** Computes Hero carousel artwork parallax fraction, subtle zoom scale, and foreground alpha. */
internal fun computeHeroPageTransformValue(pageOffset: Float): RavenHeroPageTransform {
    if (!pageOffset.isFinite()) {
        return RavenHeroPageTransform(0f, 1f, 1f)
    }
    val clamped = pageOffset.coerceIn(-1f, 1f)
    val absOffset = abs(clamped)
    val rawParallax = -clamped * RavenMotion.HERO_PARALLAX_FACTOR
    return RavenHeroPageTransform(
        parallaxFraction = if (rawParallax == 0f) 0f else rawParallax,
        artworkScale = 1f + (absOffset * RavenMotion.HERO_MAX_EXTRA_SCALE),
        contentAlpha = (1f - absOffset * 0.65f).coerceIn(0.35f, 1f),
    )
}

/** Preserves the destination ID for back stacks saved by the former blocked terms screen. */
@Immutable
data class RavenHeroPageTransform(
    val parallaxFraction: Float,
    val artworkScale: Float,
    val contentAlpha: Float,
)
