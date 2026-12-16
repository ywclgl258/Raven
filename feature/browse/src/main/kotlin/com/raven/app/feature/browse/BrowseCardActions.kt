package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteDescriptor

@Immutable
internal class BrowseCardActions(
    val onToggleWatchLater: (MediaItem) -> Unit,
    val favoriteKeys: Set<String>,
    val downloadStates: Map<String, MediaCardDownloadState>,
    val onToggleFavorite: ((MediaItem) -> Unit)?,
    val onDownloadMedia: ((MediaItem) -> Unit)?,
    val shelves: List<ShelfWithSummary>,
    val selectedShelfIds: Set<String>,
    val onInspectShelfTarget: (MediaItem?) -> Unit,
    val onToggleShelfMembership: (shelfId: String, item: MediaItem, add: Boolean) -> Unit,
    val onCreateShelfAndAdd: (name: String, item: MediaItem) -> Unit,
)

@Composable
internal fun BrowseMediaSheet(
    media: BrowseCardActions,
    target: MediaItem?,
    site: SiteDescriptor?,
    navigator: BrowseNavigator,
    watchLaterKeys: Set<String>,
    onDismiss: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onSearchSimilar: (String) -> Unit,
) {
    MediaCardActionAndShelfHost(
        targetItem = target,
        site = site,
        navigator = navigator,
        watchLaterKeys = watchLaterKeys,
        shelfActions = MediaCardShelfActions(
            shelves = media.shelves,
            selectedShelfIds = media.selectedShelfIds,
            onInspectShelfTarget = media.onInspectShelfTarget,
            onToggleShelfMembership = media.onToggleShelfMembership,
            onCreateShelfAndAdd = media.onCreateShelfAndAdd,
        ),
        onDismiss = onDismiss,
        onOpen = onOpen,
        onToggleWatchLater = media.onToggleWatchLater,
        onSearchSimilar = onSearchSimilar,
        favoriteKeys = media.favoriteKeys,
        onToggleFavorite = media.onToggleFavorite,
        downloadStateByKey = media.downloadStates,
        onDownload = media.onDownloadMedia,
    )
}
