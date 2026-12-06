package com.raven.app.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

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

internal fun computeListStaggerDelayMs(
    index: Int,
    stepMs: Int,
    maxItems: Int,
): Int {
    if (index <= 0 || stepMs <= 0 || maxItems <= 0) return 0
    // Only the first screenful is choreographed; later rows (scrolled in) must appear instantly.
    if (index >= maxItems) return 0
    return stepMs * index
}

internal fun computeListStaggerDelayMs(
    index: Int,
    itemCount: Int,
): Int {
    if (index <= 0 || itemCount <= 1) return 0
    if (itemCount <= 16) {
        val step = maxOf(17f, 266.64f / itemCount)
        return (index * step).roundToInt()
    }
    val batchSize = ceil(itemCount / 16f).toInt().coerceAtLeast(1)
    return ((index / batchSize) * RavenMotion.RAVEN_FRAME_ALIGNED_STEP_MS).roundToInt()
}

internal fun computeNavPushParentExitOffsetPx(fullWidth: Int, motionReduced: Boolean = false): Int {
    if (motionReduced || fullWidth <= 0) return 0
    return -(fullWidth * RavenMotion.PUSH_EXIT_PARALLAX_FRACTION).roundToInt()
}

internal fun computeNavPopParentEnterOffsetPx(fullWidth: Int, motionReduced: Boolean = false): Int {
    if (motionReduced || fullWidth <= 0) return 0
    return -(fullWidth / RavenMotion.POP_ENTER_PARALLAX_DIVISOR)
}

internal fun computeTabSlideDirectionValue(fromIndex: Int?, toIndex: Int?): Int {
    if (fromIndex == null || toIndex == null || fromIndex == toIndex) return 0
    return if (toIndex > fromIndex) 1 else -1
}

internal fun computeTabSlideOffsetPx(fullWidth: Int, direction: Int): Int {
    if (fullWidth <= 0 || direction == 0) return 0
    return (fullWidth * RavenMotion.TAB_SLIDE_OFFSET_FRACTION * direction).roundToInt()
}

internal fun computeHeroPageTransformValue(
    pageOffset: Float,
    motionReduced: Boolean = false,
): RavenHeroPageTransform {
    if (motionReduced || !pageOffset.isFinite()) {
        return RavenHeroPageTransform(
            parallaxFraction = 0f,
            artworkScale = 1f,
            contentAlpha = 1f,
        )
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
