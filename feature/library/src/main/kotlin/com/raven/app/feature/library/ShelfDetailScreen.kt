package com.raven.app.feature.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenCompactMediaRow
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenExpandableSearchTopBar
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SiteId
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Custom & Built-In Watch Later Shelf Detail Screen (`ShelfDetailScreen`).
 */
@Composable
fun ShelfDetailScreen(
    shelfId: String,
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    viewModel: ShelfDetailViewModel = koinViewModel(
        key = "shelf_detail_$shelfId",
        parameters = { parametersOf(ShelfDetailTarget.Custom(shelfId)) },
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.deleted) {
        if (uiState.deleted) navigator.navigateBack()
    }

    LaunchedEffect(uiState.pendingLaunch) {
        val launch = uiState.pendingLaunch ?: return@LaunchedEffect
        viewModel.consumeLaunchEvent()
        navigator.openMedia(
            item = launch.firstItem,
            offlineOnly = launch.offlineOnly,
            queueToken = launch.queueToken,
        )
    }

    ShelfDetailScreenBody(
        uiState = uiState,
        navigator = navigator,
        screenTestTag = "shelf_detail_screen",
        onSearchQueryChange = viewModel::updateSearchQuery,
        onSelectCompletion = viewModel::selectCompletionFilter,
        onSelectMediaKind = viewModel::selectMediaKindFilter,
        onSelectSite = viewModel::selectSiteFilter,
        onSelectAddedWindow = viewModel::selectAddedWindow,
        onSelectViewSort = viewModel::selectViewSort,
        onResetFilters = viewModel::resetFilters,
        onMoveUp = viewModel::moveItemUp,
        onMoveDown = viewModel::moveItemDown,
        onToggleCompleted = viewModel::toggleItemCompleted,
        onRemoveItem = viewModel::removeItem,
        onStartOnlineQueue = { viewModel.startSequentialOnline() },
        onStartOfflineQueue = { viewModel.startSequentialOffline() },
        onEnqueueMissingDownloads = viewModel::enqueueMissingDownloads,
        onCancelBatchDownload = viewModel::cancelBatchDownload,
        onSaveCustomMetadata = viewModel::updateCustomShelfMetadata,
        onSaveSmartMetadata = null,
        onDeleteShelf = viewModel::deleteCurrentShelf,
        onClearMessage = viewModel::clearMessage,
        modifier = modifier,
    )
}

