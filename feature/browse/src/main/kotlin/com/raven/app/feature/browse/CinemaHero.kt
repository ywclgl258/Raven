package com.raven.app.feature.browse

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenHeroBanner
import com.raven.app.core.designsystem.component.rememberRavenCoverTint
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.SiteDescriptor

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
    val sampledAmbientColor = rememberRavenCoverTint(
        coverUrl = activeHero?.coverUrl.orEmpty(),
        siteId = activeSite.id,
        enabled = !motionReduced && !safeCoverMode,
    ) ?: colors.crimson
    val heroAmbientTint by animateColorAsState(
        targetValue = sampledAmbientColor,
        animationSpec = if (motionReduced) {
            snap()
        } else {
            tween(durationMillis = RavenMotion.CONTENT_REVEAL_MS)
        },
        label = "heroAmbientTint",
    )
    return heroAmbientTint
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
            RavenHeroBanner(
                items = uiState.heroItems,
                onPlayClick = { navigator.openMedia(it) },
                onWatchLaterClick = actions.onToggleWatchLater,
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
