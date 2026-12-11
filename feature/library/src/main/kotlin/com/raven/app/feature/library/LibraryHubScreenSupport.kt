package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.domain.LibrarySearchHit

/**
 * 资料库顶栏状态的投影辅助：输入只有状态提供者与回调，不接收 ViewModel。
 * ViewModel 的持有与订阅始终留在 Screen 层。
 */

/** 下载 Tab 的顶栏状态；非下载 Tab 不订阅下载列表状态。 */
@Composable
internal fun downloadsTopBarState(
    selectedTab: LibraryHubTab,
    collectState: @Composable () -> DownloadsUiState,
    onToggleSelection: (DownloadsUiState) -> Unit,
    onSync: () -> Unit,
): HubDownloadsTopBarState? {
    if (selectedTab != LibraryHubTab.DOWNLOADS) return null
    val state = collectState()
    return HubDownloadsTopBarState(
        isSyncingDisk = state.isSyncingDisk,
        selectionMode = state.selectionMode,
        hasItems = state.items.isNotEmpty(),
        onToggleSelection = { onToggleSelection(state) },
        onSync = onSync,
    )
}

/** 收藏 Tab 的顶栏状态；非收藏 Tab 不订阅收藏可见性。 */
@Composable
internal fun favoritesTopBarState(
    selectedTab: LibraryHubTab,
    collectState: @Composable () -> FavoritesUiState,
    collectVisibility: @Composable () -> PrivateLibraryVisibility?,
    currentVisibility: () -> PrivateLibraryVisibility?,
    onToggleSelectionMode: () -> Unit,
): HubFavoritesTopBarState? {
    if (selectedTab != LibraryHubTab.FAVORITES) return null
    val state = resolveVisibleFavoritesState(collectState(), collectVisibility(), currentVisibility())
    return HubFavoritesTopBarState(
        selectionMode = state.selectionMode,
        onToggleSelection = onToggleSelectionMode,
    )
}

/** 资料库教程回调包：把两个同源回调合成一个参数，保持顶层组件的参数数量可控。 */
data class HubTutorialActions(
    val onComplete: () -> Unit,
    val onSkipAll: () -> Unit,
)

/**
 * 资料库搜索入口：普通函数捕获 Screen 层持有的 ViewModel，返回只消费状态的槽位，
 * 槽位内部不持有 ViewModel，也不接收 ViewModel。
 */
internal fun hubLibrarySearchAction(
    navigator: LibraryNavigator,
    state: LibrarySearchState,
    viewModel: LibrarySearchViewModel,
): @Composable () -> Unit = {
    LibrarySearchIconButton(
        state = state,
        onQueryChange = viewModel::search,
        onOpenImported = { viewModel.openImportedResult(navigator, it) },
        onOpenIndexed = { viewModel.openResult(navigator, it) },
    )
}
