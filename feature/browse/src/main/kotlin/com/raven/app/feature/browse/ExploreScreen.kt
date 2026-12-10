package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.theme.LocalSafeCoverMode
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.LibraryTagPreference
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.TagRef
import org.koin.androidx.compose.koinViewModel

@Composable
fun ExploreScreen(
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
    viewModel: ExploreViewModel = koinViewModel(),
    recommendationsViewModel: ExploreRecommendationsViewModel = koinViewModel(),
    safeCoverMode: Boolean = LocalSafeCoverMode.current,
    onToggleSafeCoverMode: (() -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val shelves by viewModel.shelfPickerShelves.collectAsStateWithLifecycle()
    val inspectedShelfIds by viewModel.inspectedShelfIds.collectAsStateWithLifecycle()
    val favoriteKeys by viewModel.favoriteKeys.collectAsStateWithLifecycle()
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()
    val recommendations by recommendationsViewModel.uiState.collectAsStateWithLifecycle()
    val siteId = uiState.activeSite?.id

    ExploreScreenContent(
        uiState = uiState,
        navigator = navigator,
        recommendations = recommendations,
        onRefreshRecommendations = recommendationsViewModel::refreshRecommendations,
        onAdjustRecommendationTag = recommendationsViewModel::adjustRecommendationTag,
        onRecommendationPaneVisibility = recommendationsViewModel::setTabVisible,
        onOpenRecommendation = { item ->
            recommendationsViewModel.recordOpen(item)
            navigator.openMedia(item)
        },
        onRecommendationExposed = recommendationsViewModel::recordExposure,
        onRecommendationSkipped = { item -> recommendationsViewModel.recordSkipped(listOf(item)) },
        onRecommendationBlocked = recommendationsViewModel::blockRecommendation,
        onRestoreBlockedWorks = recommendationsViewModel::restoreBlockedWorks,
        discovery = ExploreDiscoveryActions(
            viewModel::selectKind, viewModel::openResults, viewModel::closeResults,
            viewModel::saveInterest, viewModel::setInterestEnabled, viewModel::clearInterest,
        ),
        onSelectSite = viewModel::selectSite,
        onTogglePinSite = viewModel::togglePinnedSite,
        onReorderPinnedSites = viewModel::reorderPinnedSites,
        onSetDynamicSiteSorting = viewModel::setDynamicSiteSorting,
        onSelectStartupDefaultSite = viewModel::setStartupDefaultSiteId,
        onSelectSection = { viewModel.selectSection(it, siteId) },
        onSelectSort = { viewModel.selectSort(it, siteId) },
        onSelectLanguage = { viewModel.selectLanguage(it, siteId) },
        onClearFilters = { viewModel.clearFilters(siteId) },
        onApplyAdvancedFilters = { filters, language -> viewModel.applyAdvancedFilters(filters, language, siteId) },
        onResetAdvancedFilters = { viewModel.resetAdvancedFilters(siteId) },
        onApplyDateRange = { from, to -> viewModel.setDateRange(from, to, siteId) },
        onRefresh = viewModel::refresh,
        onLoadNextPage = viewModel::loadNextPage,
        onToggleWatchLater = viewModel::toggleWatchLater,
        onSaveBrowsePosition = viewModel::saveBrowsePosition,
        shelves = shelves,
        selectedShelfIds = inspectedShelfIds,
        onInspectShelfTarget = viewModel::inspectShelfTarget,
        onToggleShelfMembership = viewModel::setShelfMembership,
        onCreateShelfAndAdd = viewModel::createShelfAndAdd,
        favoriteKeys = favoriteKeys,
        downloadStates = downloadStates,
        onToggleFavorite = viewModel::toggleFavorite,
        onDownloadMedia = viewModel::downloadMedia,
        actionMessage = actionMessage,
        onDismissActionMessage = viewModel::clearActionMessage,
        safeCoverMode = safeCoverMode,
        onToggleSafeCoverMode = onToggleSafeCoverMode,
        modifier = modifier,
    )
}

@Composable
fun ExploreScreenContent(
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
    recommendations: ExploreRecommendationsUiState = ExploreRecommendationsUiState(),
    onRefreshRecommendations: () -> Unit = {},
    onAdjustRecommendationTag: (TagRef, LibraryTagPreference) -> Unit = { _, _ -> },
    onRecommendationPaneVisibility: (Boolean) -> Unit = {},
    onOpenRecommendation: (MediaItem) -> Unit = {},
    onRecommendationExposed: (MediaItem) -> Unit = {},
    onRecommendationSkipped: (MediaItem) -> Unit = {},
    onRecommendationBlocked: (MediaItem) -> Unit = {},
    onRestoreBlockedWorks: () -> Unit = {},
    onSelectSite: (SiteId) -> Unit,
    onTogglePinSite: (SiteId) -> Unit,
    onSelectSection: (SiteSectionSpec?) -> Unit,
    onSelectSort: (FeedSort) -> Unit,
    onSelectLanguage: (ComicLanguage) -> Unit,
    onClearFilters: () -> Unit,
    onApplyAdvancedFilters: (AdvancedSearchFilters, ComicLanguage) -> Unit,
    onResetAdvancedFilters: () -> Unit,
    onApplyDateRange: (String?, String?) -> Unit,
    onRefresh: () -> Unit,
    onLoadNextPage: () -> Unit,
    onToggleWatchLater: (MediaItem) -> Unit,
    onSaveBrowsePosition: (workId: String, throughPage: Int) -> Unit,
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
    safeCoverMode: Boolean = LocalSafeCoverMode.current,
    onToggleSafeCoverMode: (() -> Unit)? = null,
    discovery: ExploreDiscoveryActions = ExploreDiscoveryActions(),
) {
    val filters = ExploreFilterActions(
        onSelectSection, onSelectSort, onSelectLanguage, onClearFilters,
        onApplyAdvancedFilters, onResetAdvancedFilters, onApplyDateRange,
    )
    val sites = BrowseSiteActions(
        onSelectSite, onTogglePinSite, onSelectStartupDefaultSite, onReorderPinnedSites,
        onSetDynamicSiteSorting,
    )
    val feed = ExploreFeedActions(onRefresh, onLoadNextPage, onSaveBrowsePosition)
    val media = BrowseCardActions(
        onToggleWatchLater, favoriteKeys, downloadStates, onToggleFavorite, onDownloadMedia,
        shelves, selectedShelfIds, onInspectShelfTarget, onToggleShelfMembership,
        onCreateShelfAndAdd,
    )
    val forYou = ExploreRecommendationActions(
        onRefreshRecommendations, onAdjustRecommendationTag, onRecommendationPaneVisibility,
        onOpenRecommendation, onRecommendationExposed, onRecommendationSkipped,
        onRecommendationBlocked, onRestoreBlockedWorks,
    )
    ExploreDestination(
        filters, sites, feed, media, forYou, uiState, navigator, recommendations, modifier,
        actionMessage, onDismissActionMessage, safeCoverMode, onToggleSafeCoverMode, discovery,
    )
}

class ExploreDiscoveryActions(
    val onSelectKind: (MediaKind) -> Unit = {},
    val onOpenResults: () -> Unit = {},
    val onCloseResults: () -> Unit = {},
    val onSaveInterest: (SiteSectionSpec?, TagRef?) -> Unit = { _, _ -> },
    val onSetInterestEnabled: (Boolean) -> Unit = {},
    val onClearInterest: () -> Unit = {},
)

internal class ExploreFilterActions(
    val onSelectSection: (SiteSectionSpec?) -> Unit,
    val onSelectSort: (FeedSort) -> Unit,
    val onSelectLanguage: (ComicLanguage) -> Unit,
    val onClearFilters: () -> Unit,
    val onApplyAdvancedFilters: (AdvancedSearchFilters, ComicLanguage) -> Unit,
    val onResetAdvancedFilters: () -> Unit,
    val onApplyDateRange: (String?, String?) -> Unit,
)

internal class BrowseSiteActions(
    val onSelectSite: (SiteId) -> Unit,
    val onTogglePinSite: (SiteId) -> Unit,
    val onSelectStartupDefaultSite: (SiteId?) -> Unit,
    val onReorderPinnedSites: (List<SiteId>) -> Unit,
    val onSetDynamicSiteSorting: (Boolean) -> Unit,
)

internal class ExploreFeedActions(
    val onRefresh: () -> Unit,
    val onLoadNextPage: () -> Unit,
    val onSaveBrowsePosition: (workId: String, throughPage: Int) -> Unit,
)

internal class ExploreRecommendationActions(
    val onRefreshRecommendations: () -> Unit,
    val onAdjustRecommendationTag: (TagRef, LibraryTagPreference) -> Unit,
    val onRecommendationPaneVisibility: (Boolean) -> Unit,
    val onOpenRecommendation: (MediaItem) -> Unit,
    val onRecommendationExposed: (MediaItem) -> Unit,
    val onRecommendationSkipped: (MediaItem) -> Unit,
    val onRecommendationBlocked: (MediaItem) -> Unit,
    val onRestoreBlockedWorks: () -> Unit,
)
