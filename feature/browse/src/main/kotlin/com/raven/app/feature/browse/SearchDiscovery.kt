package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.distinctUntilChanged

/** 搜索发现面板：历史、保存的搜索、热门标签与作品榜单。从 `SearchScreen.kt` 拆出，包名与 `testTag` 契约不变。 */
/**
 * 标签热度排行由单个站点的作品与缓存标签统计而来（[buildTrendingTags] 的 `siteId` 维度），
 * 跨站模式下这些「热度」没有跨站含义，因此只在单站模式展示。
 */
internal fun shouldShowSiteTagRanking(mode: SearchMode, hasRanking: Boolean): Boolean =
    mode == SearchMode.SINGLE_SITE && hasRanking

@Composable
internal fun SearchDiscoveryPanel(
    mode: SearchMode,
    activeSite: SiteDescriptor?,
    searchHistory: List<SearchHistoryEntry>,
    savedSearches: List<SavedSearch>,
    siteShortNames: Map<SiteId, String>,
    trendingTags: List<SearchTrendingTag>,
    hotTagRanking: List<SearchTrendingTag>,
    hotWorksRanking: List<MediaItem>,
    watchProgressMap: Map<String, Float>,
    readingProgressMap: Map<String, Float>,
    onSelectHistory: (SearchHistoryEntry) -> Unit,
    onRemoveHistory: (SearchHistoryEntry) -> Unit,
    onClearHistory: () -> Unit,
    onApplySavedSearch: (SavedSearch) -> Unit,
    onDeleteSavedSearch: (String) -> Unit,
    onSelectTagSlug: (String) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onLongClickMedia: (MediaItem) -> Unit,
    onAtTopChange: ((Boolean) -> Unit)? = null,
) {
    val showRankedTags = shouldShowSiteTagRanking(mode, hotTagRanking.isNotEmpty())
    val isEmpty = searchHistory.isEmpty() && savedSearches.isEmpty() && trendingTags.isEmpty() &&
        !showRankedTags && hotWorksRanking.isEmpty()
    if (isEmpty) {
        RavenEmptyState(
            title = "开始探索与检索",
            message = "输入关键词、英文或中文标签开始搜索；可随时切换单站高级筛选或跨站并发搜索。",
            icon = RavenIcons.Outlined.Search,
        )
        return
    }

    val discoveryListState = rememberLazyListState()
    RavenReselectScrollEffect(discoveryListState)
    ReportSearchListTop(discoveryListState, onAtTopChange)
    LazyColumn(
        state = discoveryListState,
        contentPadding = PaddingValues(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        modifier = Modifier
            .fillMaxSize()
            .testTag("search_discovery_panel"),
    ) {
        if (savedSearches.isNotEmpty()) {
            item(key = "saved_searches_block") {
                SavedSearchSection(savedSearches, onApplySavedSearch, onDeleteSavedSearch)
            }
        }
        if (searchHistory.isNotEmpty()) {
            item(key = "search_history_block") {
                SearchHistorySection(
                    searchHistory, siteShortNames, onSelectHistory, onRemoveHistory, onClearHistory,
                )
            }
        }

        if (trendingTags.isNotEmpty()) {
            item(key = "search_trending_tags_block") {
                TrendingTagSection(activeSite, trendingTags, onSelectTagSlug)
            }
        }

        if (hotWorksRanking.isNotEmpty()) {
            item(key = "search_hot_works_ranking_block") {
                HotWorksShelf(
                    activeSite, hotWorksRanking, watchProgressMap, readingProgressMap, onOpenMedia,
                    onLongClickMedia,
                )
            }
        }

        if (showRankedTags) {
            item(key = "search_hot_tag_ranking_block") {
                RankedTagsSection(hotTagRanking, onSelectTagSlug)
            }
        }
    }
}

@Composable
internal fun ReportSearchListTop(state: LazyListState, onAtTopChange: ((Boolean) -> Unit)?) {
    if (onAtTopChange != null) {
        val currentCallback by rememberUpdatedState(onAtTopChange)
        LaunchedEffect(state) {
            snapshotFlow {
                SearchControlsVisibility.isAtAbsoluteTop(
                    firstVisibleItemIndex = state.firstVisibleItemIndex,
                    firstVisibleItemScrollOffset = state.firstVisibleItemScrollOffset,
                )
            }
                .distinctUntilChanged()
                .collect { atTop -> currentCallback(atTop) }
        }
    }
}
