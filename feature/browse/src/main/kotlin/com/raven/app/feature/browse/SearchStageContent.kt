package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imeNestedScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin

@Composable
internal fun SearchDiscoveryStage(
    actions: SearchScreenActions,
    uiState: SearchUiState,
    layout: SearchLayoutState,
    pluginResolver: (SiteId) -> SitePlugin?,
    navigator: BrowseNavigator,
) {
    SearchDiscoveryPanel(
        data = SearchDiscoveryData(
            mode = uiState.mode,
            activeSite = layout.activeSite,
            searchHistory = uiState.searchHistory,
            savedSearches = uiState.savedSearches,
            siteShortNames = layout.siteShortNames,
            trendingTags = uiState.trendingTags,
            hotTagRanking = uiState.hotTagRanking,
            hotWorksRanking = uiState.hotWorksRanking,
            watchProgressMap = uiState.watchProgressMap,
            readingProgressMap = uiState.readingProgressMap,
        ),
        saved = actions.saved,
        onSelectTagSlug = { slug ->
            actions.query.onQueryChange(slug)
            actions.query.onSubmitSearch()
        },
        onOpenMedia = { navigator.openSearchResultItem(pluginResolver(it.siteId), it) },
        onLongClickMedia = { layout.overlays.actionTargetItem = it },
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.SearchStageContent(
    actions: SearchScreenActions,
    uiState: SearchUiState,
    layout: SearchLayoutState,
    pluginResolver: (SiteId) -> SitePlugin?,
    navigator: BrowseNavigator,
) {
    val stageState = rememberSaveableStateHolder()
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .imePadding()
            .imeNestedScroll()
            .nestedScroll(layout.autoHideScrollConnection),
    ) {
        val searchStage = when (uiState.mode) {
            SearchMode.SINGLE_SITE -> if (uiState.hasSearchedSingleSite) "single_results" else "discovery"
            SearchMode.CROSS_SITE -> if (uiState.hasSearchedCrossSite) "cross_results" else "discovery"
        }
        stageState.SaveableStateProvider(searchStage) {
            when (searchStage) {
                "discovery" -> {
                    SearchDiscoveryStage(
                        actions = actions,
                        uiState = uiState,
                        layout = layout,
                        pluginResolver = pluginResolver,
                        navigator = navigator,
                    )
                }
                "single_results" -> {
                    SingleSiteResultsBody(
                        uiState = uiState,
                        activePlugin = layout.activeSite?.id?.let(pluginResolver),
                        navigator = navigator,
                        onRetry = actions.query.onSubmitSearch,
                        onLoadMore = actions.pagination.onLoadMoreSingleSite,
                        onItemLongClick = { layout.overlays.actionTargetItem = it },
                        onAtTopChange = { layout.resultsAtTop.value = it },
                    )
                }
                else -> {
                    CrossSiteResultsBody(
                        uiState = uiState,
                        pluginResolver = pluginResolver,
                        navigator = navigator,
                        statusBarVisible = layout.controlsVisible.value,
                        statusBarEnter = layout.headerEnter,
                        statusBarExit = layout.headerExit,
                        onToggleFilterSite = actions.sites.onToggleCrossSiteFilter,
                        onRetrySite = actions.pagination.onRetryCrossSite,
                        onLoadMoreSite = actions.pagination.onLoadMoreCrossSite,
                        onRetryAll = actions.query.onSubmitSearch,
                        onItemLongClick = { layout.overlays.actionTargetItem = it },
                        onAtTopChange = { layout.resultsAtTop.value = it },
                    )
                }
            }
        }
    }
}
