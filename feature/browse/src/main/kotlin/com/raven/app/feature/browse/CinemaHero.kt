package com.raven.app.feature.browse

import androidx.compose.animation.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenHeroBanner
import com.raven.app.core.designsystem.component.heroBannerHeight
import com.raven.app.core.designsystem.component.rememberRavenCoverTint
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId

@Composable
internal fun cinemaHeroHeight(): Dp = heroBannerHeight(430.dp, rememberRavenWindowSize().heightDp)

@Composable
internal fun cinemaHeroAmbientTint(
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    safeCoverMode: Boolean,
    activeHeroIndex: MutableIntState,
): Color {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val activeHero = uiState.heroItems.getOrNull(activeHeroIndex.intValue) ?: uiState.heroItems.firstOrNull()
    if (motionReduced || safeCoverMode || LocalReduceTransparency.current || activeHero?.coverUrl.isNullOrBlank()) return colors.canvas
    return rememberCinemaAmbientTint(activeSite.id, rememberRavenCoverTint(activeHero.coverUrl, activeSite.id), colors.canvas)
}

/** Retain the last sample within this site while the next cover is loading. */
@Composable
internal fun rememberCinemaAmbientTint(siteId: SiteId, sample: Color?, fallback: Color): Color {
    val tint = remember(siteId, fallback) { Animatable(fallback) }
    LaunchedEffect(tint, sample) {
        if (sample != null) {
            tint.animateTo(sample, tween(RavenMotion.CONTENT_REVEAL_MS, easing = RavenMotion.HarmonyStandardEasing))
        }
    }
    return tint.value
}

internal fun LazyListScope.cinemaHero(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    navigator: BrowseNavigator,
    activeHeroIndex: MutableIntState,
    isAudioSite: Boolean,
    heroAmbientTint: Color,
    hasHero: Boolean,
) {
    if (hasHero) {
        item(key = "cinema_hero_banner") {
            val hasAccountList = uiState.activeSite?.hasAccountWatchLater == true
            RavenHeroBanner(
                items = uiState.heroItems,
                onPlayClick = { navigator.openMedia(it) },
                onWatchLaterClick = actions.onToggleWatchLater,
                watchLaterLabel = if (hasAccountList) Shelf.LOCAL_WATCH_LATER_LABEL else "稍后看",
                inWatchLaterLabel = if (hasAccountList) "已加入${Shelf.LOCAL_WATCH_LATER_LABEL}" else "已加入",
                onItemClick = { navigator.openMedia(it) },
                isInWatchLater = { it.compositeKey in uiState.watchLaterKeys },
                primaryActionLabel = if (isAudioSite) "立即收听" else "播放",
                ambientTint = heroAmbientTint,
                ambientGlowAlpha = RavenMotion.clampAmbientGlowAlpha(0.15f),
                onCurrentPageChanged = { page -> activeHeroIndex.intValue = page },
                modifier = Modifier.testTag("hero_play_button"),
            )
        }
    } else {
        item(key = "cinema_top_spacer") {
            Spacer(
                modifier = Modifier
                    .statusBarsPadding()
                    .height(64.dp),
            )
        }
    }
}
