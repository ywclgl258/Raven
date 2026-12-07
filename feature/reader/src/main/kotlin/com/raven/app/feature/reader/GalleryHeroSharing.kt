package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.component.RavenDetailActionBar
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.Shelf

@Composable
internal fun GalleryLibraryActions(
    uiState: GalleryDetailUiState,
    detail: GalleryDetail,
    onToggleWatchLater: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleSeriesFollow: () -> Unit,
    onOpenShelfPicker: () -> Unit,
    onFindSameWork: () -> Unit,
    onOpenDownloadSheet: () -> Unit,
    onExportCbz: () -> Unit,
    item: MediaItem,
) {
    val inCustomShelf = uiState.containingShelfIds.any { it != Shelf.WATCH_LATER_ID }
    val hasCrossSiteCandidate = item.title.isNotBlank() ||
        item.author?.name?.isNotBlank() == true ||
        detail.authors.any { it.name.isNotBlank() }
    var showMoreSheet by rememberSaveable { mutableStateOf(false) }

    val primaryActions = buildGalleryPrimaryActionItems(
        uiState = uiState,
        item = item,
        inCustomShelf = inCustomShelf,
        onToggleWatchLater = onToggleWatchLater,
        onToggleFavorite = onToggleFavorite,
        onToggleSeriesFollow = onToggleSeriesFollow,
        onOpenShelfPicker = onOpenShelfPicker,
        onOpenDownloadSheet = onOpenDownloadSheet,
        onExportCbz = onExportCbz,
        onOpenMore = { showMoreSheet = true },
    )
    RavenDetailActionBar(
        actions = primaryActions,
        frosted = true,
        modifier = Modifier,
    )

    if (showMoreSheet) {
        val shelfInPrimaryBar = !uiState.seriesFollowSupported && !item.kind.isVideo
        val watchLaterInPrimaryBar = !uiState.seriesFollowSupported && item.kind.isVideo
        GalleryMoreActionsSheet(
            uiState = uiState,
            item = item,
            inCustomShelf = inCustomShelf,
            shelfInPrimaryBar = shelfInPrimaryBar,
            watchLaterInPrimaryBar = watchLaterInPrimaryBar,
            exportInPrimaryBar = uiState.isLocal,
            hasCrossSiteCandidate = hasCrossSiteCandidate,
            onToggleWatchLater = onToggleWatchLater,
            onToggleLike = onToggleLike,
            onOpenShelfPicker = onOpenShelfPicker,
            onFindSameWork = onFindSameWork,
            onExportCbz = onExportCbz,
            onDismiss = { showMoreSheet = false },
        )
    }
}
