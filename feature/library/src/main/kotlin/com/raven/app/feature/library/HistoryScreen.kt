package com.raven.app.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.RavenSnackbarHost
import com.raven.app.core.designsystem.component.ravenDismissImeOnScroll
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.ravenSilkAmbientCanvas
import org.koin.androidx.compose.koinViewModel

@Composable
fun HistoryScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    viewModel: HistoryViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val actions = remember(viewModel) { historyScreenActions(viewModel) }
    val colors = LocalRavenColors.current

    var shelfPickerTargets by remember { mutableStateOf<List<HistoryEntryUi>?>(null) }
    var showClearConfirm by rememberSaveable { mutableStateOf(false) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    val effectiveSearchExpanded = searchExpanded || uiState.searchQuery.isNotEmpty()
    val listState = rememberLazyListState()
    val scrollFractionState = rememberRavenTopBarScrollFraction(listState)
    val density = LocalDensity.current
    var topBarHeightPx by remember { mutableIntStateOf(0) }
    val fallbackTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 68.dp
    val listTopPadding = historyListTopPadding(density, topBarHeightPx, fallbackTopPadding)

    val onPickShelf: (List<HistoryEntryUi>) -> Unit = { shelfPickerTargets = it }
    val onExpand: (Boolean) -> Unit = { searchExpanded = it }
    val onMeasure: (Int) -> Unit = { topBarHeightPx = it }
    val onClear = { showClearConfirm = true }
    BackHandler(enabled = uiState.selectionMode, onBack = actions.selection.clearSelection)
    var confirmBulkRemove by remember { mutableStateOf(false) }
    val snackbarHost = remember { SnackbarHostState() }
    Box(
        modifier = modifier
            .fillMaxSize()
            .ravenSilkAmbientCanvas()
            .ravenDismissImeOnScroll()
            .testTag("history_screen"),
    ) {
        HistoryList(navigator, actions, uiState, listState, listTopPadding, onPickShelf)
        RavenSnackbarHost(
            hostState = snackbarHost,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
        if (!uiState.selectionMode && !uiState.undoAvailable) { // 撤销提示期间隐藏，避免遮挡 Snackbar 的“撤销”操作
            RavenScrollToTopButton(
                listState = listState,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 18.dp, bottom = 96.dp),
            )
        }
        HistorySelectionToolbar(actions, uiState, onPickShelf, { confirmBulkRemove = true })
        val scrollFractionProvider: () -> Float = remember(scrollFractionState) {
            { scrollFractionState.value }
        }
        HistoryToolbar(
            colors = colors,
            navigator = navigator,
            actions = actions,
            uiState = uiState,
            effectiveSearchExpanded = effectiveSearchExpanded,
            scrollFractionProvider = scrollFractionProvider,
            onExpand = onExpand,
            onMeasure = onMeasure,
            onClear = onClear,
        )
    }

    // 单条删除给出可恢复路径；剧集/连载的整条历史按作品删除，撤销会恢复所有章节。
    HistoryUndoEffect(actions, uiState, snackbarHost)

    if (confirmBulkRemove) {
        ConfirmHistoryRemoval(actions, uiState, { confirmBulkRemove = false })
    }

    shelfPickerTargets?.let { targets ->
        HistoryShelfPicker(actions, uiState, { shelfPickerTargets = null }, targets)
    }

    if (showClearConfirm) {
        ConfirmClearHistory(actions, uiState, { showClearConfirm = false })
    }
}

/** 顶栏高度尚未测量到时退回状态栏 + 68.dp 的估算值。 */
private fun historyListTopPadding(density: Density, topBarHeightPx: Int, fallback: Dp): Dp =
    if (topBarHeightPx > 0) with(density) { topBarHeightPx.toDp() } + 8.dp else fallback