@Composable
internal fun ShelfDetailScreenBody(
    uiState: ShelfDetailUiState,
    navigator: LibraryNavigator,
    screenTestTag: String,
    onSearchQueryChange: (String) -> Unit,
    onSelectCompletion: (ShelfCompletionFilter) -> Unit,
    onSelectMediaKind: (MediaKind?) -> Unit,
    onSelectSite: (SiteId?) -> Unit,
    onSelectAddedWindow: (ShelfAddedWindow) -> Unit,
    onSelectViewSort: (ShelfViewSort) -> Unit,
    onResetFilters: () -> Unit,
    onMoveUp: (SiteId, String) -> Unit,
    onMoveDown: (SiteId, String) -> Unit,
    onToggleCompleted: (ShelfEntryUi) -> Unit,
    onRemoveItem: (SiteId, String) -> Unit,
    onStartOnlineQueue: () -> Unit,
    onStartOfflineQueue: () -> Unit,
    onEnqueueMissingDownloads: () -> Unit,
    onCancelBatchDownload: () -> Unit,
    onSaveCustomMetadata: ((name: String, note: String, isPinned: Boolean, coverKey: String?, clearCover: Boolean) -> Unit)?,
    onSaveSmartMetadata: ((name: String, rule: com.raven.app.core.model.SmartShelfRule, kind: MediaKind?, siteId: SiteId?, isPinned: Boolean, filterSpec: SmartShelfFilterSpec) -> Unit)?,
    onDeleteShelf: () -> Unit,
    onClearMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var showSortSheet by rememberSaveable { mutableStateOf(false) }
    var showOfflinePrepSheet by rememberSaveable { mutableStateOf(false) }
    var showEditSheet by rememberSaveable { mutableStateOf(false) }
    var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }
    var activeEntryMenu by remember { mutableStateOf<ShelfEntryUi?>(null) }
    val effectiveSearchExpanded = searchExpanded || uiState.filterState.searchQuery.isNotEmpty()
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

    val availableSorts = remember(uiState.isSmartShelf) {
        if (uiState.isSmartShelf) {
            listOf(ShelfViewSort.NEWEST, ShelfViewSort.OLDEST, ShelfViewSort.TITLE_AZ)
        } else {
            ShelfViewSort.entries
        }
    }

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
                        IconButton(onClick = navigator::navigateBack) {
                            Icon(
                                imageVector = RavenIcons.AutoMirrored.ArrowBack,
                                contentDescription = "返回",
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
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = listTopPadding, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
            if (!uiState.message.isNullOrBlank()) {
                item(key = "shelf_msg") {
                    LibraryFeedbackBanner(
                        message = uiState.message,
                        tone = RavenStatusTone.ACCENT,
                        onDismiss = onClearMessage,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }

            // Header metadata card (notes / smart rule / sequential CTAs)
            item(key = "shelf_header_card") {
                ShelfHeaderActionsCard(
                    uiState = uiState,
                    onStartOnlineQueue = onStartOnlineQueue,
                    onStartOfflineQueue = onStartOfflineQueue,
                    onOpenOfflinePrep = { showOfflinePrepSheet = true },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            // Collapsible multi-filter bar (search moved to top bar)
            item(key = "shelf_search_and_filter") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (uiState.filterState.hasActiveFilters) {
                                "已筛选 · ${uiState.visibleEntries.size} / ${uiState.totalItemCount} 项"
                            } else {
                                "筛选与分类 · 共 ${uiState.visibleEntries.size} 项"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.inkSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        if (uiState.filterState.hasActiveFilters) {
                            RavenTextButton(
                                text = "重置筛选",
                                onClick = onResetFilters,
                                size = RavenButtonSize.Small,
                            )
                        }
                        IconButton(
                            onClick = { showFilters = !showFilters },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(
                                    if (showFilters || uiState.filterState.hasActiveFilters) {
                                        colors.crimson.copy(alpha = 0.16f)
                                    } else {
                                        colors.surface2
                                    },
                                )
                                .border(0.5.dp, colors.hairline, CircleShape)
                                .testTag("shelf_toggle_filters_button"),
                        ) {
                            Icon(
                                imageVector = RavenIcons.Outlined.FilterList,
                                contentDescription = "展开筛选",
                                tint = if (uiState.filterState.hasActiveFilters) colors.crimson else colors.inkPrimary,
                            )
                        }
                    }

                    val motionReduced = com.raven.app.core.designsystem.theme.LocalMotionReduced.current
                    AnimatedVisibility(
                        visible = showFilters,
                        enter = if (motionReduced) {
                            EnterTransition.None
                        } else {
                            expandVertically(tween(200, easing = com.raven.app.core.designsystem.theme.RavenMotion.HarmonyDecelerationEasing)) +
                                fadeIn(tween(160))
                        },
                        exit = if (motionReduced) {
                            ExitTransition.None
                        } else {
                            shrinkVertically(tween(170, easing = com.raven.app.core.designsystem.theme.RavenMotion.HarmonyDecelerationEasing)) +
                                fadeOut(tween(120))
                        },
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.testTag("shelf_multi_filters"),
                        ) {
                            RavenFilterChipRow(
                                items = ShelfCompletionFilter.entries,
                                selectedItem = uiState.filterState.completionFilter,
                                labelProvider = { it.label },
                                onItemSelected = onSelectCompletion,
                                keyProvider = { it.name },
                            )
                            LibraryMediaFilterChips(
                                selected = LibraryMediaFilter.fromKind(uiState.filterState.mediaKindFilter),
                                onSelect = { onSelectMediaKind(it.mediaKind) },
                            )
                            RavenFilterChipRow(
                                items = ShelfAddedWindow.entries,
                                selectedItem = uiState.filterState.addedWindow,
                                labelProvider = { it.label },
                                onItemSelected = onSelectAddedWindow,
                                keyProvider = { it.name },
                            )
                            LibrarySiteFilterChips(
                                options = uiState.siteOptions,
                                selectedSiteId = uiState.filterState.siteIdFilter,
                                onSelectSite = onSelectSite,
                            )
                            if (uiState.filterState.hasActiveFilters) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    RavenTextButton(
                                        text = "重置筛选",
                                        onClick = onResetFilters,
                                        size = RavenButtonSize.Small,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (uiState.visibleEntries.isEmpty()) {
                item(key = "shelf_empty") {
                    RavenEmptyState(
                        title = if (uiState.totalItemCount == 0) "片单内暂无作品" else "没有匹配的筛选结果",
                        message = if (uiState.totalItemCount == 0) {
                            if (uiState.isSmartShelf) {
                                "暂无满足该智能片单规则的作品。"
                            } else {
                                "在任意作品卡片长按或详情页中可快速加入此片单。"
                            }
                        } else {
                            "尝试调整关键词、类型、完成状态或时间范围筛选。"
                        },
                        actionLabel = if (uiState.filterState.hasActiveFilters) "重置筛选" else null,
                        onActionClick = if (uiState.filterState.hasActiveFilters) onResetFilters else null,
                    )
                }
            } else {
                itemsIndexed(
                    items = uiState.visibleEntries,
                    key = { _, entry -> entry.compositeKey },
                ) { index, entry ->
                    ShelfEntryRow(
                        entry = entry,
                        canMoveUp = uiState.canManualReorder && index > 0,
                        canMoveDown = uiState.canManualReorder && index < uiState.visibleEntries.lastIndex,
                        onClick = {
                            navigator.openMedia(
                                item = entry.mediaItem,
                                startPage = entry.resumePage,
                            )
                        },
                        onMoveUp = { onMoveUp(entry.siteId, entry.mediaId) },
                        onMoveDown = { onMoveDown(entry.siteId, entry.mediaId) },
                        onMenuClick = { activeEntryMenu = entry },
                        modifier = Modifier
                            .animateItem()
                            .padding(horizontal = 16.dp),
                    )
                }
            }
            }

            RavenExpandableSearchTopBar(
                title = uiState.title.ifBlank { if (uiState.isSmartShelf) "智能片单" else "片单详情" },
                subtitle = "${uiState.visibleEntries.size} / ${uiState.totalItemCount} 项 · ${uiState.filterState.viewSort.label}",
                searchQuery = uiState.filterState.searchQuery,
                onSearchQueryChange = onSearchQueryChange,
                searchExpanded = effectiveSearchExpanded,
                onSearchExpandedChange = { searchExpanded = it },
                searchPlaceholder = "片单内搜索标题或站点…",
                frostedFraction = topBarFrostedFraction,
                showBottomHairline = topBarFrostedFraction > 0.05f,
                collapseFraction = scrollFraction,
                ambientTint = colors.crimson,
                ambientGlowAlpha = 0.08f,
                navigationIcon = {
                    IconButton(onClick = navigator::navigateBack) {
                        Icon(
                            imageVector = RavenIcons.AutoMirrored.ArrowBack,
                            contentDescription = "返回",
                            tint = colors.inkPrimary,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showOfflinePrepSheet = true },
                        modifier = Modifier.testTag("shelf_offline_prep_button"),
                    ) {
                        Icon(
                            imageVector = RavenIcons.Outlined.CloudDownload,
                            contentDescription = "离线准备",
                            tint = colors.inkPrimary,
                        )
                    }
                    IconButton(
                        onClick = { showSortSheet = true },
                        modifier = Modifier.testTag("shelf_sort_button"),
                    ) {
                        Icon(
                            imageVector = RavenIcons.AutoMirrored.Sort,
                            contentDescription = "视图排序",
                            tint = colors.inkPrimary,
                        )
                    }
                    IconButton(
                        onClick = { showEditSheet = true },
                        modifier = Modifier.testTag("shelf_edit_button"),
                    ) {
                        Icon(
                            imageVector = RavenIcons.Outlined.Edit,
                            contentDescription = "编辑片单",
                            tint = colors.inkPrimary,
                        )
                    }
                },
                searchButtonTestTag = "shelf_search_button",
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .onSizeChanged { topBarHeightPx = it.height },
            )
        }
    }

    // View Sort Bottom Sheet (never overwrites manual order)
    if (showSortSheet) {
        ShelfSortBottomSheet(
            availableSorts = availableSorts,
            selectedSort = uiState.filterState.viewSort,
            isSmartShelf = uiState.isSmartShelf,
            onSelectSort = {
                onSelectViewSort(it)
                showSortSheet = false
            },
            onDismiss = { showSortSheet = false },
        )
    }

    // Offline Preparation Bottom Sheet
    if (showOfflinePrepSheet) {
        ShelfOfflinePreparationSheet(
            summary = uiState.offlinePrep,
            batchProgress = uiState.batchProgress,
            onEnqueueMissing = onEnqueueMissingDownloads,
            onCancelBatch = onCancelBatchDownload,
            onOpenDownloads = {
                showOfflinePrepSheet = false
                navigator.openDownloads()
            },
            onDismiss = { showOfflinePrepSheet = false },
        )
    }

    // Per-entry Action Sheet
    activeEntryMenu?.let { entry ->
        ShelfEntryActionSheet(
            entry = entry,
            isCustomShelf = !uiState.isSmartShelf,
            onOpenOnline = {
                navigator.openMedia(entry.mediaItem, startPage = entry.resumePage)
            },
            onOpenOffline = if (entry.isOfflineReady) {
                { navigator.openMedia(entry.mediaItem, offlineOnly = true, startPage = entry.resumePage) }
            } else {
                null
            },
            onToggleCompleted = { onToggleCompleted(entry) },
            onRemove = { onRemoveItem(entry.siteId, entry.mediaId) },
            onDismiss = { activeEntryMenu = null },
        )
    }

    // Edit Sheet (Custom Shelf Metadata w/ Custom Cover vs Smart Shelf Editor)
    if (showEditSheet) {
        if (!uiState.isSmartShelf && uiState.shelf != null && onSaveCustomMetadata != null) {
            ShelfMetadataEditBottomSheet(
                shelf = uiState.shelf,
                entries = uiState.allEntries,
                onSave = onSaveCustomMetadata,
                onDelete = if (!uiState.shelf.isSystem && uiState.shelf.id != Shelf.WATCH_LATER_ID) {
                    {
                        showEditSheet = false
                        showDeleteConfirm = true
                    }
                } else {
                    null
                },
                onDismiss = { showEditSheet = false },
            )
        } else if (uiState.isSmartShelf && uiState.smartShelf != null && onSaveSmartMetadata != null) {
            SmartShelfEditorBottomSheet(
                editingShelf = uiState.smartShelf,
                siteOptions = uiState.allSiteOptions,
                onSave = onSaveSmartMetadata,
                onDelete = {
                    showEditSheet = false
                    showDeleteConfirm = true
                },
                onDismiss = { showEditSheet = false },
            )
        }
    }

    if (showDeleteConfirm) {
        com.raven.app.core.designsystem.component.RavenConfirmDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = "删除「${uiState.title}」？",
            message = if (uiState.isSmartShelf) {
                "仅删除该智能片单规则，不影响任何作品数据。"
            } else {
                "片单分组将被删除，历史记录、收藏与离线下载均会保留。"
            },
            confirmLabel = "确认删除",
            destructive = true,
            onConfirm = {
                showDeleteConfirm = false
                onDeleteShelf()
            },
        )
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ShelfHeaderActionsCard(
    uiState: ShelfDetailUiState,
    onStartOnlineQueue: () -> Unit,
    onStartOfflineQueue: () -> Unit,
    onOpenOfflinePrep: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val siteLabelMap = remember(uiState.allSiteOptions) {
        uiState.allSiteOptions.associate { it.siteId to it.label }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (uiState.note.isNotBlank()) {
            Text(
                text = uiState.note,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkSecondary,
            )
        }

        uiState.smartShelf?.let { smart ->
            val badges = remember(smart, siteLabelMap) {
                buildSmartShelfRuleBadges(smart = smart, siteLabels = siteLabelMap)
            }
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.testTag("shelf_smart_rule_badges"),
            ) {
                badges.forEach { badge ->
                    RavenStatusPill(
                        text = badge.text,
                        tone = if (badge.accent) RavenStatusTone.ACCENT else RavenStatusTone.NEUTRAL,
                    )
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RavenStatusPill(
                text = "已离线 ${uiState.offlinePrep.readyItems.size}",
                tone = RavenStatusTone.SUCCESS,
                icon = RavenIcons.Filled.CloudDone,
            )
            if (uiState.offlinePrep.queuedItems.isNotEmpty()) {
                RavenStatusPill(
                    text = "队列中 ${uiState.offlinePrep.queuedItems.size}",
                    tone = RavenStatusTone.WARNING,
                )
            }
            if (uiState.offlinePrep.missingItems.isNotEmpty()) {
                RavenStatusPill(
                    text = "待下载 ${uiState.offlinePrep.missingItems.size}",
                    tone = RavenStatusTone.NEUTRAL,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RavenPrimaryButton(
                text = "顺序连看",
                onClick = onStartOnlineQueue,
                modifier = Modifier
                    .weight(1f)
                    .testTag("shelf_sequential_online_button"),
                enabled = uiState.visibleEntries.isNotEmpty(),
                variant = RavenPrimaryButtonVariant.Cta,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                leadingIcon = RavenIcons.Filled.PlayArrow,
                maxLines = 2,
            )

            RavenSecondaryButton(
                text = "仅离线连看",
                onClick = onStartOfflineQueue,
                modifier = Modifier
                    .weight(1f)
                    .testTag("shelf_sequential_offline_button"),
                enabled = uiState.offlinePrep.readyItems.isNotEmpty(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                leadingIcon = RavenIcons.Outlined.OfflinePin,
                maxLines = 2,
            )

            IconButton(
                onClick = onOpenOfflinePrep,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(colors.surface2)
                    .border(0.5.dp, colors.hairline, CircleShape),
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.CloudDownload,
                    contentDescription = "离线准备",
                    tint = colors.inkPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun ShelfEntryRow(
    entry: ShelfEntryUi,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onClick: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current

    RavenCompactMediaRow(
        item = entry.mediaItem,
        onClick = onClick,
        onLongClick = onMenuClick,
        subtitle = buildList {
            add(entry.siteLabel)
            add(entry.kind.displayLabel())
            if (entry.addedAt > 0L) add(formatRelativeTime(entry.addedAt))
        }.joinToString(" · "),
        progressFraction = entry.progressFraction,
        badgeText = if (entry.isOfflineReady) "离线" else null,
        statusContent = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (entry.completed) {
                    RavenStatusPill(text = "已完成", tone = RavenStatusTone.SUCCESS)
                }
                if (!entry.isOfflineReady && entry.downloadStatus != null && entry.downloadStatus.isInProgressBucket()) {
                    RavenStatusPill(
                        text = entry.downloadStatus.displayLabel(),
                        tone = RavenStatusTone.WARNING,
                    )
                }
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (canMoveUp || canMoveDown) {
                    IconButton(
                        onClick = onMoveUp,
                        enabled = canMoveUp,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = RavenIcons.Outlined.KeyboardArrowUp,
                            contentDescription = "上移",
                            tint = if (canMoveUp) colors.inkSecondary else colors.inkTertiary.copy(alpha = 0.35f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(
                        onClick = onMoveDown,
                        enabled = canMoveDown,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = RavenIcons.Outlined.KeyboardArrowDown,
                            contentDescription = "下移",
                            tint = if (canMoveDown) colors.inkSecondary else colors.inkTertiary.copy(alpha = 0.35f),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                IconButton(
                    onClick = onMenuClick,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = RavenIcons.Outlined.MoreVert,
                        contentDescription = "更多操作",
                        tint = colors.inkSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        },
        modifier = modifier,
    )
}

