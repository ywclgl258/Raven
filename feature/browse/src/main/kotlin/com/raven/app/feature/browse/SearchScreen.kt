package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
    homeSearch: HomeSearchContext? = null,
    viewModel: SearchViewModel = koinViewModel(
        key = "search_$route",
        parameters = { parametersOf(route, homeSearch) },
    ),
    safeCoverMode: Boolean = LocalSafeCoverMode.current,
    onToggleSafeCoverMode: (() -> Unit)? = null,
    onNavigateBack: (() -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val historySiteId = uiState.mode.historySiteId(uiState.activeSite?.id)
    val shelves by viewModel.shelfPickerShelves.collectAsStateWithLifecycle()
    val inspectedShelfIds by viewModel.inspectedShelfIds.collectAsStateWithLifecycle()
    val favoriteKeys by viewModel.favoriteKeys.collectAsStateWithLifecycle()
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()

    val actions = remember(
        viewModel,
        uiState.mode,
        historySiteId,
        favoriteKeys,
        downloadStates,
        shelves,
        inspectedShelfIds,
    ) {
        buildSearchScreenActions(
            viewModel = viewModel,
            mode = uiState.mode,
            historySiteId = historySiteId,
            favoriteKeys = favoriteKeys,
            downloadStates = downloadStates,
            shelves = shelves,
            selectedShelfIds = inspectedShelfIds,
        )
    }
    val callbacks = remember(viewModel, navigator, onNavigateBack) {
        SearchScreenCallbacks(
            onResolveLinkText = viewModel::resolveOpenLinkPreview,
            onOpenResolvedLink = { navigator.openResolvedLink(it) },
            onCompleteSearchTutorial = viewModel::completeSearchTutorial,
            onSkipAllTutorials = viewModel::skipAllTutorials,
            onNavigateBack = onNavigateBack,
        )
    }

    SearchScreenContent(
        uiState = uiState,
        actions = actions,
        callbacks = callbacks,
        chrome = SearchScreenChrome(
            safeCoverMode = safeCoverMode,
            actionMessage = actionMessage,
            onDismissActionMessage = viewModel::clearActionMessage,
            onToggleSafeCoverMode = onToggleSafeCoverMode,
        ),
        pluginResolver = viewModel::getPlugin,
        navigator = navigator,
        modifier = modifier,
    )
}

