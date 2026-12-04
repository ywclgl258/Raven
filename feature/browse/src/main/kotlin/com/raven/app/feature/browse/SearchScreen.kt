package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.common.TagSuggestion
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun SearchScreen(
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
    route: RavenRoute.Search = RavenRoute.Search(),
    viewModel: SearchViewModel = koinViewModel(
        key = "search_$route",
        parameters = { parametersOf(route) },
    ),
    safeCoverMode: Boolean = LocalSafeCoverMode.current,
    onToggleSafeCoverMode: (() -> Unit)? = null,
    onNavigateBack: (() -> Unit)? = null,
) {
    val uiState = viewModel.uiState.collectAsStateWithLifecycle().value
    val historySiteId = uiState.mode.historySiteId(uiState.activeSite?.id)
    val shelves by viewModel.shelfPickerShelves.collectAsStateWithLifecycle()
    val inspectedShelfIds by viewModel.inspectedShelfIds.collectAsStateWithLifecycle()
    val favoriteKeys by viewModel.favoriteKeys.collectAsStateWithLifecycle()
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()

    SearchScreenContent(
        uiState = uiState,
        pluginResolver = viewModel::getPlugin,
        navigator = navigator,
        onResolveLinkText = viewModel::resolveOpenLinkPreview,
        onOpenResolvedLink = { navigator.openResolvedLink(it) },
        onSetMode = viewModel::setMode,
        onSelectActiveSite = viewModel::selectActiveSite,
        onTogglePinSite = viewModel::togglePinnedSite,
        onReorderPinnedSites = viewModel::reorderPinnedSites,
        onSetDynamicSiteSorting = viewModel::setDynamicSiteSorting,
        onSelectStartupDefaultSite = viewModel::setStartupDefaultSiteId,
        onQueryChange = viewModel::updateQuery,
        onClearQuery = viewModel::clearQuery,
        onSubmitSearch = { viewModel.submitSearch() },
        onApplySuggestion = { sug -> viewModel.applyTagSuggestion(sug, autoSubmit = true) },
        onSelectScope = viewModel::selectScope,
        onSelectSort = viewModel::selectSort,
        onApplyAdvancedFilters = { filters, lang ->
            viewModel.applyAdvancedFilters(filters, lang, autoSubmit = true)
        },
        onResetAdvancedFilters = { viewModel.clearAdvancedFilters(autoSubmit = false) },
        onApplyDateRange = viewModel::setDateRange,
        onSelectHistory = viewModel::selectHistoryEntry,
        onRemoveHistory = viewModel::removeHistoryEntry,
        onClearHistory = { historySiteId?.let(viewModel::clearSiteHistory) },
        onSaveSearch = viewModel::saveCurrentSearch,
        onApplySavedSearch = { viewModel.applySavedSearch(it, fromMode = uiState.mode) },
        onDeleteSavedSearch = viewModel::deleteSavedSearch,
        onDismissSavedNotice = viewModel::dismissSavedSearchNotice,
        onSelectAllCrossSites = viewModel::selectAllCrossSearchSites,
        onToggleCrossSitesByKind = viewModel::toggleCrossSearchSitesByKind,
        onApplyCrossSites = viewModel::applyCrossSearchSites,
        onToggleCrossSiteFilter = viewModel::toggleCrossSiteResultFilter,
        onRetryCrossSite = viewModel::retryCrossSite,
        onLoadMoreCrossSite = viewModel::loadMoreCrossSite,
        onLoadMoreSingleSite = viewModel::loadNextSingleSitePage,
        onToggleWatchLater = viewModel::toggleWatchLater,
        shelves = shelves,
        selectedShelfIds = inspectedShelfIds,
        onInspectShelfTarget = viewModel::inspectShelfTarget,
        onToggleShelfMembership = viewModel::setShelfMembership,
        onCreateShelfAndAdd = viewModel::createShelfAndAdd,
        onCompleteSearchTutorial = viewModel::completeSearchTutorial,
        onSkipAllTutorials = viewModel::skipAllTutorials,
        favoriteKeys = favoriteKeys,
        downloadStates = downloadStates,
        onToggleFavorite = viewModel::toggleFavorite,
        onDownloadMedia = viewModel::downloadMedia,
        actionMessage = actionMessage,
        onDismissActionMessage = viewModel::clearActionMessage,
        safeCoverMode = safeCoverMode,
        onToggleSafeCoverMode = onToggleSafeCoverMode,
        modifier = modifier,
        onNavigateBack = onNavigateBack,
    )
}

