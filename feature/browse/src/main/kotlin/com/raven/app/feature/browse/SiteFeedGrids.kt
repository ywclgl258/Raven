package com.raven.app.feature.browse

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.SitePlugin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFeedVideoGrid(
    uiState: SiteFeedUiState,
    plugin: SitePlugin?,
    navigator: BrowseNavigator,
    onLoadNextPage: () -> Unit,
    onSaveBrowsePosition: (workId: String, throughPage: Int) -> Unit,
    actionTargetItem: MutableState<MediaItem?>,
) {
    val selected = if (uiState.isIncognito || uiState.privateFeedEpoch != null) null
        else rememberSaveable { mutableStateOf<String?>(null) }
    ExploreVideoGrid(
        items = uiState.items,
        watchProgressMap = uiState.watchProgressMap,
        paging = BrowseGridPaging(
            isLoadingMore = uiState.isLoadingMore,
            paginationError = uiState.paginationErrorMessage,
            hasMore = uiState.hasMore,
            currentPage = uiState.currentPage,
        ),
        onItemClick = {
            selected?.value = it.browseKey
            navigator.openSearchResultItem(plugin, it, uiState.watchLaterFeed)
        },
        badgeProvider = { item -> "上次打开".takeIf { selected?.value == item.browseKey } ?: item.extra["sectionTitle"] },
        onItemLongClick = { actionTargetItem.value = it },
        onLoadNextPage = onLoadNextPage,
        onSaveBrowsePosition = onSaveBrowsePosition,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SiteFeedGalleryGrid(
    uiState: SiteFeedUiState,
    plugin: SitePlugin?,
    navigator: BrowseNavigator,
    onLoadNextPage: () -> Unit,
    onSaveBrowsePosition: (workId: String, throughPage: Int) -> Unit,
    site: SiteDescriptor?,
    actionTargetItem: MutableState<MediaItem?>,
) {
    val activeSite = site ?: return
    ExploreGalleryGrid(
        siteId = activeSite.id,
        items = uiState.items,
        readingProgressMap = uiState.readingProgressMap,
        paging = BrowseGridPaging(
            isLoadingMore = uiState.isLoadingMore,
            paginationError = uiState.paginationErrorMessage,
            hasMore = uiState.hasMore,
            currentPage = uiState.currentPage,
        ),
        onItemClick = { navigator.openSearchResultItem(plugin, it) },
        onItemLongClick = { actionTargetItem.value = it },
        onLoadNextPage = onLoadNextPage,
        onSaveBrowsePosition = onSaveBrowsePosition,
    )
}
