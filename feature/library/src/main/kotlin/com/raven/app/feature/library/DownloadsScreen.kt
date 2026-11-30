package com.raven.app.feature.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items as staggeredItems
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenCheckbox
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenExpandableSearchTopBar
import com.raven.app.core.designsystem.component.RavenFloatingToolbar
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.RavenToolbarAction
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenSegmentedTabs
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.media.download.BatchEnqueueProgress
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf
import kotlin.math.roundToInt

/**
 * Unified Downloads Center (`DownloadsScreen`) managing Video (Media3) & Gallery/Comic downloads.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadsScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    siteId: SiteId? = null,
    embedded: Boolean = false,
    collectionLayout: LibraryCollectionLayout = defaultCollectionLayout(),
    viewModel: DownloadsViewModel = koinViewModel(
        key = "downloads_${siteId?.value.orEmpty()}",
        parameters = { parametersOf(DownloadsParams(siteId)) },
    ),
    onScrollFractionChange: ((Float) -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalRavenColors.current

    var activeMenuTarget by remember { mutableStateOf<DownloadItem?>(null) }
    var groupEditTarget by remember { mutableStateOf<DownloadItem?>(null) }
    var deleteConfirmTarget by remember { mutableStateOf<DownloadItem?>(null) }
    var showCleanCompletedConfirm by rememberSaveable { mutableStateOf(false) }
    var includePinnedInClean by rememberSaveable { mutableStateOf(false) }
    var showBatchGroupSheet by rememberSaveable { mutableStateOf(false) }
    var showBatchDeleteConfirm by rememberSaveable { mutableStateOf(false) }
    var includePinnedInBatchDelete by rememberSaveable { mutableStateOf(false) }
    var showLayoutSheet by rememberSaveable { mutableStateOf(false) }
    var showGroupManager by rememberSaveable { mutableStateOf(false) }
    var showGroupCreator by rememberSaveable { mutableStateOf(false) }
    var renameGroupTarget by remember { mutableStateOf<DownloadGroupSummary?>(null) }
    var clearGroupTarget by remember { mutableStateOf<DownloadGroupSummary?>(null) }
    var standaloneLayout by rememberSaveable(collectionLayout) { mutableStateOf(collectionLayout) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    val effectiveSearchExpanded = searchExpanded || uiState.searchQuery.isNotEmpty()
    val activeLayout = if (embedded) collectionLayout else standaloneLayout

    val listState = rememberLazyListState()
    val gridState = rememberLazyStaggeredGridState()
    val listScrollFraction by rememberRavenTopBarScrollFraction(listState)
    val gridScrollFraction by rememberRavenTopBarScrollFraction(gridState)
    val scrollFraction = if (activeLayout == LibraryCollectionLayout.WATERFALL) {
        gridScrollFraction
    } else {
        listScrollFraction
    }
    LaunchedEffect(embedded, scrollFraction, onScrollFractionChange) {
        if (embedded) {
            onScrollFractionChange?.invoke(scrollFraction)
        }
    }

    val density = LocalDensity.current
    var topBarHeightPx by remember { mutableIntStateOf(0) }
    val fallbackTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 68.dp
    val contentTopPadding = if (embedded) {
        4.dp
    } else if (topBarHeightPx > 0) {
        with(density) { topBarHeightPx.toDp() } + 8.dp
    } else {
        fallbackTopPadding
    }
    val topBarFrostedFraction = if (effectiveSearchExpanded) maxOf(scrollFraction, 1f) else scrollFraction

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("downloads_screen"),
    ) {
        if (activeLayout == LibraryCollectionLayout.WATERFALL) {
            DownloadsWaterfallContent(
                uiState = uiState,
                viewModel = viewModel,
                navigator = navigator,
                gridState = gridState,
                contentTopPadding = contentTopPadding,
                showInlineSearch = embedded,
                searchExpanded = effectiveSearchExpanded,
                onSearchExpandedChange = { searchExpanded = it },
                onMenuTarget = { activeMenuTarget = it },
                onOpenLayoutSheet = { showLayoutSheet = true },
                onOpenGroupManager = { showGroupManager = true },
                onCleanCompleted = {
                    includePinnedInClean = false
                    showCleanCompletedConfirm = true
                },
            )
        } else {
            DownloadsListContent(
                uiState = uiState,
                viewModel = viewModel,
                navigator = navigator,
                listState = listState,
                contentTopPadding = contentTopPadding,
                showInlineSearch = embedded,
                searchExpanded = effectiveSearchExpanded,
                onSearchExpandedChange = { searchExpanded = it },
                onMenuTarget = { activeMenuTarget = it },
                onOpenLayoutSheet = { showLayoutSheet = true },
                onOpenGroupManager = { showGroupManager = true },
                onCleanCompleted = {
                    includePinnedInClean = false
                    showCleanCompletedConfirm = true
                },
            )
        }

        if (!embedded) {
            RavenExpandableSearchTopBar(
                title = "离线下载",
                subtitle = "已完成 ${uiState.completedCount} 项 · ${RavenFormatters.formatByteSize(uiState.totalCompletedBytes)}",
                searchQuery = uiState.searchQuery,
                onSearchQueryChange = viewModel::updateSearchQuery,
                searchExpanded = effectiveSearchExpanded,
                onSearchExpandedChange = { searchExpanded = it },
                searchPlaceholder = "搜索标题、标签、站点或分组…",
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
                    LibraryCollectionLayoutButton(
                        layout = activeLayout,
                        onToggle = { standaloneLayout = activeLayout.toggled() },
                    )
                    if (uiState.items.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                if (uiState.selectionMode) {
                                    viewModel.clearSelection()
                                } else {
                                    viewModel.selectAllVisible()
                                }
                            },
                            modifier = Modifier.testTag("downloads_multi_select_button"),
                        ) {
                            Icon(
                                imageVector = RavenIcons.Outlined.Checklist,
                                contentDescription = if (uiState.selectionMode) "退出多选" else "批量整理",
                                tint = if (uiState.selectionMode) colors.crimson else colors.inkPrimary,
                            )
                        }
                    }
                    IconButton(
                        onClick = viewModel::syncFromDisk,
                        enabled = !uiState.isSyncingDisk,
                        modifier = Modifier.testTag("downloads_sync_disk_button"),
                    ) {
                        if (uiState.isSyncingDisk) {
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
                },
                searchButtonTestTag = "downloads_search_button",
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .onSizeChanged { topBarHeightPx = it.height },
            )
        }

        if (uiState.selectionMode) {
            val selectedItems = remember(uiState.items, uiState.selectedIds) {
                uiState.items.filter { it.id in uiState.selectedIds }
            }
            val allSelectedPinned = selectedItems.isNotEmpty() && selectedItems.all { it.pinnedKeep }
            RavenFloatingToolbar(
                selectedCount = uiState.selectedIds.size,
                onClearSelection = viewModel::clearSelection,
                actions = listOf(
                    RavenToolbarAction(
                        id = "select_all",
                        label = "全选",
                        icon = RavenIcons.Outlined.SelectAll,
                        enabled = uiState.items.isNotEmpty(),
                        onClick = viewModel::selectAllVisible,
                    ),
                    RavenToolbarAction(
                        id = "group",
                        label = "分组",
                        icon = RavenIcons.Outlined.Folder,
                        enabled = uiState.selectedIds.isNotEmpty(),
                        onClick = { showBatchGroupSheet = true },
                    ),
                    RavenToolbarAction(
                        id = "pin",
                        label = if (allSelectedPinned) "取消保留" else "保留",
                        icon = if (allSelectedPinned) RavenIcons.Filled.Lock else RavenIcons.Outlined.Lock,
                        enabled = uiState.selectedIds.isNotEmpty(),
                        onClick = { viewModel.batchSetPinnedKeep(!allSelectedPinned) },
                    ),
                    RavenToolbarAction(
                        id = "delete",
                        label = "删除",
                        icon = RavenIcons.Outlined.DeleteOutline,
                        destructive = true,
                        enabled = uiState.selectedIds.isNotEmpty(),
                        onClick = {
                            includePinnedInBatchDelete = false
                            showBatchDeleteConfirm = true
                        },
                    ),
                ),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 16.dp)
                    .testTag("downloads_floating_toolbar"),
            )
        }
    }

    if (showLayoutSheet) {
        DownloadLayoutSheet(
            selectedSort = uiState.sort,
            selectedGroupMode = uiState.groupMode,
            customGroupCount = uiState.groupSummaries.size,
            onSelectSort = viewModel::selectSort,
            onSelectGroupMode = viewModel::selectGroupMode,
            onManageGroups = {
                showLayoutSheet = false
                showGroupManager = true
            },
            onDismiss = { showLayoutSheet = false },
        )
    }

    if (showGroupManager) {
        DownloadGroupManagerSheet(
            groups = uiState.groupSummaries,
            onCreate = {
                showGroupManager = false
                showGroupCreator = true
            },
            onRename = {
                showGroupManager = false
                renameGroupTarget = it
            },
            onClear = {
                showGroupManager = false
                clearGroupTarget = it
            },
            onDismiss = { showGroupManager = false },
        )
    }

    if (showGroupCreator) {
        DownloadGroupCreateSheet(
            items = uiState.allItems,
            siteLabels = uiState.siteLabels,
            onSave = viewModel::createGroup,
            onDismiss = { showGroupCreator = false },
        )
    }

    renameGroupTarget?.let { group ->
        DownloadGroupRenameSheet(
            group = group,
            onSave = { viewModel.renameGroup(group.name, it) },
            onDismiss = { renameGroupTarget = null },
        )
    }

    clearGroupTarget?.let { group ->
        LibraryConfirmBottomSheet(
            title = "移除分组「${group.name}」？",
            message = "${group.itemCount} 个下载项将变为未分组，已有下载记录和缓存文件都会保留。",
            confirmLabel = "移除分组",
            destructive = false,
            onConfirm = { viewModel.clearGroup(group.name) },
            onDismiss = { clearGroupTarget = null },
        )
    }

    // Per-Item Action Bottom Sheet
    val liveMenuTarget = activeMenuTarget?.let { target -> uiState.allItems.firstOrNull { it.id == target.id } }
    liveMenuTarget?.let { item ->
        val canReorder = if (item.kind == DownloadKind.VIDEO) {
            item.status == DownloadStatus.QUEUED
        } else {
            item.status.isInProgressBucket()
        }
        DownloadItemActionSheet(
            item = item,
            siteLabel = uiState.siteLabels[item.siteId] ?: item.siteId.value,
            onOpenOffline = if (item.status == DownloadStatus.COMPLETED) {
                { openDownloadedItem(navigator, item) }
            } else {
                null
            },
            onPause = if (item.status.isActiveTransfer()) {
                { viewModel.pause(item.id) }
            } else {
                null
            },
            onResume = if (item.status == DownloadStatus.PAUSED) {
                { viewModel.resume(item.id) }
            } else {
                null
            },
            onRetry = if (item.status.needsAttention()) {
                { viewModel.retry(item.id) }
            } else {
                null
            },
            onPrioritize = if (canReorder) {
                { viewModel.prioritize(item.id) }
            } else {
                null
            },
            onMoveUp = if (canReorder) {
                { viewModel.movePriority(item.id, +1) }
            } else {
                null
            },
            onMoveDown = if (canReorder) {
                { viewModel.movePriority(item.id, -1) }
            } else {
                null
            },
            onEditGroup = { groupEditTarget = item },
            onInspectIntegrity = if (item.kind != DownloadKind.VIDEO) {
                { viewModel.inspectIntegrity(item) }
            } else {
                null
            },
            onDelete = { deleteConfirmTarget = item },
            onTogglePinnedKeep = { viewModel.togglePinnedKeep(item) },
            onCancelQueued = if (item.status.isInProgressBucket()) {
                { viewModel.cancelQueued(item) }
            } else {
                null
            },
            onDismiss = { activeMenuTarget = null },
        )
    }

    if (showBatchGroupSheet) {
        DownloadBatchGroupEditorSheet(
            selectedCount = uiState.selectedIds.size,
            existingGroups = uiState.availableGroups,
            onSave = viewModel::batchSetGroup,
            onDismiss = { showBatchGroupSheet = false },
        )
    }

    if (showBatchDeleteConfirm) {
        val selected = uiState.items.filter { it.id in uiState.selectedIds }
        val pinnedCount = selected.count { it.pinnedKeep }
        val deletableCount = if (includePinnedInBatchDelete) selected.size else (selected.size - pinnedCount)
        RavenConfirmDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = "删除选中的下载？",
            message = buildString {
                if (pinnedCount > 0 && !includePinnedInBatchDelete) {
                    append("将删除 $deletableCount 项下载及本地缓存文件，已跳过 $pinnedCount 项标记保留的下载。")
                } else {
                    append("将删除 $deletableCount 项下载记录及其对应的本地缓存文件。")
                }
            },
            confirmLabel = "确认删除 ($deletableCount)",
            destructive = true,
            confirmEnabled = deletableCount > 0,
            onConfirm = {
                showBatchDeleteConfirm = false
                viewModel.batchDeleteSelected(includePinned = includePinnedInBatchDelete)
            },
            extraContent = if (pinnedCount > 0) {
                {
                    IncludePinnedToggleRow(
                        checked = includePinnedInBatchDelete,
                        pinnedCount = pinnedCount,
                        onToggle = { includePinnedInBatchDelete = !includePinnedInBatchDelete },
                    )
                }
            } else {
                null
            },
        )
    }

    // Group Assignment Sheet
    groupEditTarget?.let { item ->
        DownloadGroupEditorSheet(
            item = item,
            existingGroups = uiState.availableGroups,
            onSave = { group -> viewModel.setGroup(item.id, group) },
            onDismiss = { groupEditTarget = null },
        )
    }

    // Integrity Audit & Repair Sheet
    uiState.integrityState?.let { state ->
        GalleryIntegrityAuditSheet(
            state = state,
            onRepair = { viewModel.repairGallery(state.item) },
            onDismiss = viewModel::dismissIntegritySheet,
        )
    }

    // Delete Confirmation Sheet
    deleteConfirmTarget?.let { item ->
        RavenConfirmDialog(
            onDismissRequest = { deleteConfirmTarget = null },
            title = "删除下载「${item.title}」？",
            message = if (item.pinnedKeep) {
                "该下载已标记为「保留」。确认后将移除下载记录并清理对应的本地缓存文件。"
            } else {
                "将移除下载记录并清理对应的本地缓存文件。"
            },
            confirmLabel = "确认删除",
            destructive = true,
            onConfirm = {
                deleteConfirmTarget = null
                viewModel.delete(item)
            },
        )
    }

    // Clean Completed Confirmation
    if (showCleanCompletedConfirm) {
        val scopeName = uiState.siteFilter?.let { uiState.siteLabels[it] ?: it.value }
        val targetCount = if (includePinnedInClean) uiState.completedCount else uiState.cleanableCompletedCount
        val targetBytes = if (includePinnedInClean) uiState.totalCompletedBytes else uiState.cleanableCompletedBytes
        RavenConfirmDialog(
            onDismissRequest = { showCleanCompletedConfirm = false },
            title = if (targetCount > 0) "清理 $targetCount 个已完成下载？" else "已标记保留全部已完成下载",
            message = buildString {
                if (targetCount > 0) {
                    append("将删除")
                    append(scopeName?.let { "「$it」" } ?: "全部站点")
                    append("的 $targetCount 个已完成下载记录及其本地缓存文件，预计释放 ")
                    append(RavenFormatters.formatByteSize(targetBytes))
                    append("。")
                }
                if (uiState.pinnedCompletedCount > 0 && !includePinnedInClean) {
                    append("已跳过 ${uiState.pinnedCompletedCount} 项标记保留的下载。")
                }
                append("进行中、已暂停与需处理的任务不受影响。")
            },
            confirmLabel = if (targetCount > 0) "清理已完成 ($targetCount)" else "无可清理项",
            destructive = true,
            confirmEnabled = targetCount > 0,
            onConfirm = {
                showCleanCompletedConfirm = false
                viewModel.deleteCompletedDownloads(includePinned = includePinnedInClean)
            },
            extraContent = if (uiState.pinnedCompletedCount > 0) {
                {
                    IncludePinnedToggleRow(
                        checked = includePinnedInClean,
                        pinnedCount = uiState.pinnedCompletedCount,
                        onToggle = { includePinnedInClean = !includePinnedInClean },
                    )
                }
            } else {
                null
            },
        )
    }
}

@Composable
private fun IncludePinnedToggleRow(
    checked: Boolean,
    pinnedCount: Int,
    onToggle: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RavenShapes.ControlShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
            .clickable(role = Role.Checkbox, onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenCheckbox(
            checked = checked,
            onCheckedChange = null,
        )
        Text(
            text = "同时清理已标记保留的下载（$pinnedCount 项）",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DownloadsListContent(
    uiState: DownloadsUiState,
    viewModel: DownloadsViewModel,
    navigator: LibraryNavigator,
    listState: LazyListState,
    contentTopPadding: Dp,
    showInlineSearch: Boolean,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    onMenuTarget: (DownloadItem) -> Unit,
    onOpenLayoutSheet: () -> Unit,
    onOpenGroupManager: () -> Unit,
    onCleanCompleted: () -> Unit,
) {
    val orderedItemIds = remember(uiState.sections) {
        uiState.sections
            .filterNot { it.isCollapsed }
            .flatMap { it.items }
            .map { it.id }
            .distinct()
    }
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .libraryListDragSelect(
                    listState = listState,
                    orderedKeys = orderedItemIds,
                    keyResolver = { key ->
                        val str = key as? String ?: return@libraryListDragSelect null
                        if (str.startsWith("dl_item:")) str.substringAfterLast(':') else null
                    },
                    onSelectKeys = viewModel::selectRange,
                ),
            contentPadding = PaddingValues(top = contentTopPadding, bottom = if (uiState.selectionMode) 96.dp else 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
        if (!uiState.networkPolicy.isConnected) {
            item(key = "dl_net_offline") {
                DownloadsNetworkPolicyBanners(uiState)
            }
        } else if (uiState.networkPolicy.unmeteredOnly && uiState.networkPolicy.isMetered) {
            item(key = "dl_net_metered") {
                DownloadsNetworkPolicyBanners(uiState)
            }
        }

        if (uiState.showBatchBanner) {
            item(key = "dl_batch_banner") {
                DownloadsBatchProgressBanner(
                    progress = uiState.batchProgress,
                    onCancel = viewModel::cancelBatchEnqueue,
                    onDismiss = viewModel::dismissBatchErrors,
                )
            }
        }

        if (!uiState.message.isNullOrBlank()) {
            item(key = "dl_msg") {
                DownloadsMessageBanner(
                    message = uiState.message,
                    onDismiss = viewModel::clearMessage,
                )
            }
        }

        item(key = "dl_search_and_view") {
            DownloadsSearchAndPresentationRow(
                uiState = uiState,
                onQueryChange = viewModel::updateSearchQuery,
                onToggleFilters = viewModel::toggleFiltersExpanded,
                onOpenLayoutSheet = onOpenLayoutSheet,
                showInlineSearch = showInlineSearch,
                searchExpanded = searchExpanded,
                onSearchExpandedChange = onSearchExpandedChange,
            )
        }

        item(key = "dl_status_tabs") {
            DownloadsStatusFilterTabs(
                uiState = uiState,
                onSelectTab = viewModel::selectTab,
                modifier = Modifier.testTag("downloads_status_tabs"),
            )
        }

        if (uiState.hasBatchControls()) {
            item(key = "dl_batch_controls") {
                DownloadsBatchControls(
                    uiState = uiState,
                    onPauseAll = viewModel::pauseAll,
                    onResumeAll = viewModel::resumeAll,
                    onRetryAll = viewModel::retryAllFailed,
                    onCleanCompleted = onCleanCompleted,
                )
            }
        }

        item(key = "dl_collapsible_filters") {
            DownloadsExtraFiltersPanel(
                uiState = uiState,
                viewModel = viewModel,
                onOpenGroupManager = onOpenGroupManager,
            )
        }

        if (uiState.items.isEmpty()) {
            item(key = "dl_empty") {
                DownloadsEmptyState(
                    uiState = uiState,
                    onSearch = navigator::openSearch,
                    onResetFilters = viewModel::resetExtraFilters,
                )
            }
        } else {
            uiState.sections.forEach { section ->
                if (uiState.groupMode != DownloadGroupMode.NONE) {
                    item(key = "dl_section_header_${section.key}") {
                        DownloadSectionHeader(
                            section = section,
                            onToggle = { viewModel.toggleSection(section.key) },
                        )
                    }
                }
                if (!section.isCollapsed) {
                    items(
                        items = section.items,
                        key = { "dl_item:${section.key}:${it.id}" },
                    ) { item ->
                        DownloadItemCard(
                            item = item,
                            siteLabel = uiState.siteLabels[item.siteId] ?: item.siteId.value,
                            selectionMode = uiState.selectionMode,
                            selected = item.id in uiState.selectedIds,
                            onPrimaryClick = {
                                if (uiState.selectionMode) {
                                    viewModel.toggleSelection(item.id)
                                } else {
                                    handleDownloadPrimaryAction(navigator, viewModel, item)
                                }
                            },
                            onLongClick = { viewModel.enterSelection(item.id) },
                            onMenuClick = { onMenuTarget(item) },
                            modifier = Modifier
                                .animateItem()
                                .padding(horizontal = 16.dp),
                        )
                    }
                }
            }
        }
        }
        RavenScrollToTopButton(
            listState = listState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 22.dp),
        )
    }
}

@Composable
private fun DownloadsWaterfallContent(
    uiState: DownloadsUiState,
    viewModel: DownloadsViewModel,
    navigator: LibraryNavigator,
    gridState: LazyStaggeredGridState,
    contentTopPadding: Dp,
    showInlineSearch: Boolean,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    onMenuTarget: (DownloadItem) -> Unit,
    onOpenLayoutSheet: () -> Unit,
    onOpenGroupManager: () -> Unit,
    onCleanCompleted: () -> Unit,
) {
    val orderedItemIds = remember(uiState.sections) {
        uiState.sections
            .filterNot { it.isCollapsed }
            .flatMap { it.items }
            .map { it.id }
            .distinct()
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val columns = computeCollectionWaterfallColumns(maxWidth.value.toInt())

        LazyVerticalStaggeredGrid(
            state = gridState,
            columns = StaggeredGridCells.Fixed(columns),
            modifier = Modifier
                .fillMaxSize()
                .libraryStaggeredDragSelect(
                    staggeredGridState = gridState,
                    orderedKeys = orderedItemIds,
                    keyResolver = { key ->
                        val str = key as? String ?: return@libraryStaggeredDragSelect null
                        if (str.startsWith("dl_item:")) str.substringAfterLast(':') else null
                    },
                    onSelectKeys = viewModel::selectRange,
                )
                .testTag("downloads_waterfall_grid"),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = contentTopPadding,
                bottom = if (uiState.selectionMode) 96.dp else 28.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalItemSpacing = 10.dp,
        ) {
            if (!uiState.networkPolicy.isConnected) {
                item(key = "dl_net_offline", span = StaggeredGridItemSpan.FullLine) {
                    DownloadsNetworkPolicyBanners(uiState, horizontalPadding = 0.dp)
                }
            } else if (uiState.networkPolicy.unmeteredOnly && uiState.networkPolicy.isMetered) {
                item(key = "dl_net_metered", span = StaggeredGridItemSpan.FullLine) {
                    DownloadsNetworkPolicyBanners(uiState, horizontalPadding = 0.dp)
                }
            }

            if (uiState.showBatchBanner) {
                item(key = "dl_batch_banner", span = StaggeredGridItemSpan.FullLine) {
                    DownloadsBatchProgressBanner(
                        progress = uiState.batchProgress,
                        onCancel = viewModel::cancelBatchEnqueue,
                        onDismiss = viewModel::dismissBatchErrors,
                        horizontalPadding = 0.dp,
                    )
                }
            }

            if (!uiState.message.isNullOrBlank()) {
                item(key = "dl_msg", span = StaggeredGridItemSpan.FullLine) {
                    DownloadsMessageBanner(
                        message = uiState.message,
                        onDismiss = viewModel::clearMessage,
                        horizontalPadding = 0.dp,
                    )
                }
            }

            item(key = "dl_search_and_view", span = StaggeredGridItemSpan.FullLine) {
                DownloadsSearchAndPresentationRow(
                    uiState = uiState,
                    onQueryChange = viewModel::updateSearchQuery,
                    onToggleFilters = viewModel::toggleFiltersExpanded,
                    onOpenLayoutSheet = onOpenLayoutSheet,
                    horizontalPadding = 0.dp,
                    showInlineSearch = showInlineSearch,
                    searchExpanded = searchExpanded,
                    onSearchExpandedChange = onSearchExpandedChange,
                )
            }

            item(key = "dl_status_tabs", span = StaggeredGridItemSpan.FullLine) {
                DownloadsStatusFilterTabs(
                    uiState = uiState,
                    onSelectTab = viewModel::selectTab,
                    modifier = Modifier.testTag("downloads_status_tabs"),
                    horizontalPadding = 0.dp,
                )
            }

            if (uiState.hasBatchControls()) {
                item(key = "dl_batch_controls", span = StaggeredGridItemSpan.FullLine) {
                    DownloadsBatchControls(
                        uiState = uiState,
                        onPauseAll = viewModel::pauseAll,
                        onResumeAll = viewModel::resumeAll,
                        onRetryAll = viewModel::retryAllFailed,
                        onCleanCompleted = onCleanCompleted,
                        horizontalPadding = 0.dp,
                    )
                }
            }

            item(key = "dl_collapsible_filters", span = StaggeredGridItemSpan.FullLine) {
                DownloadsExtraFiltersPanel(
                    uiState = uiState,
                    viewModel = viewModel,
                    onOpenGroupManager = onOpenGroupManager,
                    horizontalPadding = 0.dp,
                )
            }

            if (uiState.items.isEmpty()) {
                item(key = "dl_empty", span = StaggeredGridItemSpan.FullLine) {
                    DownloadsEmptyState(
                        uiState = uiState,
                        onSearch = navigator::openSearch,
                        onResetFilters = viewModel::resetExtraFilters,
                    )
                }
            } else {
                uiState.sections.forEach { section ->
                    if (uiState.groupMode != DownloadGroupMode.NONE) {
                        item(key = "dl_section_header_${section.key}", span = StaggeredGridItemSpan.FullLine) {
                            DownloadSectionHeader(
                                section = section,
                                onToggle = { viewModel.toggleSection(section.key) },
                                horizontalPadding = 0.dp,
                            )
                        }
                    }
                    if (!section.isCollapsed) {
                        staggeredItems(
                            items = section.items,
                            key = { "dl_item:${section.key}:${it.id}" },
                        ) { item ->
                            DownloadPosterCard(
                                item = item,
                                siteLabel = uiState.siteLabels[item.siteId] ?: item.siteId.value,
                                selectionMode = uiState.selectionMode,
                                selected = item.id in uiState.selectedIds,
                                onPrimaryClick = {
                                    if (uiState.selectionMode) {
                                        viewModel.toggleSelection(item.id)
                                    } else {
                                        handleDownloadPrimaryAction(navigator, viewModel, item)
                                    }
                                },
                                onLongClick = { viewModel.enterSelection(item.id) },
                                onMenuClick = { onMenuTarget(item) },
                            )
                        }
                    }
                }
            }
        }
        RavenScrollToTopButton(
            staggeredGridState = gridState,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 22.dp),
        )
    }
}


internal fun computeCollectionWaterfallColumns(widthDp: Int): Int = when {
    widthDp >= 840 -> 4
    widthDp >= 600 -> 3
    else -> 2
}

internal fun defaultCollectionLayout(): LibraryCollectionLayout = LibraryCollectionLayout.WATERFALL

