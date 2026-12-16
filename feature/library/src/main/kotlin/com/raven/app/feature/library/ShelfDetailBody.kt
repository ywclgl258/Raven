package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenFloatingToolbar
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenToolbarAction
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
internal fun ShelfDetailContent(
    uiState: ShelfDetailUiState,
    navigator: LibraryNavigator,
    screenTestTag: String,
    onSearchQueryChange: (String) -> Unit,
    filterActions: ShelfDetailFilterActions,
    entryActions: ShelfDetailEntryActions,
    onStartOnlineQueue: () -> Unit,
    onStartOfflineQueue: () -> Unit,
    onClearMessage: () -> Unit,
    modifier: Modifier,
    scrollState: ShelfDetailScrollState,
    controls: ShelfDetailControls,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag(screenTestTag),
    ) {
        if (uiState.isNotFound) {
            Column(modifier = Modifier.fillMaxSize()) {
                RavenTopBar(
                    title = uiState.title.ifBlank { if (uiState.isSmartShelf) "智能片单" else "片单详情" },
                    navigationIcon = {
                        RavenIconButton(onClick = navigator::navigateBack, contentDescription = "返回") {
                            Icon(
                                imageVector = RavenIcons.AutoMirrored.ArrowBack,
                                contentDescription = null,
                                tint = colors.inkPrimary,
                            )
                        }
                    },
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    RavenEmptyState(
                        title = if (uiState.isSmartShelf) "智能片单不存在" else "片单不存在",
                        message = "该片单可能已被删除，或当前路径无效。",
                        actionLabel = "返回",
                        onActionClick = navigator::navigateBack,
                    )
                }
            }
        } else {
            ShelfDetailList(
                uiState = uiState, navigator = navigator, filterActions = filterActions,
                entryActions = entryActions,
                onStartOnlineQueue = onStartOnlineQueue, onStartOfflineQueue = onStartOfflineQueue,
                onClearMessage = onClearMessage, listState = scrollState.listState,
                listTopPadding = scrollState.listTopPadding, controls = controls,
            )

            ShelfDetailTopBar(
                uiState = uiState, navigator = navigator, onSearchQueryChange = onSearchQueryChange,
                onToggleSelectionMode = entryActions.onToggleSelectionMode,
                effectiveSearchExpanded = scrollState.effectiveSearchExpanded,
                scrollFraction = scrollState.scrollFraction, topBarFrostedFraction = scrollState.topBarFrostedFraction,
                topBarHeightPx = scrollState.topBarHeightPx, controls = controls,
            )

            if (uiState.selectionMode && !uiState.isSmartShelf) {
                ShelfDetailSelectionToolbar(uiState = uiState, entryActions = entryActions)
            }
        }
    }
}

@Composable
private fun BoxScope.ShelfDetailSelectionToolbar(
    uiState: ShelfDetailUiState,
    entryActions: ShelfDetailEntryActions,
) {
    val selectedEntries = uiState.visibleEntries.filter { it.compositeKey in uiState.selectedKeys }
    val allCompleted = selectedEntries.isNotEmpty() && selectedEntries.all { it.completed }
    RavenFloatingToolbar(
        selectedCount = uiState.selectedKeys.size,
        onClearSelection = entryActions.onClearSelection,
        actions = listOf(
            RavenToolbarAction(
                id = "select_all",
                label = "全选",
                icon = RavenIcons.Outlined.SelectAll,
                enabled = uiState.visibleEntries.isNotEmpty(),
                onClick = entryActions.onSelectAllVisible,
            ),
            RavenToolbarAction(
                id = "toggle_completed",
                label = if (allCompleted) "标为未看" else "标记已看",
                icon = RavenIcons.Outlined.CheckCircle,
                enabled = uiState.selectedKeys.isNotEmpty(),
                onClick = { entryActions.onMarkSelectedCompleted(!allCompleted) },
            ),
            RavenToolbarAction(
                id = "remove",
                label = "移出",
                icon = RavenIcons.Outlined.DeleteOutline,
                destructive = true,
                enabled = uiState.selectedKeys.isNotEmpty(),
                onClick = entryActions.onRemoveSelected,
            ),
        ),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(horizontal = 16.dp, vertical = 16.dp)
            .testTag("shelf_selection_toolbar"),
    )
}
