package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenPullToRefreshBox
import com.raven.app.core.designsystem.component.RavenTopBannerItem
import com.raven.app.core.designsystem.component.RavenTopBannerSlot
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun CinemaFeedList(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    navigator: BrowseNavigator,
    listState: LazyListState,
    activeHeroIndex: MutableIntState,
    showSiteSwitchCard: Boolean,
    isAudioSite: Boolean,
    heroAmbientTint: Color,
    onRestore: (BrowsePosition, Int) -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val gridColumns = computeVideoGridColumns(maxWidth.value.toInt())
        val primaryRows = remember(uiState.primaryItems, gridColumns) {
            uiState.primaryItems.chunked(gridColumns)
        }
        val hasHero = uiState.heroItems.isNotEmpty()

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = RavenSpacing.PageBottom + 72.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .testTag("cinema_home_list"),
        ) {
            cinemaHero(
                actions, uiState, navigator, activeHeroIndex, isAudioSite, heroAmbientTint, hasHero,
            )

            cinemaNotices(actions, uiState, showSiteSwitchCard, onRestore, gridColumns)

            if (uiState.hasAccountShortcuts) {
                item(key = "home_site_account", contentType = "site_account") {
                    HomeAccountShortcuts(activeSite.id, uiState, navigator)
                }
            }

            if (uiState.featuredSections.isNotEmpty()) {
                item(key = "home_site_channels", contentType = "site_channels") {
                    HomeChannelShortcuts(activeSite.id, uiState, navigator, modifier = Modifier.padding(top = 6.dp, bottom = 6.dp))
                }
            }

            cinemaSectionShelves(actions, uiState, navigator)

            cinemaPrimaryRows(
                actions, uiState, activeSite, navigator, isAudioSite, gridColumns, primaryRows,
            )
        }
    }
}

@Composable
internal fun CinemaStream(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    navigator: BrowseNavigator,
    listState: LazyListState,
    activeHeroIndex: MutableIntState,
    showSiteSwitchCard: Boolean,
    isAudioSite: Boolean,
    heroAmbientTint: Color,
    onRestore: (BrowsePosition, Int) -> Unit,
) {
    RavenPullToRefreshBox(
        isRefreshing = uiState.isRefreshing,
        onRefresh = actions.onRefresh,
        applyStatusBarsPadding = true,
        indicatorTopPadding = 56.dp,
        modifier = Modifier.fillMaxSize(),
    ) {
        val streamStage = uiState.homeStreamStage(uiState.isEmpty)
        RavenContentCrossfade(
            targetState = streamStage,
            modifier = Modifier.fillMaxSize(),
            label = "cinemaHomeStageCrossfade",
        ) { stage ->
            HomeChannelStage(stage, uiState, activeSite, navigator, actions.onRefresh, Modifier.statusBarsPadding().padding(top = 64.dp)) {
                CinemaFeedList(
                    actions, uiState, activeSite, navigator, listState, activeHeroIndex,
                    showSiteSwitchCard, isAudioSite, heroAmbientTint, onRestore,
                )
            }
        }
        BrowseRefreshFeedback(
            errorMessage = uiState.errorMessage.takeUnless { uiState.isEmpty || uiState.authGateRequired },
            onRetry = actions.onRefresh,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

internal fun LazyListScope.cinemaNotices(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    showSiteSwitchCard: Boolean,
    onRestore: (BrowsePosition, Int) -> Unit,
    gridColumns: Int,
) {
    val candidates = buildList {
        uiState.restoredPosition?.let { restoredPos ->
            add(
                RavenTopBannerItem(key = "cinema_restored_anchor", priority = 0) {
                    RestoredAnchorBanner(
                        throughPage = restoredPos.throughPage,
                        onJump = { onRestore(restoredPos, gridColumns) },
                        onDismiss = actions.onDismissRestoredPosition,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                },
            )
        }
        if (showSiteSwitchCard) {
            add(
                RavenTopBannerItem(key = "cinema_site_switch_tutorial", priority = 1) {
                    SiteSwitchTutorialCard(
                        siteCount = uiState.allSites.size,
                        onOpenSwitcher = actions.onOpenSiteSwitcher,
                        onDismiss = actions.onDismissTutorial,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                },
            )
        }
    }
    if (candidates.isNotEmpty()) {
        item(key = "cinema_top_banner", contentType = "banner") {
            RavenTopBannerSlot(items = candidates)
        }
    }
    if (uiState.showHomeInlineGuide) {
        item(key = "cinema_home_inline_tutorial", contentType = "tutorial") {
            HomeTutorial(uiState, actions, Modifier.padding(horizontal = RavenSpacing.ScreenHorizontal))
        }
    }
}
