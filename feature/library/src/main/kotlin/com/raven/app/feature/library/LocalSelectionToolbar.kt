package com.raven.app.feature.library

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFloatingToolbar
import com.raven.app.core.designsystem.component.RavenToolbarAction
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun LocalSelectionToolbar(
    uiState: LocalLibraryUiState,
    actions: LocalLibraryActions,
    onAddToShelf: () -> Unit,
    onDeleteBatch: () -> Unit,
    modifier: Modifier,
) {
    RavenFloatingToolbar(
        selectedCount = uiState.selectedIds.size,
        onClearSelection = actions.selection.clearSelection,
        actions = listOf(
            RavenToolbarAction(
                id = "select_all",
                label = "全选",
                icon = RavenIcons.Outlined.SelectAll,
                enabled = uiState.books.isNotEmpty(),
                onClick = actions.selection.selectAllVisible,
            ),
            RavenToolbarAction(
                id = "add_to_shelf",
                label = "加入片单",
                icon = RavenIcons.Outlined.BookmarkBorder,
                enabled = uiState.selectedIds.isNotEmpty(),
                onClick = onAddToShelf,
            ),
            RavenToolbarAction(
                id = "delete",
                label = "删除",
                icon = RavenIcons.Outlined.DeleteOutline,
                destructive = true,
                enabled = uiState.selectedIds.isNotEmpty(),
                onClick = onDeleteBatch,
            ),
        ),
        modifier = modifier
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("local_library_floating_toolbar"),
    )
}
