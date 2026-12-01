package com.raven.app.feature.browse

import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.raven.app.core.model.SiteDescriptor
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

@Composable
internal fun rememberGalleryLanguageBarVisible(
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    gridState: LazyStaggeredGridState,
): Boolean {
    var languageBarVisible by remember(activeSite.id, uiState.comicLanguage) { mutableStateOf(true) }

    LaunchedEffect(gridState, uiState.supportsLanguageFilter, activeSite.id, uiState.comicLanguage) {
        if (!uiState.supportsLanguageFilter) return@LaunchedEffect
        var previousIndex = 0
        var previousOffset = 0
        snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (index, offset) ->
                if (index == 0 && offset < 24) {
                    languageBarVisible = true
                } else {
                    val scrollingDown = index > previousIndex ||
                        (index == previousIndex && offset > previousOffset + 18)
                    val scrollingUp = index < previousIndex ||
                        (index == previousIndex && offset < previousOffset - 18)
                    if (scrollingDown) languageBarVisible = false
                    else if (scrollingUp) languageBarVisible = true
                }
                previousIndex = index
                previousOffset = offset
            }
    }
    return languageBarVisible
}

@Composable
internal fun ObserveGalleryFeed(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    gridState: LazyStaggeredGridState,
    restoring: MutableState<Boolean>,
) {
    LaunchedEffect(gridState, uiState.hasMore, uiState.isLoadingMore, uiState.paginationErrorMessage, uiState.primaryItems.size) {
        snapshotFlow {
            val total = gridState.layoutInfo.totalItemsCount
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 4
        }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                if (uiState.hasMore && !uiState.isLoadingMore && uiState.paginationErrorMessage == null) {
                    actions.onLoadNextPage()
                }
            }
    }

    // Browse position persistence.
    // Masonry uses `primaryItems` as its only media items, but the grid is offset by the resume
    // card, the continue-reading shelf and the restored-anchor banner which are all full-span items.
    // Reading the visible item key keeps the saved anchor aligned with the actual work.
    val current by rememberUpdatedState(uiState)
    LaunchedEffect(gridState, activeSite.id, uiState.comicLanguage) {
        snapshotFlow {
            gridState.layoutInfo.visibleItemsInfo
                .firstNotNullOfOrNull { info -> (info.key as? String)?.takeIf { it.isNotEmpty() } }
        }
            .distinctUntilChanged()
            .collect { itemKey ->
                if (itemKey == null || restoring.value) return@collect
                if (current.restoredPosition != null && current.currentPage <= 1) return@collect
                val anchor = current.primaryItems.firstOrNull { it.compositeKey == itemKey } ?: return@collect
                actions.onSaveBrowsePosition(anchor.id, current.currentPage, "")
            }
    }
}
