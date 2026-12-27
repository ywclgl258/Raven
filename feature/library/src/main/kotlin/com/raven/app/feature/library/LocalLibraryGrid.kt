package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.media.storage.LocalBook

@Composable
internal fun LocalLibraryContents(
    uiState: LocalLibraryUiState,
    actions: LocalLibraryActions,
    navigator: LibraryNavigator,
    gridState: LazyStaggeredGridState,
    contentTopPadding: Dp,
    pickers: LocalImportPickers,
    onBookActions: (LocalBook) -> Unit,
    onAddToShelf: () -> Unit,
    onDeleteBatch: () -> Unit,
    modifier: Modifier,
) {
    Box(modifier = modifier) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val columns = computeLibraryGridColumns(maxWidth.value.toInt())
            val orderedBookIds = remember(uiState.books) { uiState.books.map { it.id } }
            LazyVerticalStaggeredGrid(
                columns = StaggeredGridCells.Fixed(columns),
                state = gridState,
                modifier = Modifier
                    .fillMaxSize()
                    .libraryStaggeredDragSelect(
                        staggeredGridState = gridState,
                        orderedKeys = orderedBookIds,
                        keyResolver = { key -> (key as? String)?.removePrefix("book:")?.takeIf { key.startsWith("book:") } },
                        onSelectKeys = actions.selection.selectRange,
                    ),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = contentTopPadding,
                    bottom = if (uiState.selectionMode) librarySelectionBottomPadding() else 104.dp,
                ),
                verticalItemSpacing = 10.dp,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                localGridHeader(uiState, actions, pickers)
                localGridBooks(uiState, actions, navigator, onBookActions)
            }
        }
        if (uiState.selectionMode) {
            LocalSelectionToolbar(uiState, actions, onAddToShelf, onDeleteBatch, Modifier.align(Alignment.BottomCenter))
        }
    }
}

private fun LazyStaggeredGridScope.localGridHeader(
    uiState: LocalLibraryUiState,
    actions: LocalLibraryActions,
    pickers: LocalImportPickers,
) {
    if (!uiState.message.isNullOrBlank()) {
        item(key = "local_msg", span = StaggeredGridItemSpan.FullLine) {
            LibraryFeedbackBanner(
                message = uiState.message.orEmpty(),
                tone = RavenStatusTone.ACCENT,
                onDismiss = actions.imports.clearMessage,
            )
        }
    }

    if (uiState.importState.isImporting || !uiState.importState.lastMessage.isNullOrBlank()) {
        item(key = "local_import_status", contentType = "progress", span = StaggeredGridItemSpan.FullLine) {
            LocalImportProgress(
                importState = uiState.importState,
                onDismissStatus = actions.imports.clearImportStatus,
                onCancelImport = actions.imports.cancelImport,
                onRetryImport = actions.imports.retryImport,
            )
        }
    }
    item(key = "local_saf_actions", contentType = "controls", span = StaggeredGridItemSpan.FullLine) {
        LocalLibraryControlsRow(uiState, actions.filters, pickers)
    }
}

private fun LazyStaggeredGridScope.localGridBooks(
    uiState: LocalLibraryUiState,
    actions: LocalLibraryActions,
    navigator: LibraryNavigator,
    onBookActions: (LocalBook) -> Unit,
) {
    if (uiState.totalCount == 0 && uiState.searchQuery.isBlank()) return
    if (uiState.books.isEmpty()) {
        item(key = "local_empty", span = StaggeredGridItemSpan.FullLine) {
            RavenEmptyState(
                title = "没有匹配的本地内容",
                message = "更换关键词或查看全部类型。",
                icon = RavenIcons.Outlined.FolderZip,
                actionLabel = "清除筛选",
                onActionClick = {
                    actions.filters.updateSearchQuery("")
                    actions.filters.selectKindFilter(LocalLibraryKindFilter.ALL)
                },
            )
        }
    } else {
        items(
            items = uiState.books,
            key = { book -> "book:${book.id}" },
        ) { book ->
            val mediaItem = uiState.mediaItems[book.id]
            val isSelected = if (uiState.selectionMode) {
                book.id in uiState.selectedIds
            } else {
                null
            }
            LocalBookGridCard(
                book = book,
                coverUrl = mediaItem?.coverUrl.orEmpty(),
                selected = isSelected,
                onClick = {
                    if (uiState.selectionMode) {
                        actions.selection.toggleSelectBook(book.id)
                    } else if (mediaItem != null) {
                        navigator.openMedia(mediaItem, offlineOnly = true)
                    }
                },
                onLongClick = { actions.selection.toggleSelectBook(book.id) },
                onRemoveClick = { onBookActions(book) },
            )
        }
    }
}
