package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenFeatureTutorialDialog
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenSegmentedTabs
import com.raven.app.core.designsystem.component.RavenTutorialStep
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenHorizontalShelf
import com.raven.app.core.designsystem.component.RavenListDetailItem
import com.raven.app.core.designsystem.component.RavenListDetailLayout
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/** 「收藏与片单」分栏内部的子分栏：片单管理视图 / 全部收藏列表。 */
private enum class ShelvesPane(val label: String) {
    SHELF_MANAGER("片单"),
    ALL_FAVORITES("全部收藏"),
}

/** 供嵌入式子页向「鸦巢」顶栏汇报连续滚动磨砂进度（0f..1f），避免跨 Tab 滚动状态错乱。 */
internal val LocalLibraryHubScrollSink = staticCompositionLocalOf<((Float) -> Unit)?> { null }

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
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(initialTab, siteId?.value) {
        val resolved = when (initialTab) {
            "downloads" -> LibraryHubTab.DOWNLOADS
            "local" -> LibraryHubTab.LOCAL
            "images" -> LibraryHubTab.IMAGE_FAVORITES
            else -> LibraryHubTab.SHELVES
        }
        viewModel.selectTab(resolved)
    }

    LibraryHubScreenContent(
        uiState = uiState,
        navigator = navigator,
        onSelectTab = viewModel::selectTab,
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
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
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
) {
    var showCreateShelfSheet by rememberSaveable { mutableStateOf(false) }
    var editingShelf by remember { mutableStateOf<Shelf?>(null) }
    var deletingShelf by remember { mutableStateOf<Shelf?>(null) }

    var showCreateSmartShelfSheet by rememberSaveable { mutableStateOf(false) }
    var editingSmartShelf by remember { mutableStateOf<SmartShelf?>(null) }
    var deletingSmartShelf by remember { mutableStateOf<SmartShelf?>(null) }

    var shelvesPane by rememberSaveable(openFavorites, siteId?.value) {
        mutableStateOf(if (openFavorites) ShelvesPane.ALL_FAVORITES else ShelvesPane.SHELF_MANAGER)
    }
    val showingFavorites = uiState.selectedTab == LibraryHubTab.SHELVES && shelvesPane == ShelvesPane.ALL_FAVORITES

    LibraryHubLayout(
        selectedTab = uiState.selectedTab,
        onSelectTab = onSelectTab,
        favoritesSelected = showingFavorites,
        onSelectFavorites = { shelvesPane = if (it) ShelvesPane.ALL_FAVORITES else ShelvesPane.SHELF_MANAGER },
        navigator = navigator,
        siteId = siteId,
        modifier = modifier,
        librarySearch = librarySearch,
        topBarSearchAction = topBarSearchAction,
        localLibrary = localLibrary,
        downloadsViewModel = downloadsViewModel,
        favoritesViewModel = favoritesViewModel,
        shelvesContent = {
            LibraryShelfList(
                uiState = uiState,
                navigator = navigator,
                onDismissMessage = onDismissMessage,
                onCreateShelf = { showCreateShelfSheet = true },
                onEditShelf = { editingShelf = it },
                onToggleShelfPinned = onToggleShelfPinned,
                onDeleteShelf = { deletingShelf = it },
                onCreateSmartShelf = { showCreateSmartShelfSheet = true },
                onEditSmartShelf = { editingSmartShelf = it },
                onDeleteSmartShelf = { deletingSmartShelf = it },
            )
        },
    )

    // Create / Edit Custom Shelf Sheet
    if (showCreateShelfSheet || editingShelf != null) {
        val target = editingShelf
        ShelfEditorBottomSheet(
            editingShelf = target,
            onSave = { name, note, isPinned ->
                if (target == null) {
                    onCreateShelf(name, note, isPinned)
                } else {
                    onUpdateShelf(target.id, name, note, isPinned)
                }
            },
            onDismiss = {
                showCreateShelfSheet = false
                editingShelf = null
            },
            onDelete = if (target != null && !target.isSystem && target.id != Shelf.WATCH_LATER_ID) {
                {
                    editingShelf = null
                    deletingShelf = target
                }
            } else {
                null
            },
        )
    }

    deletingShelf?.let { shelf ->
        LibraryConfirmBottomSheet(
            title = "删除片单「${shelf.name}」？",
            message = "片单内的作品分组关系将被移除，不会删除历史、收藏或已下载文件。",
            confirmLabel = "删除片单",
            onConfirm = { onDeleteShelf(shelf.id) },
            onDismiss = { deletingShelf = null },
        )
    }

    // Create / Edit Smart Shelf Sheet (single-screen)
    if (showCreateSmartShelfSheet || editingSmartShelf != null) {
        val target = editingSmartShelf
        SmartShelfEditorBottomSheet(
            editingShelf = target,
            siteOptions = uiState.allSiteOptions,
            onSave = { name, rule, mediaKind, siteId, isPinned, filterSpec ->
                onSaveSmartShelf(
                    target?.id.orEmpty(),
                    name,
                    rule,
                    mediaKind,
                    siteId,
                    isPinned,
                    filterSpec,
                )
            },
            onDismiss = {
                showCreateSmartShelfSheet = false
                editingSmartShelf = null
            },
            onDelete = if (target != null) {
                {
                    editingSmartShelf = null
                    deletingSmartShelf = target
                }
            } else {
                null
            },
        )
    }

    deletingSmartShelf?.let { smartShelf ->
        LibraryConfirmBottomSheet(
            title = "删除智能片单「${smartShelf.name}」？",
            message = "仅删除该智能规则配置，不会影响任何作品记录。",
            confirmLabel = "删除",
            onConfirm = { onDeleteSmartShelf(smartShelf.id) },
            onDismiss = { deletingSmartShelf = null },
        )
    }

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

/** 离线下载分栏顶栏的「同步磁盘」按钮；状态收集独立成子组合，避免无 VM 场景提前求值。 */
@Composable
private fun DownloadsSyncButton(viewModel: DownloadsViewModel) {
    val colors = LocalRavenColors.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    IconButton(
        onClick = viewModel::syncFromDisk,
        enabled = !state.isSyncingDisk,
        modifier = Modifier.testTag("downloads_sync_disk_button"),
    ) {
        if (state.isSyncingDisk) {
            RavenCircularProgress(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = colors.crimson,
            )
        } else {
            Icon(
                imageVector = RavenIcons.Outlined.Sync,
                contentDescription = "同步磁盘离线记录",
                tint = colors.inkPrimary,
            )
        }
    }
}

/** 横排片单区末尾 / 空态用的「新建」卡片。 */
@Composable
private fun HubCreateActionCard(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier
            .aspectRatio(1.6f)
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("hub_create_action_card"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "+",
            style = MaterialTheme.typography.headlineMedium,
            color = colors.crimson,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = colors.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LibraryHubLayout(
    selectedTab: LibraryHubTab,
    onSelectTab: (LibraryHubTab) -> Unit,
    favoritesSelected: Boolean,
    onSelectFavorites: (Boolean) -> Unit,
    navigator: LibraryNavigator,
    siteId: SiteId?,
    modifier: Modifier,
    librarySearch: (@Composable () -> Unit)?,
    topBarSearchAction: (@Composable () -> Unit)?,
    localLibrary: @Composable () -> Unit,
    downloadsViewModel: DownloadsViewModel?,
    favoritesViewModel: FavoritesViewModel?,
    shelvesContent: @Composable () -> Unit,
) {
    var collectionLayout by rememberSaveable { mutableStateOf(defaultCollectionLayout()) }
    var activeScrollFraction by remember(selectedTab, favoritesSelected) { mutableFloatStateOf(0f) }
    val scrollSink: (Float) -> Unit = remember(selectedTab, favoritesSelected) {
        { fraction -> activeScrollFraction = fraction }
    }
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("library_hub_screen"),
    ) {
        RavenTopBar(
            title = "鸦巢",
            frostedFraction = activeScrollFraction,
            collapseFraction = activeScrollFraction,
            showBottomHairline = activeScrollFraction > 0.05f,
            ambientTint = colors.crimson,
            ambientGlowAlpha = 0.08f,
            actions = {
                topBarSearchAction?.invoke()
                if ((selectedTab == LibraryHubTab.SHELVES && favoritesSelected) || selectedTab == LibraryHubTab.DOWNLOADS) {
                    LibraryCollectionLayoutButton(
                        layout = collectionLayout,
                        onToggle = { collectionLayout = collectionLayout.toggled() },
                    )
                }
                if ((selectedTab == LibraryHubTab.SHELVES && favoritesSelected) && favoritesViewModel != null) {
                    val favoritesState by favoritesViewModel.uiState.collectAsStateWithLifecycle()
                    IconButton(
                        onClick = { favoritesViewModel.toggleSelectionMode() },
                        modifier = Modifier.testTag("favorites_multiselect_button"),
                    ) {
                        Icon(
                            imageVector = if (favoritesState.selectionMode) RavenIcons.Filled.CheckBox else RavenIcons.Outlined.CheckBox,
                            contentDescription = "批量管理",
                            tint = if (favoritesState.selectionMode) colors.crimson else colors.inkPrimary,
                        )
                    }
                }
                if (selectedTab == LibraryHubTab.DOWNLOADS) {
                    downloadsViewModel?.let { DownloadsSyncButton(viewModel = it) }
                }
            },
        )

        librarySearch?.invoke()
        RavenListDetailLayout(
            modifier = Modifier.weight(1f),
            listPane = {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().testTag("library_hub_section_list"),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(LibraryHubTab.entries, key = { it.name }) { tab ->
                        RavenListDetailItem(
                            label = tab.label,
                            selected = selectedTab == tab,
                            onClick = { onSelectTab(tab) },
                        )
                    }
                }
            },
        ) { expanded ->
            Column(Modifier.fillMaxSize()) {
                if (!expanded) {
                    val maxTabHeight = if (LocalDensity.current.fontScale > 1.2f) 60.dp else 48.dp
                    RavenSegmentedTabs(
                        items = LibraryHubTab.entries,
                        selectedItem = selectedTab,
                        labelProvider = LibraryHubTab::label,
                        onItemSelected = onSelectTab,
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .heightIn(max = maxTabHeight)
                            .testTag("library_hub_tabs"),
                    )
                }
                if (selectedTab == LibraryHubTab.SHELVES) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp)
                            .testTag("library_shelves_pane_tabs"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ShelvesPane.entries.forEach { pane ->
                            val isSelected = if (favoritesSelected) {
                                pane == ShelvesPane.ALL_FAVORITES
                            } else {
                                pane == ShelvesPane.SHELF_MANAGER
                            }
                            RavenFilterChip(
                                label = pane.label,
                                selected = isSelected,
                                onClick = { onSelectFavorites(pane == ShelvesPane.ALL_FAVORITES) },
                            )
                        }
                    }
                }
                CompositionLocalProvider(LocalLibraryHubScrollSink provides scrollSink) {
                    Box(Modifier.weight(1f)) {
                        when (selectedTab) {
                            LibraryHubTab.SHELVES -> if (favoritesSelected) {
                                favoritesViewModel?.let {
                                    FavoritesScreen(
                                        navigator = navigator,
                                        siteId = siteId,
                                        embedded = true,
                                        collectionLayout = collectionLayout,
                                        viewModel = it,
                                        onScrollFractionChange = scrollSink,
                                    )
                                }
                            } else shelvesContent()
                            LibraryHubTab.DOWNLOADS -> downloadsViewModel?.let {
                                DownloadsScreen(
                                    navigator = navigator,
                                    siteId = siteId,
                                    embedded = true,
                                    collectionLayout = collectionLayout,
                                    viewModel = it,
                                    onScrollFractionChange = scrollSink,
                                )
                            }
                            LibraryHubTab.LOCAL -> localLibrary()
                            LibraryHubTab.IMAGE_FAVORITES -> ImageFavoritesScreen(
                                navigator = navigator,
                                embedded = true,
                                onScrollFractionChange = scrollSink,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryShelfList(
    uiState: LibraryHubUiState,
    navigator: LibraryNavigator,
    onDismissMessage: () -> Unit,
    onCreateShelf: () -> Unit,
    onEditShelf: (Shelf) -> Unit,
    onToggleShelfPinned: (Shelf) -> Unit,
    onDeleteShelf: (Shelf) -> Unit,
    onCreateSmartShelf: () -> Unit,
    onEditSmartShelf: (SmartShelf) -> Unit,
    onDeleteSmartShelf: (SmartShelf) -> Unit,
) {
    val colors = LocalRavenColors.current
    val listState = rememberLazyListState()
    val scrollFraction by rememberRavenTopBarScrollFraction(listState)
    val hubScrollSink = LocalLibraryHubScrollSink.current
    LaunchedEffect(scrollFraction, hubScrollSink) {
        hubScrollSink?.invoke(scrollFraction)
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (uiState.message != null) {
            item(key = "hub_feedback") {
                LibraryFeedbackBanner(
                    message = uiState.message,
                    tone = RavenStatusTone.ACCENT,
                    onDismiss = onDismissMessage,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        item(key = "hub_watch_later_shelf") {
            RavenHorizontalShelf(
                title = "稍后观看",
                subtitle = "${uiState.watchLaterItems.size} 项待看",
                actionLabel = if (uiState.watchLaterItems.isNotEmpty()) "管理全部" else null,
                onActionClick = { navigator.openShelfDetail(Shelf.WATCH_LATER_ID) },
                modifier = Modifier.testTag("hub_watch_later_shelf"),
            ) {
                if (uiState.watchLaterItems.isEmpty()) {
                    item(key = "hub_watch_later_empty") {
                        Text(
                            text = "在详情页轻点「稍后看」加入这里",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkTertiary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                        )
                    }
                } else {
                    items(
                        items = uiState.watchLaterItems,
                        key = { "wl_${it.compositeKey}" },
                    ) { shelfItem ->
                        val mediaItem = MediaItem(
                            siteId = shelfItem.siteId,
                            id = shelfItem.mediaId,
                            url = shelfItem.url,
                            kind = shelfItem.kind,
                            title = shelfItem.title,
                            coverUrl = shelfItem.coverUrl,
                            durationSeconds = shelfItem.durationSeconds,
                            pageCount = shelfItem.pageCount,
                        )
                        val badge = uiState.siteLabels[shelfItem.siteId]
                            ?: shelfItem.siteId.value
                        if (shelfItem.kind.isVideo) {
                            RavenVideoCard(
                                item = mediaItem,
                                onClick = { navigator.openMedia(mediaItem) },
                                badgeText = badge,
                                subtitleOverride = if (shelfItem.completed) "已看完" else null,
                                modifier = Modifier.width(216.dp),
                            )
                        } else {
                            RavenGalleryCard(
                                item = mediaItem,
                                onClick = { navigator.openMedia(mediaItem) },
                                badgeText = badge,
                                modifier = Modifier.width(142.dp),
                            )
                        }
                    }
                }
            }
        }

        item(key = "hub_custom_shelves_shelf") {
            CustomShelves(uiState, navigator, onCreateShelf, onEditShelf, onToggleShelfPinned, onDeleteShelf)
        }
        item(key = "hub_smart_shelves_shelf") {
            SmartShelves(uiState, navigator, onCreateSmartShelf, onEditSmartShelf, onDeleteSmartShelf)
        }
    }
}

@Composable
private fun CustomShelves(
    uiState: LibraryHubUiState,
    navigator: LibraryNavigator,
    onCreateShelf: () -> Unit,
    onEditShelf: (Shelf) -> Unit,
    onToggleShelfPinned: (Shelf) -> Unit,
    onDeleteShelf: (Shelf) -> Unit,
) {
    RavenHorizontalShelf(
        title = "自定义片单",
        subtitle = "${uiState.shelves.size} 个片单",
        actionLabel = "新建片单",
        onActionClick = { onCreateShelf() },
        modifier = Modifier.testTag("hub_custom_shelves_shelf"),
    ) {
        if (uiState.shelves.isEmpty()) {
            item(key = "hub_custom_shelves_empty") {
                HubCreateActionCard(
                    title = "新建片单",
                    onClick = { onCreateShelf() },
                    modifier = Modifier.width(220.dp),
                )
            }
        } else {
            items(
                items = uiState.shelves,
                key = { "shelf_${it.shelf.id}" },
            ) { summary ->
                ShelfSummaryCard(
                    summary = summary,
                    onClick = { navigator.openShelfDetail(summary.shelf.id) },
                    onEditClick = { onEditShelf(summary.shelf) },
                    onTogglePinClick = { onToggleShelfPinned(summary.shelf) },
                    onDeleteClick = if (summary.shelf.isSystem ||
                        summary.shelf.id == Shelf.WATCH_LATER_ID
                    ) {
                        null
                    } else {
                        { onDeleteShelf(summary.shelf) }
                    },
                    modifier = Modifier.width(280.dp),
                )
            }
            item(key = "hub_custom_shelves_create") {
                HubCreateActionCard(
                    title = "新建片单",
                    onClick = { onCreateShelf() },
                    modifier = Modifier.width(220.dp),
                )
            }
        }
    }
}

@Composable
private fun SmartShelves(
    uiState: LibraryHubUiState,
    navigator: LibraryNavigator,
    onCreateSmartShelf: () -> Unit,
    onEditSmartShelf: (SmartShelf) -> Unit,
    onDeleteSmartShelf: (SmartShelf) -> Unit,
) {
    RavenHorizontalShelf(
        title = "智能片单",
        subtitle = "${uiState.smartShelves.size} 条规则",
        actionLabel = "新建智能片单",
        onActionClick = { onCreateSmartShelf() },
        modifier = Modifier.testTag("hub_smart_shelves_shelf"),
    ) {
        if (uiState.smartShelves.isEmpty()) {
            item(key = "hub_smart_shelves_empty") {
                HubCreateActionCard(
                    title = "新建智能片单",
                    onClick = { onCreateSmartShelf() },
                    modifier = Modifier.width(220.dp),
                )
            }
        } else {
            items(
                items = uiState.smartShelves,
                key = { "smart_${it.smartShelf.id}" },
            ) { summary ->
                SmartShelfSummaryCard(
                    summary = summary,
                    onClick = { navigator.openSmartShelfDetail(summary.smartShelf.id) },
                    onEditClick = { onEditSmartShelf(summary.smartShelf) },
                    onDeleteClick = { onDeleteSmartShelf(summary.smartShelf) },
                    modifier = Modifier.width(280.dp),
                )
            }
            item(key = "hub_smart_shelves_create") {
                HubCreateActionCard(
                    title = "新建智能片单",
                    onClick = { onCreateSmartShelf() },
                    modifier = Modifier.width(220.dp),
                )
            }
        }
    }
}
