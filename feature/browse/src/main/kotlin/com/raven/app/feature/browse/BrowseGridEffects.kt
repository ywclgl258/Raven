package com.raven.app.feature.browse

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

internal fun nearGridEnd(total: Int, lastIndex: Int?): Boolean = total > 0 && (lastIndex ?: 0) >= total - 4

internal fun mediaKey(key: Any): String? = (key as? String)?.takeIf { it.isNotEmpty() }

@Composable
internal fun BrowseGridEffects(
    gridState: Any,
    scrollResetKey: Any?,
    items: List<MediaItem>,
    paging: BrowseGridPaging,
    onLoadNextPage: () -> Unit,
    onAtTopChange: ((Boolean) -> Unit)?,
    onSaveBrowsePosition: ((String, Int) -> Unit)?,
    scrollToTop: suspend () -> Unit,
    isAtTop: () -> Boolean,
    nearEnd: () -> Boolean,
    firstVisibleKey: () -> String?,
) {
    var lastResetKey by remember { mutableStateOf(scrollResetKey) }
    LaunchedEffect(scrollResetKey) {
        if (lastResetKey != scrollResetKey) {
            lastResetKey = scrollResetKey
            scrollToTop()
        }
    }
    if (onAtTopChange != null) {
        val currentCallback by rememberUpdatedState(onAtTopChange)
        LaunchedEffect(gridState) {
            snapshotFlow(isAtTop).distinctUntilChanged().collect { currentCallback(it) }
        }
    }
    val loadNextPage by rememberUpdatedState(onLoadNextPage)
    LaunchedEffect(gridState, paging.hasMore, paging.isLoadingMore, paging.paginationError, items.size) {
        snapshotFlow(nearEnd).distinctUntilChanged().filter { it }.collect {
            if (paging.hasMore && !paging.isLoadingMore && paging.paginationError == null) loadNextPage()
        }
    }
    if (onSaveBrowsePosition != null) {
        val idByBrowseKey = remember(items) { items.associate { it.browseKey to it.id } }
        val currentIdMap by rememberUpdatedState(idByBrowseKey)
        val currentPageNum by rememberUpdatedState(paging.currentPage)
        val savePosition by rememberUpdatedState(onSaveBrowsePosition)
        LaunchedEffect(gridState) {
            snapshotFlow(firstVisibleKey).distinctUntilChanged().collect { key ->
                val anchorId = key?.let(currentIdMap::get) ?: return@collect
                savePosition(anchorId, currentPageNum)
            }
        }
    }
}
