package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.model.SiteId
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/** 供嵌入式子页向「鸦巢」顶栏汇报连续滚动磨砂进度（0f..1f），避免跨 Tab 滚动状态错乱。 */
internal val LocalLibraryHubScrollSink = staticCompositionLocalOf<((Float) -> Unit)?> { null }

/**
 * 「鸦巢」 Asset & Management Hub (`LibraryHubScreen`).
 *
 * 5 个正交分栏：收藏 / 片单 / 离线下载 / 本地导入 / 单图收藏；收藏为默认首屏。
 * 智能推荐已迁入发现页（`ExplorePane.FOR_YOU`），历史 / 更新 / 统计归「我的」，
 * 「从链接打开」归搜索页顶栏。
 */
@Composable
fun LibraryHubScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    initialTab: String? = null,
    siteId: SiteId? = null,
    showBackButton: Boolean = false,
    onBack: (() -> Unit)? = null,
    title: String? = null,
    viewModel: LibraryHubViewModel = koinViewModel(),
    downloadsViewModel: DownloadsViewModel = koinViewModel(
        key = "downloads_${siteId?.value.orEmpty()}",
        parameters = { parametersOf(DownloadsParams(siteId)) },
    ),
    favoritesViewModel: FavoritesViewModel = koinViewModel(
        key = "favorites_${siteId?.value.orEmpty()}",
        parameters = { parametersOf(FavoritesParams(siteId)) },
    ),
) {
    val cachedState by viewModel.uiState.collectAsStateWithLifecycle()
    val visibility by viewModel.visibility.collectAsStateWithLifecycle(initialValue = viewModel.currentVisibility())
    // The render guard is still active while the lifecycle-gated content collector is stopped.
    val uiState = if (cachedState.visibility == visibility && visibility == viewModel.currentVisibility()) cachedState
    else LibraryHubUiState(selectedTab = cachedState.selectedTab)

    // 顶栏状态在 Screen 层投影：非当前 Tab 不订阅，避免无谓的列表状态收集。
    val searchViewModel: LibrarySearchViewModel = koinViewModel()
    val searchState by searchViewModel.state.collectAsStateWithLifecycle()

    val initialRequestKey = initialTab?.let { "${it.lowercase()}|${siteId?.value.orEmpty()}" }
    var tabChangedByUser by rememberSaveable(initialRequestKey) { mutableStateOf(false) }
    val downloadsTopBarSummary = if (uiState.selectedTab == LibraryHubTab.DOWNLOADS) {
        downloadsViewModel.topBarSummary.collectAsStateWithLifecycle().value
    } else {
        null
    }
    val favoritesTopBarSelectionMode = if (uiState.selectedTab == LibraryHubTab.FAVORITES) {
        val cachedFavorites by favoritesViewModel.uiState.collectAsStateWithLifecycle()
        val favoritesVisibility by favoritesViewModel.visibility.collectAsStateWithLifecycle(
            initialValue = favoritesViewModel.currentVisibility(),
        )
        resolveVisibleFavoritesState(
            cached = cachedFavorites,
            visibility = favoritesVisibility,
            currentVisibility = favoritesViewModel.currentVisibility(),
        ).selectionMode
    } else {
        null
    }
    val onToggleDownloadsSelection = remember(downloadsViewModel) {
        { downloadsViewModel.toggleSelectionMode() }
    }
    val onSyncDownloads = remember(downloadsViewModel) {
        downloadsViewModel::syncFromDisk
    }
    val onToggleFavoritesSelection = remember(favoritesViewModel) {
        { favoritesViewModel.toggleSelectionMode() }
    }
    val topBarStates = rememberLibraryHubTopBarStates(
        selectedTab = uiState.selectedTab,
        downloadsTopBarSummary = downloadsTopBarSummary,
        favoritesSelectionMode = favoritesTopBarSelectionMode,
        onToggleDownloadsSelection = onToggleDownloadsSelection,
        onSyncDownloads = onSyncDownloads,
        onToggleFavoritesSelection = onToggleFavoritesSelection,
        topBarConfig = LibraryHubTopBarConfig(showBackButton, onBack ?: navigator::navigateBack, title, tabChangedByUser),
    )
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    HubInitialTabEffect(initialTab, initialRequestKey) { viewModel.selectTab(it) }
    HubContentHost(
        uiState = uiState,
        navigator = navigator,
        siteId = siteId,
        topBarStates = topBarStates,
        librarySearchAction = hubLibrarySearchAction(navigator, searchState, searchViewModel),
        onSelectTab = { tab ->
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
            tabChangedByUser = true
            viewModel.selectTab(tab)
        },
        shelfActions = LibraryHubShelfActions(
            onCreateShelf = viewModel::createShelf, onUpdateShelf = viewModel::updateShelf,
            onToggleShelfPinned = viewModel::toggleShelfPinned, onDeleteShelf = viewModel::deleteShelf,
            onSaveSmartShelf = viewModel::saveSmartShelf, onDeleteSmartShelf = viewModel::deleteSmartShelf,
            onDismissMessage = viewModel::clearMessage,
        ),
        tutorialActions = HubTutorialActions(viewModel::completeLibraryTutorial, viewModel::skipAllTutorials),
        downloadsContent = { layout, onScroll ->
            DownloadsScreen(
                navigator, siteId = siteId, embedded = true, collectionLayout = layout,
                viewModel = downloadsViewModel, onScrollFractionChange = onScroll,
            )
        },
        favoritesContent = { layout, onScroll ->
            FavoritesScreen(
                navigator, siteId = siteId, embedded = true, collectionLayout = layout,
                viewModel = favoritesViewModel, onScrollFractionChange = onScroll,
            )
        },
        modifier = modifier,
    )
}

