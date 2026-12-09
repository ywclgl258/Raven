package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule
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

    val downloadsTopBar = downloadsTopBarState(uiState.selectedTab, downloadsViewModel)
    val favoritesTopBar = favoritesTopBarState(uiState.selectedTab, favoritesViewModel)

    val initialRequestKey = initialTab?.let { "${it.lowercase()}|${siteId?.value.orEmpty()}" }
    var tabChangedByUser by rememberSaveable(initialRequestKey) { mutableStateOf(false) }
    HubInitialTabEffect(initialTab, initialRequestKey) { viewModel.selectTab(it) }
    HubContentHost(
        uiState = uiState,
        navigator = navigator,
        siteId = siteId,
        downloadsTopBar = downloadsTopBar,
        favoritesTopBar = favoritesTopBar,
        topBarConfig = LibraryHubTopBarConfig(showBackButton, onBack ?: navigator::navigateBack, title, tabChangedByUser),
        onSelectTab = { tab -> tabChangedByUser = true; viewModel.selectTab(tab) },
        onCreateShelf = viewModel::createShelf, onUpdateShelf = viewModel::updateShelf,
        onToggleShelfPinned = viewModel::toggleShelfPinned, onDeleteShelf = viewModel::deleteShelf,
        onSaveSmartShelf = viewModel::saveSmartShelf, onDeleteSmartShelf = viewModel::deleteSmartShelf,
        onDismissMessage = viewModel::clearMessage, onCompleteTutorial = viewModel::completeLibraryTutorial,
        onSkipAllTutorials = viewModel::skipAllTutorials,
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
    onCreateShelf: (name: String, note: String, isPinned: Boolean) -> Unit,
    onUpdateShelf: (shelfId: String, name: String, note: String, isPinned: Boolean) -> Unit,
    onToggleShelfPinned: (Shelf) -> Unit,
    onDeleteShelf: (String) -> Unit,
    onSaveSmartShelf: (
        id: String,
        name: String,
        rule: SmartShelfRule,
        mediaKindFilter: MediaKind?,
        siteIdFilter: SiteId?,
        isPinned: Boolean,
        filterSpec: SmartShelfFilterSpec,
    ) -> Unit,
    onDeleteSmartShelf: (String) -> Unit,
    onDismissMessage: () -> Unit,
    onCompleteTutorial: () -> Unit = {},
    onSkipAllTutorials: () -> Unit = {},
    siteId: SiteId? = null,
    librarySearch: (@Composable () -> Unit)? = null,
    topBarSearchAction: (@Composable () -> Unit)? = null,
    localLibrary: @Composable () -> Unit = {},
    downloadsContent: (@Composable (LibraryCollectionLayout, (Float) -> Unit) -> Unit)? = null,
    favoritesContent: (@Composable (LibraryCollectionLayout, (Float) -> Unit) -> Unit)? = null,
    downloadsTopBar: HubDownloadsTopBarState? = null,
    favoritesTopBar: HubFavoritesTopBarState? = null,
    topBarConfig: LibraryHubTopBarConfig = LibraryHubTopBarConfig(),
) {
    val controls = rememberShelfHubControls(siteId)

    LibraryHubLayout(
        selectedTab = uiState.selectedTab,
        onSelectTab = onSelectTab,
        navigator = navigator,
        siteId = siteId,
        modifier = modifier,
        librarySearch = librarySearch,
        topBarSearchAction = topBarSearchAction,
        localLibrary = localLibrary,
        downloadsContent = downloadsContent,
        favoritesContent = favoritesContent,
        downloadsTopBar = downloadsTopBar,
        favoritesTopBar = favoritesTopBar,
        topBarConfig = topBarConfig,
        shelvesContent = {
            LibraryShelfList(
                uiState = uiState,
                navigator = navigator,
                onDismissMessage = onDismissMessage,
                onCreateShelf = { controls.showCreateShelfSheet = true },
                onEditShelf = { controls.editingShelfId = it.id },
                onToggleShelfPinned = onToggleShelfPinned,
                onDeleteShelf = { controls.deletingShelfId = it.id },
                onCreateSmartShelf = { controls.showCreateSmartShelfSheet = true },
                onEditSmartShelf = { controls.editingSmartShelfId = it.id },
                onDeleteSmartShelf = { controls.deletingSmartShelfId = it.id },
            )
        },
    )

    // Create / Edit Custom Shelf Sheet
    ShelfHubCustomDialogs(uiState, onCreateShelf, onUpdateShelf, onDeleteShelf, controls)

    // Create / Edit Smart Shelf Sheet (single-screen)
    ShelfHubSmartDialogs(uiState, onSaveSmartShelf, onDeleteSmartShelf, siteId, controls)

    ShelfHubTutorial(uiState, onCompleteTutorial, onSkipAllTutorials)
}

/** 下载 Tab 的顶栏状态；非下载 Tab 不订阅下载列表状态。 */
@Composable
private fun downloadsTopBarState(
    selectedTab: LibraryHubTab,
    viewModel: DownloadsViewModel,
): HubDownloadsTopBarState? {
    if (selectedTab != LibraryHubTab.DOWNLOADS) return null
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    return HubDownloadsTopBarState(
        isSyncingDisk = state.isSyncingDisk, selectionMode = state.selectionMode,
        hasItems = state.items.isNotEmpty(),
        onToggleSelection = {
            if (state.selectionMode) viewModel.clearSelection() else viewModel.selectAllVisible()
        },
        onSync = viewModel::syncFromDisk,
    )
}

/** 收藏 Tab 的顶栏状态；非收藏 Tab 不订阅收藏可见性。 */
@Composable
private fun favoritesTopBarState(
    selectedTab: LibraryHubTab,
    viewModel: FavoritesViewModel,
): HubFavoritesTopBarState? {
    if (selectedTab != LibraryHubTab.FAVORITES) return null
    val cached by viewModel.uiState.collectAsStateWithLifecycle()
    val visibility by viewModel.visibility.collectAsStateWithLifecycle(
        initialValue = viewModel.currentVisibility(),
    )
    val state = resolveVisibleFavoritesState(cached, visibility, viewModel.currentVisibility())
    return HubFavoritesTopBarState(
        selectionMode = state.selectionMode,
        onToggleSelection = { viewModel.toggleSelectionMode() },
    )
}