/** 把 ViewModel 的回调打包成搜索页的动作对象，避免在纵向传递链上逐个透传数十个 lambda。 */
private fun buildSearchScreenActions(
    viewModel: SearchViewModel,
    mode: SearchMode,
    historySiteId: SiteId?,
    favoriteKeys: Set<String>,
    downloadStates: Map<String, MediaCardDownloadState>,
    shelves: List<ShelfWithSummary>,
    selectedShelfIds: Set<String>,
): SearchScreenActions = SearchScreenActions(
    query = SearchQueryActions(
        onSetMode = viewModel::setMode,
        onQueryChange = viewModel::updateQuery,
        onClearQuery = viewModel::clearQuery,
        onSubmitSearch = { viewModel.submitSearch() },
        onApplySuggestion = { sug -> viewModel.applyTagSuggestion(sug, autoSubmit = true) },
        onSelectScope = viewModel::selectScope,
        onSelectMediaKind = viewModel::selectMediaKind,
        onSelectSort = viewModel::selectSort,
        onApplyAdvancedFilters = { filters, lang -> viewModel.applyAdvancedFilters(filters, lang, autoSubmit = true) },
        onApplyDateRange = viewModel::setDateRange,
        onResetAdvancedFilters = { viewModel.clearAdvancedFilters(autoSubmit = false) },
        onResetAllFilters = { viewModel.resetAllFilters(autoSubmit = true) },
    ),
    tags = SearchTagActions(onSelectTagScope = viewModel::selectTagSearchScope),
    sites = SearchSiteActions(
        onSelectActiveSite = viewModel::selectActiveSite,
        onTogglePinSite = viewModel::togglePinnedSite,
        onSelectStartupDefaultSite = viewModel::setStartupDefaultSiteId,
        onReorderPinnedSites = viewModel::reorderPinnedSites,
        onSetDynamicSiteSorting = viewModel::setDynamicSiteSorting,
        onSelectAllCrossSites = viewModel::selectAllCrossSearchSites,
        onToggleCrossSitesByKind = viewModel::toggleCrossSearchSitesByKind,
        onApplyCrossSites = viewModel::applyCrossSearchSites,
        onToggleCrossSiteFilter = viewModel::toggleCrossSiteResultFilter,
    ),
    saved = SavedSearchActions(
        onSelectHistory = viewModel::selectHistoryEntry,
        onRemoveHistory = viewModel::removeHistoryEntry,
        onClearHistory = { historySiteId?.let(viewModel::clearSiteHistory) },
        onSaveSearch = viewModel::saveCurrentSearch,
        onApplySavedSearch = { viewModel.applySavedSearch(it, fromMode = mode) },
        onDeleteSavedSearch = viewModel::deleteSavedSearch,
        onDismissSavedNotice = viewModel::dismissSavedSearchNotice,
    ),
    pagination = SearchPaginationActions(
        onRetryCrossSite = viewModel::retryCrossSite,
        onLoadMoreCrossSite = viewModel::loadMoreCrossSite,
        onLoadMoreSingleSite = viewModel::loadNextSingleSitePage,
    ),
    media = BrowseCardActions(
        onToggleWatchLater = viewModel::toggleWatchLater,
        favoriteKeys = favoriteKeys,
        downloadStates = downloadStates,
        onToggleFavorite = viewModel::toggleFavorite,
        onDownloadMedia = viewModel::downloadMedia,
        shelves = shelves,
        selectedShelfIds = selectedShelfIds,
        onInspectShelfTarget = viewModel::inspectShelfTarget,
        onToggleShelfMembership = viewModel::setShelfMembership,
        onCreateShelfAndAdd = viewModel::createShelfAndAdd,
    ),
)

@Composable
internal fun SearchScreenContent(
    uiState: SearchUiState,
    actions: SearchScreenActions,
    callbacks: SearchScreenCallbacks,
    chrome: SearchScreenChrome,
    pluginResolver: (SiteId) -> SitePlugin?,
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
) {
    SearchDestination(
        actions = actions,
        uiState = uiState,
        callbacks = callbacks,
        chrome = chrome,
        pluginResolver = pluginResolver,
        navigator = navigator,
        modifier = modifier,
    )
}

@Immutable
internal class SearchQueryActions(
    val onSetMode: (SearchMode) -> Unit,
    val onQueryChange: (String) -> Unit,
    val onClearQuery: () -> Unit,
    val onSubmitSearch: () -> Unit,
    val onApplySuggestion: (TagSuggestion) -> Unit,
    val onSelectScope: (SearchScope) -> Unit,
    val onSelectMediaKind: (MediaKind) -> Unit,
    val onSelectSort: (FeedSort) -> Unit,
    val onApplyAdvancedFilters: (AdvancedSearchFilters, ComicLanguage) -> Unit,
    val onApplyDateRange: (String?, String?) -> Unit,
    val onResetAdvancedFilters: () -> Unit,
    val onResetAllFilters: () -> Unit = {},
)

/** Tag-chip scope handoffs kept apart from the main query callbacks. */
@Immutable
internal class SearchTagActions(
    val onSelectTagScope: (SearchScope) -> Unit,
)

@Immutable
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

@Immutable
internal class SavedSearchActions(
    val onSelectHistory: (SearchHistoryEntry) -> Unit,
    val onRemoveHistory: (SearchHistoryEntry) -> Unit,
    val onClearHistory: () -> Unit,
    val onSaveSearch: (String) -> Unit,
    val onApplySavedSearch: (SavedSearch) -> Unit,
    val onDeleteSavedSearch: (String) -> Unit,
    val onDismissSavedNotice: () -> Unit,
)

@Immutable
internal class SearchPaginationActions(
    val onRetryCrossSite: (SiteId) -> Unit,
    val onLoadMoreCrossSite: (SiteId) -> Unit,
    val onLoadMoreSingleSite: () -> Unit,
)
