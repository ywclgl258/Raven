package com.raven.app.feature.browse

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.model.SiteDescriptor
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

@Composable
internal fun ObserveCinemaFeed(
    actions: HomeFeedActions,
    uiState: HomeUiState,
    activeSite: SiteDescriptor,
    listState: LazyListState,
    restoring: MutableState<Boolean>,
) {
    LaunchedEffect(listState, uiState.hasMore, uiState.isLoadingMore, uiState.paginationErrorMessage, uiState.primaryItems.size) {
        snapshotFlow {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 3
        }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                if (uiState.hasMore && !uiState.isLoadingMore && uiState.paginationErrorMessage == null) {
                    actions.onLoadNextPage()
                }
            }
    }

    // Persist browse position anchor when scrolling through primary stream.
    val current by rememberUpdatedState(uiState)
    val savePosition by rememberUpdatedState(actions.onSaveBrowsePosition)
    LaunchedEffect(listState, activeSite.id) {
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo
                .firstOrNull { (it.key as? String)?.startsWith("vrow_") == true }
                ?.key as? String
        }
            .distinctUntilChanged()
            .collect { rowKey ->
                if (rowKey == null || restoring.value) return@collect
                if (current.restoredPosition != null && current.currentPage <= 1) return@collect
                val itemKey = rowKey.removePrefix("vrow_").substringAfter('_')
                val anchor = current.primaryItems.firstOrNull { it.browseKey == itemKey }
                    ?: return@collect
                savePosition(anchor.id, current.currentPage, "latest")
            }
    }
}

@Composable
internal fun rememberHomePositionRestore(
    uiState: HomeUiState,
    restoring: MutableState<Boolean>,
    snackbarHostState: SnackbarHostState,
    onLoadNextPage: () -> Unit,
    scrollTo: suspend (Int) -> Unit,
    targetIndex: (Int, Int) -> Int,
): (BrowsePosition, Int) -> Unit {
    val latest by rememberUpdatedState(uiState)
    val currentTargetIndex by rememberUpdatedState(targetIndex)
    val scope = key(restoring) { rememberCoroutineScope() }
    return { position, columns ->
        if (!restoring.value) {
            restoring.value = true
            scope.launch {
                try {
                    jumpToSavedWork(
                        targetId = position.workId,
                        readItems = { latest.primaryItems },
                        hasMore = { latest.hasMore },
                        isLoadingMore = { latest.isLoadingMore },
                        paginationError = { latest.paginationErrorMessage },
                        onLoadNextPage = onLoadNextPage,
                        onFound = { index -> scrollTo(currentTargetIndex(index, columns)) },
                        host = snackbarHostState,
                    )
                } finally {
                    restoring.value = false
                }
            }
        }
    }
}