@Composable
fun SearchScreenContent(
    uiState: SearchUiState,
    pluginResolver: (SiteId) -> SitePlugin?,
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
    onResolveLinkText: (String) -> OpenLinkPreview? = { null },
    onOpenResolvedLink: (OpenLinkPreview) -> Unit = {},
    onSetMode: (SearchMode) -> Unit,
    onSelectActiveSite: (SiteId) -> Unit,
    onTogglePinSite: (SiteId) -> Unit,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onSubmitSearch: () -> Unit,
    onApplySuggestion: (TagSuggestion) -> Unit,
    onSelectScope: (SearchScope) -> Unit,
    onSelectSort: (FeedSort) -> Unit,
    onApplyAdvancedFilters: (AdvancedSearchFilters, ComicLanguage) -> Unit,
    onResetAdvancedFilters: () -> Unit,
    onSelectHistory: (SearchHistoryEntry) -> Unit,
    onRemoveHistory: (SearchHistoryEntry) -> Unit,
    onClearHistory: () -> Unit,
    onSaveSearch: (String) -> Unit,
    onApplySavedSearch: (SavedSearch) -> Unit,
    onDeleteSavedSearch: (String) -> Unit,
    onDismissSavedNotice: () -> Unit,
    onSelectAllCrossSites: () -> Unit,
    onToggleCrossSitesByKind: (MediaKind) -> Unit,
    onApplyCrossSites: (Collection<SiteId>) -> Unit,
    onToggleCrossSiteFilter: (SiteId) -> Unit,
    onRetryCrossSite: (SiteId) -> Unit,
    onLoadMoreCrossSite: (SiteId) -> Unit,
    onLoadMoreSingleSite: () -> Unit,
    onToggleWatchLater: (MediaItem) -> Unit,
    onSelectStartupDefaultSite: (SiteId?) -> Unit = {},
    onReorderPinnedSites: (List<SiteId>) -> Unit = {},
    onSetDynamicSiteSorting: (Boolean) -> Unit = {},
    favoriteKeys: Set<String> = emptySet(),
    downloadStates: Map<String, MediaCardDownloadState> = emptyMap(),
    onToggleFavorite: ((MediaItem) -> Unit)? = null,
    onDownloadMedia: ((MediaItem) -> Unit)? = null,
    actionMessage: BrowseActionMessage? = null,
    onDismissActionMessage: (Long) -> Unit = {},
    shelves: List<ShelfWithSummary> = emptyList(),
    selectedShelfIds: Set<String> = emptySet(),
    onInspectShelfTarget: (MediaItem?) -> Unit = {},
    onToggleShelfMembership: (shelfId: String, item: MediaItem, add: Boolean) -> Unit = { _, _, _ -> },
    onCreateShelfAndAdd: (name: String, item: MediaItem) -> Unit = { _, _ -> },
    onApplyDateRange: (String?, String?) -> Unit = { _, _ -> },
    onCompleteSearchTutorial: () -> Unit = {},
    onSkipAllTutorials: () -> Unit = {},
    safeCoverMode: Boolean = LocalSafeCoverMode.current,
    onToggleSafeCoverMode: (() -> Unit)? = null,
    onNavigateBack: (() -> Unit)? = null,
) {
    val queryActions = SearchQueryActions(
        onSetMode, onQueryChange, onClearQuery, onSubmitSearch, onApplySuggestion,
        onSelectScope, onSelectSort, onApplyAdvancedFilters, onApplyDateRange,
        onResetAdvancedFilters,
    )
    val sites = SearchSiteActions(
        onSelectActiveSite, onTogglePinSite, onSelectStartupDefaultSite, onReorderPinnedSites,
        onSetDynamicSiteSorting, onSelectAllCrossSites, onToggleCrossSitesByKind,
        onApplyCrossSites, onToggleCrossSiteFilter,
    )
    val saved = SavedSearchActions(
        onSelectHistory, onRemoveHistory, onClearHistory, onSaveSearch, onApplySavedSearch,
        onDeleteSavedSearch, onDismissSavedNotice,
    )
    val pagination = SearchPaginationActions(onRetryCrossSite, onLoadMoreCrossSite, onLoadMoreSingleSite)
    val media = BrowseCardActions(
        onToggleWatchLater, favoriteKeys, downloadStates, onToggleFavorite, onDownloadMedia,
        shelves, selectedShelfIds, onInspectShelfTarget, onToggleShelfMembership, onCreateShelfAndAdd,
    )
    SearchDestination(
        queryActions, sites, saved, pagination, media, uiState, pluginResolver, navigator,
        onResolveLinkText, onOpenResolvedLink, modifier, actionMessage, onDismissActionMessage,
        onCompleteSearchTutorial, onSkipAllTutorials, safeCoverMode, onToggleSafeCoverMode, onNavigateBack,
    )
}

internal class SearchQueryActions(
    val onSetMode: (SearchMode) -> Unit,
    val onQueryChange: (String) -> Unit,
    val onClearQuery: () -> Unit,
    val onSubmitSearch: () -> Unit,
    val onApplySuggestion: (TagSuggestion) -> Unit,
    val onSelectScope: (SearchScope) -> Unit,
    val onSelectSort: (FeedSort) -> Unit,
    val onApplyAdvancedFilters: (AdvancedSearchFilters, ComicLanguage) -> Unit,
    val onApplyDateRange: (String?, String?) -> Unit,
    val onResetAdvancedFilters: () -> Unit,
)

internal class SearchSiteActions(
    val onSelectActiveSite: (SiteId) -> Unit,
    val onTogglePinSite: (SiteId) -> Unit,
    val onSelectStartupDefaultSite: (SiteId?) -> Unit,
    val onReorderPinnedSites: (List<SiteId>) -> Unit,
    val onSetDynamicSiteSorting: (Boolean) -> Unit,
    val onSelectAllCrossSites: () -> Unit,
    val onToggleCrossSitesByKind: (MediaKind) -> Unit,
    val onApplyCrossSites: (Collection<SiteId>) -> Unit,
    val onToggleCrossSiteFilter: (SiteId) -> Unit,
)

internal class SavedSearchActions(
    val onSelectHistory: (SearchHistoryEntry) -> Unit,
    val onRemoveHistory: (SearchHistoryEntry) -> Unit,
    val onClearHistory: () -> Unit,
    val onSaveSearch: (String) -> Unit,
    val onApplySavedSearch: (SavedSearch) -> Unit,
    val onDeleteSavedSearch: (String) -> Unit,
    val onDismissSavedNotice: () -> Unit,
)

internal class SearchPaginationActions(
    val onRetryCrossSite: (SiteId) -> Unit,
    val onLoadMoreCrossSite: (SiteId) -> Unit,
    val onLoadMoreSingleSite: () -> Unit,
)
