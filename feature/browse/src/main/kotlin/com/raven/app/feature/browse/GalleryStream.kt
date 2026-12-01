package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenPullToRefreshBox
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun GalleryStream(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    navigator: BrowseNavigator,
    gridState: LazyStaggeredGridState,
    dismissedLimitedNotice: MutableState<Boolean>,
    showSiteSwitchCard: Boolean,
    showLimitedNotice: Boolean,
    galleryStage: HomeStreamStage,
    aspectRatioCache: MutableMap<String, Float>,
    chrome: GalleryChromeState,
    onRestore: (BrowsePosition, Int) -> Unit,
) {
    RavenPullToRefreshBox(
        isRefreshing = uiState.isRefreshing,
        onRefresh = actions.onRefresh,
        applyStatusBarsPadding = false,
        indicatorTopPadding = chrome.reservedHeight,
        modifier = Modifier.fillMaxSize(),
    ) {
        RavenContentCrossfade(
            targetState = galleryStage,
            modifier = Modifier.fillMaxSize(),
            label = "galleryHomeStageCrossfade",
        ) { stage ->
            when (stage) {
                HomeStreamStage.AUTH_GATE -> {
                    BrowseFeedStateFrame(chrome.reservedHeight) {
                        BrowseAuthGateCard(
                            site = activeSite,
                            detailMessage = uiState.errorMessage,
                            onOpenAccount = { navigator.openSiteAccount(activeSite.id) },
                            onRefreshStatus = actions.onRefresh,
                        )
                    }
                }
                HomeStreamStage.LOADING -> {
                    BrowseFeedStateFrame(chrome.reservedHeight) {
                        GalleryMasonrySkeleton()
                    }
                }
                HomeStreamStage.ERROR -> {
                    BrowseFeedStateFrame(chrome.reservedHeight) {
                        HomeFeedError(uiState, activeSite, navigator, actions.onRefresh)
                    }
                }
                HomeStreamStage.EMPTY -> {
                    GalleryEmptyState(actions, uiState, activeSite, navigator, chrome)
                }
                HomeStreamStage.CONTENT -> {
                    GalleryFeedGrid(
                        actions, uiState, navigator, gridState, dismissedLimitedNotice, showSiteSwitchCard,
                        showLimitedNotice, aspectRatioCache, chrome, onRestore,
                    )
                }
            }
        }
        BrowseRefreshFeedback(
            errorMessage = uiState.errorMessage.takeUnless { uiState.primaryItems.isEmpty() || uiState.authGateRequired },
            onRetry = actions.onRefresh,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
internal fun BrowseFeedStateFrame(top: Dp, content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().padding(top = top)) { content() }
}

@Composable
internal fun GalleryEmptyState(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    navigator: BrowseNavigator,
    chrome: GalleryChromeState,
) {
    BrowseFeedStateFrame(chrome.reservedHeight) {
        if (uiState.filteredOutCount > 0 && uiState.hasMore) {
            FilteredEmptyWithMoreState(
                filteredOutCount = uiState.filteredOutCount,
                isLoadingMore = uiState.isLoadingMore,
                onLoadNextPage = actions.onLoadNextPage,
                onManageBlockedTerms = { navigator.openBlockedTerms(activeSite.id) },
            )
        } else {
            RavenEmptyState(
                title = "暂无作品",
                message = if (uiState.supportsLanguageFilter) {
                    "当前语言或屏蔽词条件下暂无内容，可切换语言或下拉刷新。"
                } else {
                    "当前筛选或屏蔽词条件下暂无内容，可下拉刷新。"
                },
                actionLabel = "重新加载",
                onActionClick = actions.onRefresh,
            )
        }
    }
}
