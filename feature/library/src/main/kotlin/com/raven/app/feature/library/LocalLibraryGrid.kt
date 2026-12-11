package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import com.raven.app.core.designsystem.component.RavenFilterChipRow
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
                    bottom = if (uiState.selectionMode) 96.dp else 28.dp,
                ),
                verticalItemSpacing = 10.dp,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                localGridHeader(uiState, actions, pickers)
                localGridBooks(uiState, actions, navigator, pickers.archive, onBookActions)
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

    item(key = "local_saf_actions", span = StaggeredGridItemSpan.FullLine) {
        LocalImportPanel(
            importState = uiState.importState,
            onImportArchive = pickers.archive,
            onImportFolder = pickers.folder,
            onImportVideo = pickers.video,
            onImportNovel = pickers.novel,
            onDismissStatus = actions.imports.clearImportStatus,
            onCancelImport = actions.imports.cancelImport,
            onRetryImport = actions.imports.retryImport,
        )
    }

    item(key = "local_filters", span = StaggeredGridItemSpan.FullLine) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RavenFilterChipRow(
                items = LocalLibraryKindFilter.entries,
                selectedItem = uiState.kindFilter,
                labelProvider = { it.label },
                onItemSelected = actions.filters.selectKindFilter,
                keyProvider = { it.name },
                contentPadding = PaddingValues(horizontal = 0.dp),
            )
            RavenFilterChipRow(
                items = LocalLibrarySort.entries,
                selectedItem = uiState.sort,
                labelProvider = { it.label },
                onItemSelected = actions.filters.selectSort,
                keyProvider = { it.name },
                contentPadding = PaddingValues(horizontal = 0.dp),
            )
        }
    }
}

private fun LazyStaggeredGridScope.localGridBooks(
    uiState: LocalLibraryUiState,
    actions: LocalLibraryActions,
    navigator: LibraryNavigator,
    launchArchivePicker: () -> Unit,
    onBookActions: (LocalBook) -> Unit,
) {
    if (uiState.books.isEmpty()) {
        item(key = "local_empty", span = StaggeredGridItemSpan.FullLine) {
            RavenEmptyState(
                title = if (uiState.totalCount == 0) "本地库为空" else "没有匹配的本地内容",
                message = if (uiState.totalCount == 0) {
                    "导入 CBZ/ZIP、图片目录、视频或 EPUB/TXT 小说，即可离线浏览并统一管理。"
                } else {
                    "尝试更换关键词或切换类型筛选。"
                },
                icon = RavenIcons.Outlined.FolderZip,
                actionLabel = if (uiState.totalCount == 0) "导入 CBZ / ZIP" else null,
                onActionClick = if (uiState.totalCount == 0) launchArchivePicker else null,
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
