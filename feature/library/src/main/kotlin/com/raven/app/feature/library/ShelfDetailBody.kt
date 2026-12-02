package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId

@Composable
internal fun ShelfDetailContent(
    uiState: ShelfDetailUiState,
    navigator: LibraryNavigator,
    screenTestTag: String,
    onSearchQueryChange: (String) -> Unit,
    onSelectCompletion: (ShelfCompletionFilter) -> Unit,
    onSelectMediaKind: (MediaKind?) -> Unit,
    onSelectSite: (SiteId?) -> Unit,
    onSelectAddedWindow: (ShelfAddedWindow) -> Unit,
    onResetFilters: () -> Unit,
    onMoveUp: (SiteId, String) -> Unit,
    onMoveDown: (SiteId, String) -> Unit,
    onStartOnlineQueue: () -> Unit,
    onStartOfflineQueue: () -> Unit,
    onClearMessage: () -> Unit,
    modifier: Modifier,
    effectiveSearchExpanded: Boolean,
    listState: LazyListState,
    listTopPadding: Dp,
    scrollFraction: Float,
    topBarFrostedFraction: Float,
    topBarHeightPx: MutableIntState,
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
                    subtitle = "${uiState.visibleEntries.size} / ${uiState.totalItemCount} 项 · ${uiState.filterState.viewSort.label}",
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
                uiState, navigator, onSelectCompletion, onSelectMediaKind, onSelectSite,
                onSelectAddedWindow, onResetFilters, onMoveUp, onMoveDown, onStartOnlineQueue,
                onStartOfflineQueue, onClearMessage, listState, listTopPadding, controls,
            )

            ShelfDetailTopBar(
                uiState, navigator, onSearchQueryChange, effectiveSearchExpanded,
                scrollFraction, topBarFrostedFraction, topBarHeightPx, controls,
            )
        }
    }
}