@Composable
fun LibraryHubScreenContent(
    uiState: LibraryHubUiState,
    navigator: LibraryNavigator,
    onSelectTab: (LibraryHubTab) -> Unit,
    modifier: Modifier = Modifier,
    shelfActions: LibraryHubShelfActions,
    contentSlots: LibraryHubContentSlots,
    topBarStates: LibraryHubTopBarStates,
    onCompleteTutorial: () -> Unit = {},
    onSkipAllTutorials: () -> Unit = {},
    siteId: SiteId? = null,
) {
    val controls = rememberShelfHubControls(siteId)

    LibraryHubLayout(
        selectedTab = uiState.selectedTab,
        onSelectTab = onSelectTab,
        navigator = navigator,
        siteId = siteId,
        modifier = modifier,
        contentSlots = contentSlots,
        topBarStates = topBarStates,
        shelvesContent = {
            LibraryShelfList(
                uiState = uiState,
                navigator = navigator,
                onDismissMessage = shelfActions.onDismissMessage,
                onCreateShelf = { controls.showCreateShelfSheet = true },
                onEditShelf = { controls.editingShelfId = it.id },
                onToggleShelfPinned = shelfActions.onToggleShelfPinned,
                onDeleteShelf = { controls.deletingShelfId = it.id },
                onCreateSmartShelf = { controls.showCreateSmartShelfSheet = true },
                onEditSmartShelf = { controls.editingSmartShelfId = it.id },
                onDeleteSmartShelf = { controls.deletingSmartShelfId = it.id },
            )
        },
        tutorialBanner = { ShelfHubTutorial(uiState, onCompleteTutorial, onSkipAllTutorials) },
    )

    // Create / Edit Custom Shelf Sheet
    ShelfHubCustomDialogs(
        uiState,
        shelfActions.onCreateShelf,
        shelfActions.onUpdateShelf,
        shelfActions.onDeleteShelf,
        controls,
    )

    // Create / Edit Smart Shelf Sheet (single-screen)
    ShelfHubSmartDialogs(
        uiState,
        shelfActions.onSaveSmartShelf,
        shelfActions.onDeleteSmartShelf,
        siteId,
        controls,
    )
}

@Composable
private fun rememberLibraryHubTopBarStates(
    selectedTab: LibraryHubTab,
    downloadsTopBarSummary: DownloadsTopBarSummary?,
    favoritesSelectionMode: Boolean?,
    onToggleDownloadsSelection: () -> Unit,
    onSyncDownloads: () -> Unit,
    onToggleFavoritesSelection: () -> Unit,
    topBarConfig: LibraryHubTopBarConfig,
): LibraryHubTopBarStates {
    val downloadsTopBar = if (selectedTab == LibraryHubTab.DOWNLOADS && downloadsTopBarSummary != null) {
        remember(downloadsTopBarSummary, onToggleDownloadsSelection, onSyncDownloads) {
            HubDownloadsTopBarState(
                isSyncingDisk = downloadsTopBarSummary.isSyncingDisk,
                selectionMode = downloadsTopBarSummary.selectionMode,
                hasItems = downloadsTopBarSummary.hasItems,
                onToggleSelection = onToggleDownloadsSelection,
                onSync = onSyncDownloads,
            )
        }
    } else {
        null
    }
    val favoritesTopBar = if (selectedTab == LibraryHubTab.FAVORITES && favoritesSelectionMode != null) {
        remember(favoritesSelectionMode, onToggleFavoritesSelection) {
            HubFavoritesTopBarState(
                selectionMode = favoritesSelectionMode,
                onToggleSelection = onToggleFavoritesSelection,
            )
        }
    } else {
        null
    }
    return LibraryHubTopBarStates(
        downloadsTopBar = downloadsTopBar,
        favoritesTopBar = favoritesTopBar,
        topBarConfig = topBarConfig,
    )
}