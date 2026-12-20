package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.raven.app.core.designsystem.component.ravenDismissImeOnScroll
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin

/** Single-site results plus the layer-1 fuzzy hint strip; the grid keeps the remaining height. */
@Composable
private fun SingleSiteStage(
    uiState: SearchUiState,
    activePlugin: SitePlugin?,
    navigator: BrowseNavigator,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onRecover: () -> Unit,
    onChangeSite: () -> Unit,
    onItemLongClick: (MediaItem) -> Unit,
    onAtTopChange: (Boolean) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        FuzzyMatchHint(uiState.singleSiteFallbackHint, Modifier.fillMaxWidth())
        Box(Modifier.weight(1f)) {
            SingleSiteResultsBody(
                uiState = uiState,
                activePlugin = activePlugin,
                navigator = navigator,
                onRetry = onRetry,
                onLoadMore = onLoadMore,
                onRecover = onRecover,
                onChangeSite = onChangeSite,
                onItemLongClick = onItemLongClick,
                onAtTopChange = onAtTopChange,
            )
        }
    }
}

@Composable
internal fun ColumnScope.SearchStageContent(
    actions: SearchScreenActions,
    callbacks: SearchScreenCallbacks,
    uiState: SearchUiState,
    layout: SearchLayoutState,
    pluginResolver: (SiteId) -> SitePlugin?,
    navigator: BrowseNavigator,
) {
    val stageState = rememberSaveableStateHolder()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val onAtTopChange: (Boolean) -> Unit = { atTop ->
        layout.controlsVisible.value = SearchControlsVisibility.shouldShow(false, atTop)
    }
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .ravenDismissImeOnScroll()
            .nestedScroll(layout.autoHideScrollConnection),
    ) {
        val searchStage = when (uiState.mode) {
            SearchMode.SINGLE_SITE -> if (uiState.hasSearchedSingleSite) "single_results" else "discovery"
            SearchMode.CROSS_SITE -> if (uiState.hasSearchedCrossSite) "cross_results" else "discovery"
        }
        val stageKey = if (searchStage == "discovery") {
            "discovery_${uiState.mode.name}_${uiState.mode.historySiteId(uiState.activeSite?.id)?.value}"
        } else searchStage
        stageState.SaveableStateProvider(stageKey) {
            when (searchStage) {
                "discovery" -> {
                    SearchDiscoveryPanel(
                        uiState, actions.saved, actions.sites, callbacks,
                        onSelectTagSlug = { slug ->
                            focus.clearFocus()
                            keyboard?.hide()
                            // Trending/ranked tags must not inherit a stale AUTHOR/CHARACTER scope.
                            actions.tags.onSelectTagScope(uiState.tagClickScope())
                            actions.query.onQueryChange(slug)
                            actions.query.onSubmitSearch()
                        },
                        onOpenMedia = { navigator.openSearchResultItem(pluginResolver(it.siteId), it) },
                        onLongClickMedia = { layout.overlays.actionTargetItem = it },
                    )
                }
                "single_results" -> {
                    SingleSiteStage(
                        uiState = uiState,
                        activePlugin = layout.activeSite?.id?.let(pluginResolver),
                        navigator = navigator,
                        onRetry = actions.query.onSubmitSearch,
                        onLoadMore = actions.pagination.onLoadMoreSingleSite,
                        onChangeSite = { layout.overlays.open(SearchOverlay.Sites) },
                        onRecover = if (uiState.activeAdvancedFilterCount > 0) actions.query.onResetAllFilters else layout::editQuery,
                        onItemLongClick = { layout.overlays.actionTargetItem = it },
                        onAtTopChange = onAtTopChange,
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
                        onAtTopChange = onAtTopChange,
                    )
                }
            }
        }
    }
}
