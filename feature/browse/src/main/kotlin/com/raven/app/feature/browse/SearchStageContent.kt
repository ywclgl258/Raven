package com.raven.app.feature.browse

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imeNestedScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin

@Composable
internal fun SearchDiscoveryStage(
    queryActions: SearchQueryActions,
    saved: SavedSearchActions,
    uiState: SearchUiState,
    pluginResolver: (SiteId) -> SitePlugin?,
    navigator: BrowseNavigator,
    overlays: SearchOverlays,
    activeSite: SiteDescriptor?,
    siteShortNames: Map<SiteId, String>,
) {
    SearchDiscoveryPanel(
        mode = uiState.mode,
        activeSite = activeSite,
        searchHistory = uiState.searchHistory,
        siteShortNames = siteShortNames,
        savedSearches = uiState.savedSearches,
        trendingTags = uiState.trendingTags,
        hotTagRanking = uiState.hotTagRanking,
        hotWorksRanking = uiState.hotWorksRanking,
        watchProgressMap = uiState.watchProgressMap,
        readingProgressMap = uiState.readingProgressMap,
        onSelectHistory = saved.onSelectHistory,
        onRemoveHistory = saved.onRemoveHistory,
        onClearHistory = saved.onClearHistory,
        onApplySavedSearch = saved.onApplySavedSearch,
        onDeleteSavedSearch = saved.onDeleteSavedSearch,
        onSelectTagSlug = { slug ->
            queryActions.onQueryChange(slug)
            queryActions.onSubmitSearch()
        },
        onOpenMedia = { navigator.openSearchResultItem(pluginResolver(it.siteId), it) },
        onLongClickMedia = { overlays.actionTargetItem = it },
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.SearchStageContent(
    queryActions: SearchQueryActions,
    sites: SearchSiteActions,
    saved: SavedSearchActions,
    pagination: SearchPaginationActions,
    uiState: SearchUiState,
    pluginResolver: (SiteId) -> SitePlugin?,
    navigator: BrowseNavigator,
    overlays: SearchOverlays,
    activeSite: SiteDescriptor?,
    siteShortNames: Map<SiteId, String>,
    controlsVisible: MutableState<Boolean>,
    resultsAtTop: MutableState<Boolean>,
    autoHideScrollConnection: NestedScrollConnection,
    headerEnter: EnterTransition,
    headerExit: ExitTransition,
) {
    val stageState = rememberSaveableStateHolder()
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .imePadding()
            .imeNestedScroll()
            .nestedScroll(autoHideScrollConnection),
    ) {
        val searchStage = when (uiState.mode) {
            SearchMode.SINGLE_SITE -> if (uiState.hasSearchedSingleSite) "single_results" else "discovery"
            SearchMode.CROSS_SITE -> if (uiState.hasSearchedCrossSite) "cross_results" else "discovery"
        }
        stageState.SaveableStateProvider(searchStage) {
            when (searchStage) {
                "discovery" -> {
                    SearchDiscoveryStage(
                        queryActions, saved, uiState, pluginResolver, navigator, overlays, activeSite,
                        siteShortNames,
                    )
                }
                "single_results" -> {
                    SingleSiteResultsBody(
                        uiState = uiState,
                        activePlugin = activeSite?.id?.let(pluginResolver),
                        navigator = navigator,
                        onRetry = queryActions.onSubmitSearch,
                        onLoadMore = pagination.onLoadMoreSingleSite,
                        onItemLongClick = { overlays.actionTargetItem = it },
                        onAtTopChange = { resultsAtTop.value = it },
                    )
                }
                else -> {
                    CrossSiteResultsBody(
                        uiState = uiState,
                        pluginResolver = pluginResolver,
                        navigator = navigator,
                        statusBarVisible = controlsVisible.value,
                        statusBarEnter = headerEnter,
                        statusBarExit = headerExit,
                        onToggleFilterSite = sites.onToggleCrossSiteFilter,
                        onRetrySite = pagination.onRetryCrossSite,
                        onLoadMoreSite = pagination.onLoadMoreCrossSite,
                        onRetryAll = queryActions.onSubmitSearch,
                        onItemLongClick = { overlays.actionTargetItem = it },
                        onAtTopChange = { resultsAtTop.value = it },
                    )
                }
            }
        }
    }
}
