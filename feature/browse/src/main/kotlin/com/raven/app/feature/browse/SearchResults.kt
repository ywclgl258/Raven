package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin

private val SearchUiState.singleSitePaging: BrowseGridPaging
    get() = BrowseGridPaging(singleSiteLoadingMore, singleSitePaginationError, singleSiteHasMore)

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
    val watchProgress = remember(uiState.watchProgressMap, activeSite.id) {
        siteScopedProgress(uiState.watchProgressMap, activeSite.id)
    }
    val readingProgress = remember(uiState.readingProgressMap, activeSite.id) {
        siteScopedProgress(uiState.readingProgressMap, activeSite.id)
    }
    val paging = uiState.singleSitePaging
    val onOpen: (MediaItem) -> Unit = { navigator.openSearchResultItem(activePlugin, it) }
    val items = uiState.singleSiteItems
    val hasVideos = items.any { it.kind.isVideo }
    val hasGalleries = items.any { !it.kind.isVideo }
    when {
        // 渲染分支只看结果条目的真实类型，不看请求的 effectiveMediaKind：
        // PixiBB 同一查询可能只回视频或只回图集，或两类混合。
        hasVideos && hasGalleries -> SingleSiteMixedKindGrid(
            items = items,
            siteId = activeSite.id,
            watchProgress = watchProgress,
            readingProgress = readingProgress,
            paging = paging,
            onItemClick = onOpen,
            onItemLongClick = onItemLongClick,
            onLoadNextPage = onLoadMore,
            onAtTopChange = onAtTopChange,
        )
        hasVideos -> ExploreVideoGrid(
            items, watchProgress, paging, onOpen, onItemLongClick, onLoadMore,
            onAtTopChange = onAtTopChange,
        )
        else -> ExploreGalleryGrid(
            activeSite.id, items, readingProgress, paging, onOpen, onItemLongClick, onLoadMore,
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
    onChangeSite: (() -> Unit)? = null,
) {
    BrowseSiteErrorState(
        message = uiState.singleSiteError ?: "搜索失败",
        navigator = navigator,
        onRetry = onRetry,
        site = activeSite,
        connectionIssue = uiState.singleSiteConnectionIssue,
        onChangeSite = onChangeSite,
    )
}

@Composable
internal fun SingleSiteEmptyResults(
    uiState: SearchUiState,
    onLoadMore: () -> Unit,
    onRecover: (() -> Unit)?,
) {
    if (uiState.singleSiteFilteredOutCount > 0 && uiState.singleSiteHasMore) {
        FilteredEmptyWithMoreState(
            filteredOutCount = uiState.singleSiteFilteredOutCount,
            isLoadingMore = uiState.singleSiteLoadingMore,
            onLoadNextPage = onLoadMore,
        )
    } else {
        val more = uiState.singleSiteHasMore && !uiState.singleSiteLoadingMore
        val filtered = uiState.activeAdvancedFilterCount > 0
        val recoverLabel = if (filtered) "清除筛选并重搜" else "修改关键词"
        RavenEmptyState(
            title = "没有找到匹配结果",
            message = if (filtered) "当前筛选条件下没有匹配的作品。" else "试试更短的关键词，或切换到跨站搜索。",
            icon = RavenIcons.Outlined.Search,
            actionLabel = if (more) "加载下一页" else recoverLabel,
            onActionClick = if (more) onLoadMore else onRecover,
        )
    }
}

/** 轻量说明：本次结果由模糊回退（改写查询/简繁转换/去噪）命中时展示改写标签。 */
@Composable
internal fun FuzzyMatchHint(hint: String?, modifier: Modifier = Modifier) {
    if (hint == null) return
    Text(
        text = stringResource(R.string.browse_search_fuzzy_hint, hint),
        style = MaterialTheme.typography.labelSmall,
        color = LocalRavenColors.current.inkSecondary,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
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
    onRecover: (() -> Unit)? = null,
    onChangeSite: (() -> Unit)? = null,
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
                    modifier = Modifier.fillMaxSize().testTag("search_auth_required"),
                    site = activeSite,
                    detailMessage = uiState.singleSiteError,
                    onOpenAccount = { navigator.openSiteAccount(activeSite.id) },
                    onRefreshStatus = onRetry,
                )
            }
            SearchStage.Loading -> {
                SearchActiveLoadingState(subtitle = "正在检索 ${activeSite.shortName}…", onChangeSite = onChangeSite) {
                    ExploreLoadingGrid(isVideo = uiState.effectiveMediaKind == MediaKind.VIDEO, siteId = activeSite.id)
                }
            }
            SearchStage.Error -> {
                SingleSiteResultsError(uiState, navigator, onRetry, activeSite, onChangeSite)
            }
            SearchStage.Empty -> {
                SingleSiteEmptyResults(uiState, onLoadMore, onRecover)
            }
            SearchStage.Directory -> {
                DirectoryResultsGrid(
                    uiState.singleSiteItems, activeSite.displayName, uiState.singleSitePaging,
                    tag = "single_site_directory_results",
                    onOpen = { navigator.openSearchResultItem(activePlugin, it) },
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
