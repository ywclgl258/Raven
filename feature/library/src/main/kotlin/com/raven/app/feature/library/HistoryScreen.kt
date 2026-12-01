package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.theme.LocalRavenColors
import org.koin.androidx.compose.koinViewModel

@Composable
fun HistoryScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    viewModel: HistoryViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalRavenColors.current

    var shelfPickerTargets by remember { mutableStateOf<List<HistoryEntryUi>?>(null) }
    var showClearConfirm by rememberSaveable { mutableStateOf(false) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    val effectiveSearchExpanded = searchExpanded || uiState.searchQuery.isNotEmpty()
    val listState = rememberLazyListState()
    val scrollFraction by rememberRavenTopBarScrollFraction(listState)
    val density = LocalDensity.current
    var topBarHeightPx by remember { mutableIntStateOf(0) }
    val fallbackTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 68.dp
    val listTopPadding = if (topBarHeightPx > 0) {
        with(density) { topBarHeightPx.toDp() } + 8.dp
    } else {
        fallbackTopPadding
    }
    val topBarFrostedFraction = if (effectiveSearchExpanded) maxOf(scrollFraction, 1f) else scrollFraction

    val onPickShelf: (List<HistoryEntryUi>) -> Unit = { shelfPickerTargets = it }
    val onExpand: (Boolean) -> Unit = { searchExpanded = it }
    val onMeasure: (Int) -> Unit = { topBarHeightPx = it }
    val onClear = { showClearConfirm = true }
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("history_screen"),
    ) {
        var confirmBulkRemove by remember { mutableStateOf(false) }
        val snackbarHost = remember { SnackbarHostState() }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            HistoryList(navigator, viewModel, uiState, listState, listTopPadding, onPickShelf)
            SnackbarHost(
                hostState = snackbarHost,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
            RavenScrollToTopButton(
                listState = listState,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 18.dp, bottom = 22.dp),
            )
            HistoryToolbar(
                colors,
                navigator,
                viewModel,
                uiState,
                effectiveSearchExpanded,
                topBarFrostedFraction, scrollFraction,
                onExpand,
                onMeasure,
                onClear,
            )
        }

        // 单条删除给出可恢复路径；剧集/连载的整条历史按作品删除，撤销会恢复所有章节。
        HistoryUndoEffect(viewModel, uiState, snackbarHost)

        if (confirmBulkRemove) {
            ConfirmHistoryRemoval(viewModel, uiState, { confirmBulkRemove = false })
        }

        HistorySelectionBar(viewModel, uiState, onPickShelf, { confirmBulkRemove = true })
    }

    shelfPickerTargets?.let { targets ->
        HistoryShelfPicker(viewModel, uiState, { shelfPickerTargets = null }, targets)
    }

    if (showClearConfirm) {
        ConfirmClearHistory(viewModel, uiState, { showClearConfirm = false })
    }
}
