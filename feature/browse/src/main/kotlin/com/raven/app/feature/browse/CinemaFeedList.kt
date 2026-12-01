package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenPullToRefreshBox
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun CinemaFeedList(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    navigator: BrowseNavigator,
    listState: LazyListState,
    activeHeroIndex: MutableIntState,
    dismissedLimitedNotice: MutableState<Boolean>,
    showSiteSwitchCard: Boolean,
    showLimitedNotice: Boolean,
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
            contentPadding = PaddingValues(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier
                .fillMaxSize()
                .testTag("cinema_home_list"),
        ) {
            cinemaHero(
                actions, uiState, navigator, activeHeroIndex, isAudioSite, heroAmbientTint, hasHero,
            )

            cinemaNotices(
                actions, uiState, dismissedLimitedNotice, showSiteSwitchCard, showLimitedNotice,
                onRestore, gridColumns,
            )

            continueWatchingShelf(actions, uiState, navigator)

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
    dismissedLimitedNotice: MutableState<Boolean>,
    showSiteSwitchCard: Boolean,
    showLimitedNotice: Boolean,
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
            when (stage) {
                HomeStreamStage.AUTH_GATE -> {
                    CinemaStateFrame {
                        BrowseAuthGateCard(
                            site = activeSite,
                            detailMessage = uiState.errorMessage,
                            onOpenAccount = { navigator.openSiteAccount(activeSite.id) },
                            onRefreshStatus = actions.onRefresh,
                        )
                    }
                }
                HomeStreamStage.LOADING -> {
                    CinemaHomeSkeleton()
                }
                HomeStreamStage.ERROR -> {
                    CinemaErrorState(actions, uiState, activeSite, navigator)
                }
                HomeStreamStage.EMPTY -> {
                    CinemaEmptyState(actions, uiState, activeSite, navigator, isAudioSite)
                }
                HomeStreamStage.CONTENT -> {
                    CinemaFeedList(
                        actions, uiState, activeSite, navigator, listState, activeHeroIndex,
                        dismissedLimitedNotice, showSiteSwitchCard, showLimitedNotice, isAudioSite,
                        heroAmbientTint, onRestore,
                    )
                }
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
    dismissedLimitedNotice: MutableState<Boolean>,
    showSiteSwitchCard: Boolean,
    showLimitedNotice: Boolean,
    onRestore: (BrowsePosition, Int) -> Unit,
    gridColumns: Int,
) {
    if (showSiteSwitchCard) {
        item(key = "cinema_site_switch_tutorial") {
            SiteSwitchTutorialCard(
                siteCount = uiState.allSites.size,
                onOpenSwitcher = actions.onOpenSiteSwitcher,
                onDismiss = actions.onDismissTutorial,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }

    if (showLimitedNotice) {
        item(key = "cinema_limited_tag_notice") {
            LimitedTagBlockNoticeBanner(
                onDismiss = { dismissedLimitedNotice.value = true },
            )
        }
    }

    val restoredPos = uiState.restoredPosition
    if (restoredPos != null) {
        item(key = "cinema_restored_anchor") {
            RestoredAnchorBanner(
                throughPage = restoredPos.throughPage,
                onJump = { onRestore(restoredPos, gridColumns) },
                onDismiss = actions.onDismissRestoredPosition,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}
