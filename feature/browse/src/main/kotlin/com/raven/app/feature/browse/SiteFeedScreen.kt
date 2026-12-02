package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.sitespi.SitePlugin
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun SiteFeedScreen(
    route: RavenRoute.SiteFeed,
    navigator: BrowseNavigator,
    modifier: Modifier = Modifier,
    viewModel: SiteFeedViewModel = koinViewModel(
        key = "site_feed_${route.siteId}_${route.section}_${route.category}_${route.query}_${route.scope}_${route.sort}_${route.page}_${route.mediaKind}_${route.includeTags.joinToString(",")}",
        parameters = { parametersOf(route) },
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val shelves by viewModel.shelfPickerShelves.collectAsStateWithLifecycle()
    val inspectedShelfIds by viewModel.inspectedShelfIds.collectAsStateWithLifecycle()
    val favoriteKeys by viewModel.favoriteKeys.collectAsStateWithLifecycle()
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val actionMessage by viewModel.actionMessage.collectAsStateWithLifecycle()

    SiteFeedScreenContent(
        uiState = uiState,
        plugin = viewModel.plugin,
        navigator = navigator,
        onSelectSort = viewModel::selectSort,
        onSelectLanguage = viewModel::selectLanguage,
        onToggleSubscribe = viewModel::toggleSubscription,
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
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteFeedScreenContent(
    uiState: SiteFeedUiState,
    plugin: SitePlugin?,
    navigator: BrowseNavigator,
    onSelectSort: (FeedSort) -> Unit,
    onSelectLanguage: (ComicLanguage) -> Unit,
    onToggleSubscribe: () -> Unit,
    onRefresh: () -> Unit,
    onLoadNextPage: () -> Unit,
    onToggleWatchLater: (MediaItem) -> Unit,
    onSaveBrowsePosition: (workId: String, throughPage: Int) -> Unit,
    modifier: Modifier = Modifier,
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
) {
    val colors = LocalRavenColors.current
    val showSortSheet = rememberSaveable { mutableStateOf(false) }
    val actionTargetItem = remember { mutableStateOf<MediaItem?>(null) }
    val dismissedLimitedNotice = rememberSaveable(uiState.site?.id?.value.orEmpty()) { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("browse_site_feed_screen"),
    ) {
        if (actionMessage != null) {
            BrowseActionMessageBanner(
                message = actionMessage,
                onDismiss = onDismissActionMessage,
            )
        }
        SiteFeedTopBar(uiState, navigator, onToggleSubscribe, showSortSheet)

        SiteFeedFilters(uiState, onSelectSort, onSelectLanguage, dismissedLimitedNotice)

        SiteFeedStream(
            uiState, plugin, navigator, onRefresh, onLoadNextPage, onSaveBrowsePosition,
            actionTargetItem,
        )
    }

    SiteFeedSortSheet(uiState, onSelectSort, showSortSheet)

    SiteFeedCardActions(
        uiState, plugin, navigator, onToggleWatchLater, favoriteKeys, downloadStates,
        onToggleFavorite, onDownloadMedia, shelves, selectedShelfIds, onInspectShelfTarget,
        onToggleShelfMembership, onCreateShelfAndAdd, actionTargetItem,
    )
}
