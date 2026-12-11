package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.SitePlugin

@Composable
internal fun SingleSiteVideoResults(
    uiState: SearchUiState,
    activePlugin: SitePlugin?,
    navigator: BrowseNavigator,
    onLoadMore: () -> Unit,
    onItemLongClick: (MediaItem) -> Unit,
    onAtTopChange: ((Boolean) -> Unit)?,
    activeSite: SiteDescriptor,
) {
    val siteWatchMap = remember(uiState.watchProgressMap, activeSite.id) {
        val prefix = "${activeSite.id.value}:"
        uiState.watchProgressMap
            .filterKeys { it.startsWith(prefix) }
            .mapKeys { it.key.removePrefix(prefix) }
    }
    ExploreVideoGrid(
        items = uiState.singleSiteItems,
        watchProgressMap = siteWatchMap,
        paging = BrowseGridPaging(
            isLoadingMore = uiState.singleSiteLoadingMore,
            paginationError = uiState.singleSitePaginationError,
            hasMore = uiState.singleSiteHasMore,
            currentPage = 1,
        ),
        scrollResetKey = Triple(activeSite.id, uiState.submittedQuery, uiState.sort),
        onItemClick = { navigator.openSearchResultItem(activePlugin, it) },
        onItemLongClick = onItemLongClick,
        onLoadNextPage = onLoadMore,
        onAtTopChange = onAtTopChange,
    )
}

@Composable
internal fun SingleSiteGalleryResults(
    uiState: SearchUiState,
    activePlugin: SitePlugin?,
    navigator: BrowseNavigator,
    onLoadMore: () -> Unit,
    onItemLongClick: (MediaItem) -> Unit,
    onAtTopChange: ((Boolean) -> Unit)?,
    activeSite: SiteDescriptor,
) {
    val siteReadMap = remember(uiState.readingProgressMap, activeSite.id) {
        val prefix = "${activeSite.id.value}:"
        uiState.readingProgressMap
            .filterKeys { it.startsWith(prefix) }
            .mapKeys { it.key.removePrefix(prefix) }
    }
    ExploreGalleryGrid(
        siteId = activeSite.id,
        items = uiState.singleSiteItems,
        readingProgressMap = siteReadMap,
        paging = BrowseGridPaging(
            isLoadingMore = uiState.singleSiteLoadingMore,
            paginationError = uiState.singleSitePaginationError,
            hasMore = uiState.singleSiteHasMore,
            currentPage = 1,
        ),
        scrollResetKey = Triple(activeSite.id, uiState.submittedQuery, uiState.sort),
        onItemClick = { navigator.openSearchResultItem(activePlugin, it) },
        onItemLongClick = onItemLongClick,
        onLoadNextPage = onLoadMore,
        onAtTopChange = onAtTopChange,
    )
}

@Composable
internal fun SingleSiteResultsError(
    uiState: SearchUiState,
    navigator: BrowseNavigator,
    onRetry: () -> Unit,
    activeSite: SiteDescriptor,
) {
    BrowseSiteErrorState(
        message = uiState.singleSiteError ?: "搜索失败",
        navigator = navigator,
        onRetry = onRetry,
        site = activeSite,
        connectionIssue = uiState.singleSiteConnectionIssue,
    )
}

@Composable
internal fun SingleSiteEmptyResults(
    uiState: SearchUiState,
    onLoadMore: () -> Unit,
) {
    if (uiState.singleSiteFilteredOutCount > 0 && uiState.singleSiteHasMore) {
        FilteredEmptyWithMoreState(
            filteredOutCount = uiState.singleSiteFilteredOutCount,
            isLoadingMore = uiState.singleSiteLoadingMore,
            onLoadNextPage = onLoadMore,
        )
    } else {
        RavenEmptyState(
            title = "没有找到匹配结果",
            message = "可尝试更换关键词、放宽高级筛选或切换到跨站搜索。",
            icon = RavenIcons.Outlined.Search,
            actionLabel = if (uiState.singleSiteHasMore && !uiState.singleSiteLoadingMore) "加载下一页" else null,
            onActionClick = onLoadMore,
        )
    }
}

/** 搜索结果主体：单站结果、加载态与跨站结果分组。 */
@Composable
internal fun SingleSiteResultsBody(
    uiState: SearchUiState,
    activePlugin: SitePlugin?,
    navigator: BrowseNavigator,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onItemLongClick: (MediaItem) -> Unit,
    onAtTopChange: ((Boolean) -> Unit)? = null,
) {
    val activeSite = uiState.activeSite ?: return

    val singleStage = when {
        uiState.singleSiteAuthRequired -> SearchStage.Auth
        uiState.singleSiteLoading && uiState.singleSiteItems.isEmpty() -> SearchStage.Loading
        uiState.singleSiteError != null && uiState.singleSiteItems.isEmpty() -> SearchStage.Error
        uiState.singleSiteItems.isEmpty() -> SearchStage.Empty
        uiState.singleSiteIsDirectory -> SearchStage.Directory
        activeSite.primaryKind == MediaKind.VIDEO -> SearchStage.Video
        else -> SearchStage.Gallery
    }
    Column(modifier = Modifier.fillMaxSize()) {
        RavenContentCrossfade(
            targetState = singleStage,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { stage ->
            when (stage) {
                SearchStage.Auth -> {
                    BrowseAuthGateCard(
                        site = activeSite,
                        detailMessage = uiState.singleSiteError,
                        onOpenAccount = { navigator.openSiteAccount(activeSite.id) },
                        onRefreshStatus = onRetry,
                    )
                }
                SearchStage.Loading -> {
                    SearchActiveLoadingState(subtitle = "正在检索 ${activeSite.shortName}…") {
                        ExploreLoadingGrid(isVideo = activeSite.primaryKind == MediaKind.VIDEO)
                    }
                }
                SearchStage.Error -> {
                    SingleSiteResultsError(uiState, navigator, onRetry, activeSite)
                }
                SearchStage.Empty -> {
                    SingleSiteEmptyResults(uiState, onLoadMore)
                }
                SearchStage.Directory -> {
                    SingleSiteDirectoryResults(
                        uiState = uiState,
                        siteDisplayName = activeSite.displayName,
                        activePlugin = activePlugin,
                        navigator = navigator,
                        onLoadMore = onLoadMore,
                        onAtTopChange = onAtTopChange,
                    )
                }
                SearchStage.Video -> {
                    SingleSiteVideoResults(
                        uiState, activePlugin, navigator, onLoadMore, onItemLongClick, onAtTopChange,
                        activeSite,
                    )
                }
                SearchStage.Gallery -> {
                    SingleSiteGalleryResults(
                        uiState, activePlugin, navigator, onLoadMore, onItemLongClick, onAtTopChange,
                        activeSite,
                    )
                }
            }
        }
    }
}
