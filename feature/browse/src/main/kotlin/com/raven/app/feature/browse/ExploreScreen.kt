package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
    val channelAccess by viewModel.channelAccess.collectAsStateWithLifecycle(initialValue = ChannelAccess())
    val state = if (!uiState.isBrowsing && uiState.availableSections.any { it.accountList != null }) {
        uiState.copy(channelAccess = channelAccess)
    } else uiState
    val actions = remember(
        viewModel,
        recommendationsViewModel,
        navigator,
        uiState,
        shelves,
        inspectedShelfIds,
        favoriteKeys,
        downloadStates,
    ) {
        exploreScreenActions(
            viewModel = viewModel,
            recommendationsViewModel = recommendationsViewModel,
            navigator = navigator,
            filters = viewModel.filterActions(uiState),
            shelves = shelves,
            selectedShelfIds = inspectedShelfIds,
            favoriteKeys = favoriteKeys,
            downloadStates = downloadStates,
        )
    }

    ExploreScreenContent(
        uiState = state,
        navigator = navigator,
        modifier = modifier,
        actions = actions,
        recommendations = recommendations,
        actionMessage = actionMessage,
        onDismissActionMessage = viewModel::clearActionMessage,
        safeCoverMode = safeCoverMode,
        onToggleSafeCoverMode = onToggleSafeCoverMode,
    )
}

/** 在屏幕入口一次性构建发现页的动作集合，内容层只负责分发。 */
private fun exploreScreenActions(
    viewModel: ExploreViewModel,
    recommendationsViewModel: ExploreRecommendationsViewModel,
    navigator: BrowseNavigator,
    filters: ExploreFilterActions,
    shelves: List<ShelfWithSummary>,
    selectedShelfIds: Set<String>,
    favoriteKeys: Set<String>,
    downloadStates: Map<String, MediaCardDownloadState>,
): ExploreScreenActions = ExploreScreenActions(
    filters = filters,
    sites = BrowseSiteActions(
        onSelectSite = viewModel::selectSite,
        onTogglePinSite = viewModel::togglePinnedSite,
        onSelectStartupDefaultSite = viewModel::setStartupDefaultSiteId,
        onReorderPinnedSites = viewModel::reorderPinnedSites,
        onSetDynamicSiteSorting = viewModel::setDynamicSiteSorting,
        onWarmCandidateSites = viewModel::warmCandidateSites,
    ),
    feed = ExploreFeedActions(
        onRefresh = viewModel::refresh,
        onLoadNextPage = viewModel::loadNextPage,
        onSaveBrowsePosition = viewModel::saveBrowsePosition,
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
    forYou = ExploreRecommendationActions(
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
    ),
    discovery = ExploreDiscoveryActions(
        onSelectKind = viewModel::selectKind,
        onOpenResults = viewModel::openResults,
        onCloseResults = viewModel::closeResults,
        onSaveInterest = viewModel::saveInterest,
        onSetInterestEnabled = viewModel::setInterestEnabled,
        onClearInterest = viewModel::clearInterest,
    ),
)

@Composable
internal fun ExploreScreenContent(
    uiState: ExploreUiState,
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
    actions: ExploreScreenActions,
    recommendations: ExploreRecommendationsUiState = ExploreRecommendationsUiState(),
    actionMessage: BrowseActionMessage? = null,
    onDismissActionMessage: (Long) -> Unit = {},
    safeCoverMode: Boolean = LocalSafeCoverMode.current,
    onToggleSafeCoverMode: (() -> Unit)? = null,
) {
    ExploreDestination(
        actions.filters, actions.sites, actions.feed, actions.media, actions.forYou,
        uiState, navigator, recommendations, modifier,
        actionMessage, onDismissActionMessage, safeCoverMode, onToggleSafeCoverMode, actions.discovery,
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

internal fun ExploreViewModel.filterActions(rendered: ExploreUiState): ExploreFilterActions {
    val siteId = rendered.activeSite?.id
    val current = filterEditGuard(rendered)
    return ExploreFilterActions(
        onSelectSection = { selectSection(it, siteId) },
        onSelectSort = { if (current()) selectSort(it, siteId) },
        onSelectLanguage = { if (current()) selectLanguage(it, siteId) },
        onClearFilters = { if (current()) clearFilters(siteId) },
        onApplyAdvancedFilters = { value, language -> if (current()) applyAdvancedFilters(value, language, siteId) },
        onResetAdvancedFilters = { if (current()) resetAdvancedFilters(siteId) },
        onApplyDateRange = { from, to -> if (current()) setDateRange(from, to, siteId) },
    )
}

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
    val onWarmCandidateSites: (List<com.raven.app.core.model.SiteDescriptor>) -> Unit = {},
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
