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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * 标签热度排行由单个站点的作品与缓存标签统计而来（[buildTrendingTags] 的 `siteId` 维度），
 * 跨站模式下这些「热度」没有跨站含义，因此只在单站模式展示。
 */
internal fun shouldShowSiteTagRanking(mode: SearchMode, hasRanking: Boolean): Boolean =
    mode == SearchMode.SINGLE_SITE && hasRanking

@Composable
internal fun SearchDiscoveryPanel(
    uiState: SearchUiState,
    saved: SavedSearchActions,
    sites: SearchSiteActions,
    callbacks: SearchScreenCallbacks,
    onSelectTagSlug: (String) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onLongClickMedia: (MediaItem) -> Unit,
) {
    val crossSite = uiState.mode == SearchMode.CROSS_SITE
    val listState = rememberLazyListState()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val hideIme: () -> Unit = { focus.clearFocus(); keyboard?.hide() }
    val savedWithDismiss = saved.withImeDismiss(hideIme)
    RavenReselectScrollEffect(listState)
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize().testTag("search_discovery_panel"),
    ) {
        if (uiState.showSearchTutorial && uiState.query.isBlank()) {
            item(key = "guide", contentType = "guide") {
                SearchTutorial(uiState, callbacks.onCompleteSearchTutorial, callbacks.onSkipAllTutorials)
            }
        }
        if (crossSite && uiState.searchableSites.isNotEmpty()) {
            item(key = "kinds", contentType = "kinds") {
                CrossSiteQuickKinds(
                    uiState.searchableSites, uiState.selectedCrossSiteIds,
                    sites.onSelectAllCrossSites, sites.onToggleCrossSitesByKind,
                )
            }
        }
        if (uiState.searchHistory.isNotEmpty()) {
            item(key = "history", contentType = "shortcuts") {
                SearchHistorySection(uiState.searchHistory, savedWithDismiss)
            }
        }
        if (uiState.savedSearches.isNotEmpty()) {
            item(key = "saved", contentType = "shortcuts") {
                SavedSearchSection(uiState.savedSearches, savedWithDismiss)
            }
        }
        if (shouldShowSiteTagRanking(uiState.mode, uiState.trendingTags.isNotEmpty())) {
            item(key = "tags", contentType = "tags") {
                TrendingTagSection(uiState.trendingTags, uiState.hotTagRanking, onSelectTagSlug)
            }
        }
        if (!crossSite && uiState.hotWorksRanking.isNotEmpty()) {
            item(key = "works", contentType = "works") {
                HotWorksShelf(
                    uiState.activeSite, uiState.hotWorksRanking, uiState.watchProgressMap, uiState.readingProgressMap,
                    onOpenMedia = { hideIme(); onOpenMedia(it) },
                    onLongClickMedia = { hideIme(); onLongClickMedia(it) },
                )
            }
        }
        val noSites = crossSite && uiState.searchableSites.isEmpty()
        if (noSites || (!crossSite && uiState.searchHistory.isEmpty() && uiState.savedSearches.isEmpty() &&
            uiState.trendingTags.isEmpty() && uiState.hotWorksRanking.isEmpty())
        ) {
            item(key = "empty", contentType = "empty") {
                RavenEmptyState(
                    title = stringResource(if (noSites) R.string.browse_search_no_sites else R.string.browse_search_empty),
                    message = stringResource(if (noSites) R.string.browse_search_no_sites_hint else R.string.browse_search_query_hint),
                    icon = RavenIcons.Outlined.Search,
                )
            }
        }
    }
}

private fun SavedSearchActions.withImeDismiss(hideIme: () -> Unit): SavedSearchActions = SavedSearchActions(
    onSelectHistory = { hideIme(); onSelectHistory(it) },
    onRemoveHistory = onRemoveHistory,
    onClearHistory = onClearHistory,
    onSaveSearch = onSaveSearch,
    onApplySavedSearch = { hideIme(); onApplySavedSearch(it) },
    onDeleteSavedSearch = onDeleteSavedSearch,
    onDismissSavedNotice = onDismissSavedNotice,
)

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
