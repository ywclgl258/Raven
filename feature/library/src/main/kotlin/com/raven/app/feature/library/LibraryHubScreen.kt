package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenFeatureTutorialDialog
import com.raven.app.core.designsystem.component.RavenTutorialStep
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
internal fun ShelfHubTutorial(
    uiState: LibraryHubUiState,
    onCompleteTutorial: () -> Unit,
    onSkipAllTutorials: () -> Unit,
) {
    if (uiState.showLibraryTutorial) {
        RavenFeatureTutorialDialog(
            featureTitle = "鸦巢功能导览",
            steps = listOf(
                RavenTutorialStep(
                    badge = "收藏与片单",
                    title = "待看、片单与全部收藏",
                    description = "「稍后观看」收纳待看作品，自定义片单与智能片单支持新建和编辑；「全部收藏」提供按站点筛选的完整收藏列表。",
                    icon = RavenIcons.Outlined.WatchLater,
                ),
                RavenTutorialStep(
                    badge = "离线下载",
                    title = "离线内容统一管理",
                    description = "进行中、已完成与磁盘同步的下载全部集中在这里，顶部可切换瀑布流 / 列表视图并同步磁盘记录。",
                    icon = RavenIcons.Outlined.Collections,
                ),
                RavenTutorialStep(
                    badge = "本地导入与单图收藏",
                    title = "本地内容与高光画面",
                    description = "本地导入 CBZ/ZIP、图片目录与本地视频离线观看；阅读器收藏的单页高光集中在「单图收藏」。",
                    icon = RavenIcons.Outlined.FolderZip,
                ),
            ),
            onComplete = onCompleteTutorial,
            onSkipAll = onSkipAllTutorials,
        )
    }
}

/** 供嵌入式子页向「鸦巢」顶栏汇报连续滚动磨砂进度（0f..1f），避免跨 Tab 滚动状态错乱。 */
internal val LocalLibraryHubScrollSink = staticCompositionLocalOf<((Float) -> Unit)?> { null }

internal fun resolveInitialLibraryHubTab(initialTab: String?): LibraryHubTab? = when (initialTab?.lowercase()) {
    "downloads" -> LibraryHubTab.DOWNLOADS
    "local" -> LibraryHubTab.LOCAL
    "images" -> LibraryHubTab.IMAGE_FAVORITES
    "favorites", "shelves" -> LibraryHubTab.SHELVES
    else -> null
}

internal fun resolveLibraryHubTopBarTitle(
    selectedTab: LibraryHubTab,
    favoritesSelected: Boolean,
    showBackButton: Boolean,
    explicitTitle: String? = null,
    tabChangedByUser: Boolean = false,
): String {
    if (!showBackButton) return "鸦巢"
    if (!tabChangedByUser && !explicitTitle.isNullOrBlank()) return explicitTitle
    return when (selectedTab) {
        LibraryHubTab.SHELVES -> if (favoritesSelected) "全部收藏" else "收藏与片单"
        LibraryHubTab.DOWNLOADS -> "离线下载"
        LibraryHubTab.LOCAL -> "本地导入"
        LibraryHubTab.IMAGE_FAVORITES -> "单图收藏"
    }
}

data class LibraryHubTopBarConfig(
    val showBackButton: Boolean = false,
    val onBack: (() -> Unit)? = null,
    val explicitTitle: String? = null,
    val tabChangedByUser: Boolean = false,
)

/**
 * 「鸦巢」 Asset & Management Hub (`LibraryHubScreen`).
 *
 * 4 个正交分栏：收藏与片单 / 离线下载 / 本地导入 / 单图收藏。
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
    val visibility by viewModel.visibility.collectAsState(initial = viewModel.currentVisibility())
    // The render guard is still active while the lifecycle-gated content collector is stopped.
    val uiState = if (cachedState.visibility == visibility && visibility == viewModel.currentVisibility()) cachedState
    else LibraryHubUiState(selectedTab = cachedState.selectedTab)

    val initialRequestKey = initialTab?.let { "${it.lowercase()}|${siteId?.value.orEmpty()}" }
    var consumedInitialRequest by rememberSaveable { mutableStateOf<String?>(null) }
    var tabChangedByUser by rememberSaveable(initialRequestKey) { mutableStateOf(false) }
    LaunchedEffect(initialRequestKey) {
        val resolved = resolveInitialLibraryHubTab(initialTab)
        if (initialRequestKey != null && resolved != null && consumedInitialRequest != initialRequestKey) {
            consumedInitialRequest = initialRequestKey
            viewModel.selectTab(resolved)
        }
    }

    LibraryHubScreenContent(
        uiState = uiState,
        navigator = navigator,
        onSelectTab = { tab ->
            tabChangedByUser = true
            viewModel.selectTab(tab)
        },
        openFavorites = initialTab == "favorites",
        siteId = siteId,
        onCreateShelf = viewModel::createShelf,
        onUpdateShelf = viewModel::updateShelf,
        onToggleShelfPinned = viewModel::toggleShelfPinned,
        onDeleteShelf = viewModel::deleteShelf,
        onSaveSmartShelf = viewModel::saveSmartShelf,
        onDeleteSmartShelf = viewModel::deleteSmartShelf,
        onDismissMessage = viewModel::clearMessage,
        onCompleteTutorial = viewModel::completeLibraryTutorial,
        onSkipAllTutorials = viewModel::skipAllTutorials,
        librarySearch = null,
        topBarSearchAction = { LibrarySearchIconButton(navigator) },
        localLibrary = { LocalLibraryScreen(navigator, embedded = true) },
        downloadsViewModel = downloadsViewModel,
        favoritesViewModel = favoritesViewModel,
        topBarConfig = LibraryHubTopBarConfig(
            showBackButton = showBackButton,
            onBack = onBack ?: navigator::navigateBack,
            explicitTitle = title,
            tabChangedByUser = tabChangedByUser,
        ),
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
    openFavorites: Boolean = false,
    siteId: SiteId? = null,
    librarySearch: (@Composable () -> Unit)? = null,
    topBarSearchAction: (@Composable () -> Unit)? = null,
    localLibrary: @Composable () -> Unit = {},
    /** 由 [LibraryHubScreen] 注入；预览 / 截图直调内容函数时可保持 null（嵌入式分栏不渲染）。 */
    downloadsViewModel: DownloadsViewModel? = null,
    favoritesViewModel: FavoritesViewModel? = null,
    topBarConfig: LibraryHubTopBarConfig = LibraryHubTopBarConfig(),
) {
    val controls = rememberShelfHubControls(openFavorites, siteId)
    val showingFavorites = uiState.selectedTab == LibraryHubTab.SHELVES && controls.shelvesPane == ShelvesPane.ALL_FAVORITES

    LibraryHubLayout(
        selectedTab = uiState.selectedTab,
        onSelectTab = onSelectTab,
        favoritesSelected = showingFavorites,
        onSelectFavorites = { controls.shelvesPane = if (it) ShelvesPane.ALL_FAVORITES else ShelvesPane.SHELF_MANAGER },
        navigator = navigator,
        siteId = siteId,
        modifier = modifier,
        librarySearch = librarySearch,
        topBarSearchAction = topBarSearchAction,
        localLibrary = localLibrary,
        downloadsViewModel = downloadsViewModel,
        favoritesViewModel = favoritesViewModel,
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
