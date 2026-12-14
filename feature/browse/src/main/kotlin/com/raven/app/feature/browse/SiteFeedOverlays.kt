package com.raven.app.feature.browse

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import com.raven.app.core.model.MediaItem
import com.raven.app.core.sitespi.SitePlugin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFeedCardActions(
    uiState: SiteFeedUiState,
    plugin: SitePlugin?,
    navigator: BrowseNavigator,
    cards: BrowseCardBundle,
    actionTargetItem: MutableState<MediaItem?>,
) {
    MediaCardActionAndShelfHost(
        targetItem = actionTargetItem.value,
        site = plugin?.descriptor,
        navigator = navigator,
        watchLaterKeys = uiState.watchLaterKeys,
        shelfActions = MediaCardShelfActions(
            shelves = cards.shelves,
            selectedShelfIds = cards.selectedShelfIds,
            onInspectShelfTarget = cards.onInspectShelfTarget,
            onToggleShelfMembership = cards.onToggleShelfMembership,
            onCreateShelfAndAdd = cards.onCreateShelfAndAdd,
        ),
        onDismiss = { actionTargetItem.value = null },
        onOpen = { navigator.openSearchResultItem(plugin, it, uiState.watchLaterFeed) },
        onToggleWatchLater = cards.onToggleWatchLater,
        onSearchSimilar = { slug ->
            navigator.openSearch(
                initialQuery = slug,
                crossSite = false,
                sourceSiteId = uiState.site?.id,
            )
        },
        favoriteKeys = cards.favoriteKeys,
        onToggleFavorite = cards.onToggleFavorite,
        downloadStateByKey = cards.downloadStates,
        onDownload = cards.onDownloadMedia,
    )
}
