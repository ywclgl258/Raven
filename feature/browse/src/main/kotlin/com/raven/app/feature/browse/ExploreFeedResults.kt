package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun ExploreVideoResults(
    feed: ExploreFeedActions,
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    overlays: ExploreOverlays,
    scroll: ExploreFeedScroll,
    chrome: ExploreFeedChromeState,
) {
    ExploreVideoGrid(
        items = uiState.items,
        watchProgressMap = uiState.watchProgressMap,
        paging = BrowseGridPaging(
            isLoadingMore = uiState.isLoadingMore,
            paginationError = uiState.paginationErrorMessage,
            hasMore = uiState.hasMore,
            currentPage = uiState.currentPage,
        ),
        onItemClick = { navigator.openFeedMedia(it, uiState.watchLaterFeed) },
        onItemLongClick = { overlays.actionTargetItem = it },
        onLoadNextPage = feed.onLoadNextPage,
        onSaveBrowsePosition = feed.onSaveBrowsePosition,
        scrollResetKey = scroll.scrollResetKey,
        gridState = scroll.videoGridState,
        topContentPadding = chrome.topChromeReservedHeightDp + 12.dp,
    )
}

@Composable
internal fun ExploreGalleryResults(
    feed: ExploreFeedActions,
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    overlays: ExploreOverlays,
    activeSite: SiteDescriptor,
    scroll: ExploreFeedScroll,
    chrome: ExploreFeedChromeState,
) {
    ExploreGalleryGrid(
        siteId = activeSite.id,
        items = uiState.items,
        readingProgressMap = uiState.readingProgressMap,
        paging = BrowseGridPaging(
            isLoadingMore = uiState.isLoadingMore,
            paginationError = uiState.paginationErrorMessage,
            hasMore = uiState.hasMore,
            currentPage = uiState.currentPage,
        ),
        onItemClick = navigator::openMedia,
        onItemLongClick = { overlays.actionTargetItem = it },
        onLoadNextPage = feed.onLoadNextPage,
        onSaveBrowsePosition = feed.onSaveBrowsePosition,
        scrollResetKey = scroll.scrollResetKey,
        gridState = scroll.galleryGridState,
        topContentPadding = chrome.topChromeReservedHeightDp + 12.dp,
    )
}

@Composable
internal fun ExploreFeedStage(
    feed: ExploreFeedActions,
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    overlays: ExploreOverlays,
    activeSite: SiteDescriptor?,
    exploreStage: ExploreStage,
    scroll: ExploreFeedScroll,
    chrome: ExploreFeedChromeState,
) {
    RavenContentCrossfade(targetState = exploreStage) { stage ->
        when (stage) {
            ExploreStage.NoSite -> {
                BrowseFeedStateFrame(chrome.topChromeReservedHeightDp) {
                    BrowseSiteAvailability(uiState.isLoading, navigator::openSettings)
                }
            }
            ExploreStage.Auth -> {
                ExploreAuthGate(feed, uiState, navigator, activeSite, chrome)
            }
            ExploreStage.Loading -> {
                BrowseFeedStateFrame(chrome.topChromeReservedHeightDp) {
                    ExploreLoadingGrid(isVideo = uiState.effectiveMediaKind == MediaKind.VIDEO, siteId = activeSite?.id)
                }
            }
            ExploreStage.Error -> {
                ExploreFeedError(feed, uiState, navigator, activeSite, chrome)
            }
            ExploreStage.Empty -> {
                ExploreEmptyFeed(feed, uiState, chrome)
            }
            ExploreStage.Video -> {
                if (activeSite == null) return@RavenContentCrossfade
                ExploreVideoResults(feed, uiState, navigator, overlays, scroll, chrome)
            }
            ExploreStage.Gallery -> {
                if (activeSite == null) return@RavenContentCrossfade
                ExploreGalleryResults(feed, uiState, navigator, overlays, activeSite, scroll, chrome)
            }
        }
    }
}

internal fun ExploreUiState.feedStage(): ExploreStage = when {
    activeSite == null -> ExploreStage.NoSite
    authGateRequired -> ExploreStage.Auth
    isLoading && items.isEmpty() -> ExploreStage.Loading
    errorMessage != null && items.isEmpty() -> ExploreStage.Error
    items.isEmpty() -> ExploreStage.Empty
    items.first().kind == MediaKind.VIDEO -> ExploreStage.Video
    else -> ExploreStage.Gallery
}

@Composable
internal fun ExploreFeedError(
    feed: ExploreFeedActions,
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    activeSite: SiteDescriptor?,
    chrome: ExploreFeedChromeState,
) {
    BrowseFeedStateFrame(chrome.topChromeReservedHeightDp) {
        BrowseSiteErrorState(
            message = uiState.errorMessage ?: "请稍后重试",
            navigator = navigator,
            onRetry = feed.onRefresh,
            site = activeSite,
            connectionIssue = uiState.connectionIssue,
        )
    }
}

@Composable
internal fun ExploreEmptyFeed(
    feed: ExploreFeedActions,
    uiState: ExploreUiState,
    chrome: ExploreFeedChromeState,
) {
    BrowseFeedStateFrame(chrome.topChromeReservedHeightDp) {
        if (uiState.watchLaterFeed?.isEmpty == true) {
            SiteFeedEmpty(feed.onRefresh, emptySaves = true)
        } else if (uiState.filteredOutCount > 0 && uiState.hasMore) {
            FilteredEmptyWithMoreState(
                filteredOutCount = uiState.filteredOutCount,
                isLoadingMore = uiState.isLoadingMore,
                onLoadNextPage = feed.onLoadNextPage,
            )
        } else {
            val actionLabel = if (uiState.hasMore) {
                if (uiState.isLoadingMore) "加载中…" else "加载下一页"
            } else if (!uiState.hasActiveFilter) "重新加载" else null
            RavenEmptyState(
                title = "暂无匹配内容",
                message = uiState.paginationErrorMessage ?: "可尝试切换分类、排序或清除当前筛选条件。",
                actionLabel = actionLabel,
                onActionClick = if (uiState.hasMore) feed.onLoadNextPage else feed.onRefresh,
            )
        }
    }
}

@Composable
internal fun ExploreAuthGate(
    feed: ExploreFeedActions,
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    activeSite: SiteDescriptor?,
    chrome: ExploreFeedChromeState,
) {
    val site = activeSite ?: return
    BrowseFeedStateFrame(chrome.topChromeReservedHeightDp) {
        BrowseAuthGateCard(
            site = site,
            channelTitle = uiState.requestedSectionSpec?.channelLabel,
            detailMessage = uiState.errorMessage,
            onOpenAccount = { navigator.openSiteAccount(site.id) },
            onRefreshStatus = feed.onRefresh,
        )
    }
}
