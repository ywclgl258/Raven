package com.raven.app.feature.browse

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.model.MediaItem
import com.raven.app.core.sitespi.SitePlugin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFeedCardActions(
    uiState: SiteFeedUiState,
    plugin: SitePlugin?,
    navigator: BrowseNavigator,
    onToggleWatchLater: (MediaItem) -> Unit,
    favoriteKeys: Set<String>,
    downloadStates: Map<String, MediaCardDownloadState>,
    onToggleFavorite: ((MediaItem) -> Unit)?,
    onDownloadMedia: ((MediaItem) -> Unit)?,
    shelves: List<ShelfWithSummary>,
    selectedShelfIds: Set<String>,
    onInspectShelfTarget: (MediaItem?) -> Unit,
    onToggleShelfMembership: (shelfId: String, item: MediaItem, add: Boolean) -> Unit,
    onCreateShelfAndAdd: (name: String, item: MediaItem) -> Unit,
    actionTargetItem: MutableState<MediaItem?>,
) {
    MediaCardActionAndShelfHost(
        targetItem = actionTargetItem.value,
        site = plugin?.descriptor,
        navigator = navigator,
        watchLaterKeys = uiState.watchLaterKeys,
        shelves = shelves,
        selectedShelfIds = selectedShelfIds,
        onInspectShelfTarget = onInspectShelfTarget,
        onDismiss = { actionTargetItem.value = null },
        onOpen = { navigator.openSearchResultItem(plugin, it) },
        onToggleWatchLater = onToggleWatchLater,
        onToggleShelfMembership = onToggleShelfMembership,
        onCreateShelfAndAdd = onCreateShelfAndAdd,
        onSearchSimilar = { slug ->
            navigator.openSearch(
                initialQuery = slug,
                crossSite = false,
                sourceSiteId = uiState.site?.id,
            )
        },
        favoriteKeys = favoriteKeys,
        onToggleFavorite = onToggleFavorite,
        downloadStateByKey = downloadStates,
        onDownload = onDownloadMedia,
    )
}
