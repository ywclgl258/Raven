package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.media.storage.LocalBook

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun LocalLibraryBookDialogs(
    bookActions: LocalBook?,
    editingBook: LocalBook?,
    removingBook: LocalBook?,
    onBookActionsChange: (LocalBook?) -> Unit,
    onEditingBookChange: (LocalBook?) -> Unit,
    onRemovingBookChange: (LocalBook?) -> Unit,
    actions: LocalLibraryActions,
) {
    bookActions?.let { book ->
        RavenBottomSheet(onDismissRequest = { onBookActionsChange(null) }, title = book.title) {
            RavenGroupedSection {
                RavenGroupedRow(title = "编辑元数据", showChevron = true, onClick = {
                    onBookActionsChange(null)
                    onEditingBookChange(book)
                })
                RavenGroupedDivider()
                RavenGroupedRow(title = "移除本地副本", destructive = true, onClick = {
                    onBookActionsChange(null)
                    onRemovingBookChange(book)
                })
            }
        }
    }
    editingBook?.let { book ->
        LocalMetadataEditor(
            book = book,
            onSave = { value -> actions.item.saveMetadata(value) { onEditingBookChange(null) } },
            onDismiss = { onEditingBookChange(null) },
        )
    }

    removingBook?.let { book ->
        RavenConfirmDialog(
            title = "移除本地内容「${book.title}」？",
            message = "将删除应用内副本（${RavenFormatters.formatByteSize(book.bytes)}），并同步清理关联片单、收藏、书签与观看/阅读历史，原外部文件不受影响。",
            confirmLabel = "移除",
            destructive = true,
            onConfirm = {
                onRemovingBookChange(null)
                actions.item.removeBook(book.id)
            },
            onDismissRequest = { onRemovingBookChange(null) },
        )
    }
}

@Composable
internal fun LocalLibraryBatchDialogs(
    uiState: LocalLibraryUiState,
    actions: LocalLibraryActions,
    showBatchDeleteConfirm: Boolean,
    onDismissBatchDelete: () -> Unit,
    showShelfPicker: Boolean,
    onDismissShelfPicker: () -> Unit,
) {
    if (showBatchDeleteConfirm) {
        val selectedBytes = uiState.books
            .filter { it.id in uiState.selectedIds }
            .sumOf { it.bytes }
        RavenConfirmDialog(
            title = "删除已选 ${uiState.selectedIds.size} 项本地内容？",
            message = "将释放约 ${RavenFormatters.formatByteSize(selectedBytes)}，并同步清理这些内容的片单、收藏、书签与观看/阅读历史，操作不可撤销。",
            confirmLabel = "全部删除",
            destructive = true,
            onConfirm = {
                onDismissBatchDelete()
                actions.item.removeSelectedBooks()
            },
            onDismissRequest = onDismissBatchDelete,
        )
    }
    if (showShelfPicker) {
        ShelfPickerBottomSheet(
            shelves = uiState.shelves,
            itemCount = uiState.selectedIds.size,
            onSelectShelf = { shelfId -> actions.item.addSelectedToShelf(shelfId) },
            onCreateAndAdd = { name -> actions.item.createShelfAndAddSelected(name) },
            onDismiss = onDismissShelfPicker,
        )
    }
}
