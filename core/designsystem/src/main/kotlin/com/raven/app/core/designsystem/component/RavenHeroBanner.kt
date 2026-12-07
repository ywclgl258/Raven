package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenColors
import com.raven.app.core.designsystem.theme.RavenHeightClass
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize
import com.raven.app.core.designsystem.theme.resolveRavenHeightClass
import com.raven.app.core.model.MediaItem

/**
 * Edge-to-edge Netflix-style Hero carousel with bottom obsidian vignette into [RavenColors.Canvas],
 * subtle ambient top glow (`alpha <= 0.18f`), metadata pills, solid white primary **Play** CTA,
 * frosted translucent **+ 稍后看** CTA, animated page dots, and auto-advance pause toggle.
 */
@Composable
fun RavenHeroBanner(
    items: List<MediaItem>,
    onPlayClick: (MediaItem) -> Unit,
    onWatchLaterClick: (MediaItem) -> Unit,
    onItemClick: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
    isInWatchLater: (MediaItem) -> Boolean = { false },
    primaryActionLabel: String = "播放",
    watchLaterLabel: String = "稍后看",
    inWatchLaterLabel: String = "已加入",
    bannerHeight: Dp = 430.dp,
    ambientTint: Color = RavenColors.Crimson,
    ambientGlowAlpha: Float = 0.15f,
    autoAdvanceMillis: Long = 6_000L,
    onCurrentPageChanged: ((Int) -> Unit)? = null,
) {
    if (items.isEmpty()) return

    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val fontScale = LocalDensity.current.fontScale
    val screenHeightDp = rememberRavenWindowSize().heightDp
    val height = heroBannerHeight(bannerHeight, screenHeightDp)
    val hasControls = items.size > 1
    val pagerState = rememberPagerState(pageCount = { items.size })
    val touchExplorationEnabled = rememberTouchExplorationEnabled()
    var paused by rememberSaveable(touchExplorationEnabled) { mutableStateOf(touchExplorationEnabled) }
    val effectiveAutoAdvanceMillis = resolveHeroAutoAdvanceMillis(autoAdvanceMillis, touchExplorationEnabled)
    HeroPageChangeEffect(pagerState, items.size, onCurrentPageChanged)
    val progress = rememberHeroAutoAdvanceProgress(
        pagerState = pagerState,
        itemCount = items.size,
        paused = paused,
        motionReduced = motionReduced,
        autoAdvanceMillis = effectiveAutoAdvanceMillis,
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(colors.canvas)
            .testTag("raven_hero_banner"),
    ) {
        HeroPager(pagerState, motionReduced) { page, pageOffset ->
            val item = items.getOrNull(page) ?: return@HeroPager
            val saved = isInWatchLater(item)
            HeroPage(
                item = item,
                height = height,
                hasControls = hasControls,
                maxPills = resolveHeroMaxPills(fontScale, screenHeightDp),
                ambient = HeroAmbientConfig(ambientTint, ambientGlowAlpha, page),
                pageOffset = pageOffset,
                onClick = { onItemClick(item) },
            ) {
                HeroActionRow(
                    primaryActionLabel = primaryActionLabel,
                    watchLaterLabel = if (saved) inWatchLaterLabel else watchLaterLabel,
                    saved = saved,
                    onPlayClick = { onPlayClick(item) },
                    onWatchLaterClick = { onWatchLaterClick(item) },
                )
            }
        }
        if (hasControls) {
            HeroCarouselControls(
                pagerState = pagerState,
                itemCount = items.size,
                paused = paused,
                onTogglePause = { paused = !paused },
                motionReduced = motionReduced,
                autoAdvanceProgress = progress,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

internal fun resolveHeroMaxPills(fontScale: Float, screenHeightDp: Int): Int =
    if (fontScale >= 1.5f || screenHeightDp in 1..600) 2 else 3

internal fun heroBannerHeight(bannerHeight: Dp, screenHeightDp: Int): Dp {
    if (screenHeightDp <= 0 || resolveRavenHeightClass(screenHeightDp) != RavenHeightClass.SHORT) {
        return bannerHeight
    }
    return minOf(bannerHeight, (screenHeightDp * 0.60f).dp)
        .coerceAtLeast(240.dp.coerceAtMost(bannerHeight))
}

@Composable
private fun HeroPager(
    state: PagerState,
    motionReduced: Boolean,
    content: @Composable (page: Int, pageOffset: () -> Float?) -> Unit,
) {
    HorizontalPager(
        state = state,
        // Auto-advance starts without a touch boost, so request the same refresh rate as a swipe.
        modifier = Modifier.fillMaxSize().ravenMotionFrameRate(active = state.isScrollInProgress),
    ) { page ->
        content(page) {
            if (!motionReduced && page < state.pageCount) state.getOffsetDistanceInPages(page) else null
        }
    }
}
