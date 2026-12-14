package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin

@Composable
private fun SingleSiteMediaResults(
    uiState: SearchUiState,
    activePlugin: SitePlugin?,
    navigator: BrowseNavigator,
    onLoadMore: () -> Unit,
    onItemLongClick: (MediaItem) -> Unit,
    onAtTopChange: ((Boolean) -> Unit)?,
    activeSite: SiteDescriptor,
) {
    val video = uiState.effectiveMediaKind == MediaKind.VIDEO
    val watchProgress = remember(uiState.watchProgressMap, activeSite.id) {
        siteScopedProgress(uiState.watchProgressMap, activeSite.id)
    }
    val readingProgress = remember(uiState.readingProgressMap, activeSite.id) {
        siteScopedProgress(uiState.readingProgressMap, activeSite.id)
    }
    val siteProgress = if (video) watchProgress else readingProgress
    val paging = BrowseGridPaging(
        isLoadingMore = uiState.singleSiteLoadingMore,
        paginationError = uiState.singleSitePaginationError,
        hasMore = uiState.singleSiteHasMore,
        currentPage = 1,
    )
    val onOpen: (MediaItem) -> Unit = { navigator.openSearchResultItem(activePlugin, it) }
    val hasMixedKinds = uiState.singleSiteItems.map { it.kind.isVideo }.distinct().size > 1
    when {
        // 双媒体站（如 PixiBB）的搜索结果天然混合图集与视频：每张卡片按自己的真实类型渲染，
        // 复用跨站网格的逐卡分流，不丢任何一类结果。
        hasMixedKinds -> SingleSiteMixedKindGrid(
            items = uiState.singleSiteItems,
            siteId = activeSite.id,
            watchProgress = watchProgress,
            readingProgress = readingProgress,
            paging = paging,
            onItemClick = onOpen,
            onItemLongClick = onItemLongClick,
            onLoadNextPage = onLoadMore,
            onAtTopChange = onAtTopChange,
        )
        video -> ExploreVideoGrid(
            uiState.singleSiteItems, siteProgress, paging, onOpen, onItemLongClick, onLoadMore,
            onAtTopChange = onAtTopChange,
        )
        else -> ExploreGalleryGrid(
            activeSite.id, uiState.singleSiteItems, siteProgress, paging, onOpen, onItemLongClick, onLoadMore,
            onAtTopChange = onAtTopChange,
        )
    }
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
        uiState.effectiveMediaKind == MediaKind.VIDEO -> SearchStage.Video
        else -> SearchStage.Gallery
    }
    // A fading-out empty grid can anchor the new results to the shared pagination footer.
    key(activeSite.id, uiState.effectiveMediaKind, uiState.submittedQuery, uiState.scope, uiState.sort) {
        when (singleStage) {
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
                    ExploreLoadingGrid(isVideo = uiState.effectiveMediaKind == MediaKind.VIDEO)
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
            SearchStage.Video, SearchStage.Gallery -> {
                SingleSiteMediaResults(
                    uiState, activePlugin, navigator, onLoadMore, onItemLongClick, onAtTopChange,
                    activeSite,
                )
            }
        }
    }
}

/** 把站点范围内的进度表转成以作品 id 为键的本地表（与卡片传入的 item.id 对齐）。 */
private fun siteScopedProgress(progress: Map<String, Float>, siteId: SiteId): Map<String, Float> {
    val prefix = "${siteId.value}:"
    return progress.filterKeys { it.startsWith(prefix) }.mapKeys { it.key.removePrefix(prefix) }
}
