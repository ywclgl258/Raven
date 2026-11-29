package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.OfflinePin
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenDangerButton
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.Shelf

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfSortBottomSheet(
    availableSorts: List<ShelfViewSort>,
    selectedSort: ShelfViewSort,
    isSmartShelf: Boolean,
    onSelectSort: (ShelfViewSort) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "视图排序",
        subtitle = if (isSmartShelf) "选择智能片单的展示顺序" else "仅改变当前视图顺序，不会覆盖片单的手动排序",
        modifier = Modifier.testTag("shelf_sort_sheet"),
    ) {
        RavenGroupedSection {
            availableSorts.forEachIndexed { index, sort ->
                if (index > 0) RavenGroupedDivider()
                RavenGroupedRow(
                    title = sort.label,
                    onClick = { onSelectSort(sort) },
                    trailingContent = {
                        if (sort == selectedSort) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "当前选中",
                                tint = colors.crimson,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                )
            }
        }
    }
}

/**
 * Single-screen Offline Preparation `RavenBottomSheet` showing ready/queued/missing summary
 * and one-tap batch download via `DownloadCoordinator.enqueueBatch`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfOfflinePreparationSheet(
    summary: OfflinePreparationSummary,
    batchProgress: com.raven.app.core.media.download.BatchEnqueueProgress,
    onEnqueueMissing: () -> Unit,
    onCancelBatch: () -> Unit,
    onOpenDownloads: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "离线准备",
        subtitle = "统计当前筛选结果的离线就绪情况，支持一键批量缓存",
        modifier = Modifier.testTag("shelf_offline_prep_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            RavenGroupedSection(title = "离线状态总览") {
                RavenGroupedRow(
                    title = "已就绪（可离线打开）",
                    value = "${summary.readyItems.size} 项",
                    icon = Icons.Outlined.CloudDone,
                    iconTint = colors.success,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "下载队列中",
                    value = "${summary.queuedItems.size} 项",
                    icon = Icons.Outlined.CloudDownload,
                    iconTint = colors.warning,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "尚未缓存",
                    value = "${summary.missingItems.size} 项",
                    icon = Icons.Outlined.RadioButtonUnchecked,
                    iconTint = colors.inkSecondary,
                )
            }

            if (batchProgress.isRunning || batchProgress.processed > 0) {
                RavenGroupedSection(title = "批量加入进度") {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val fraction = if (batchProgress.total > 0) {
                            (batchProgress.processed.toFloat() / batchProgress.total.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        LinearProgressIndicator(
                            progress = { fraction },
                            color = colors.crimson,
                            trackColor = colors.surface3,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = "已处理 ${batchProgress.processed} / ${batchProgress.total} · 成功加入 ${batchProgress.added} 项",
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = colors.inkSecondary,
                        )
                        if (batchProgress.errors.isNotEmpty()) {
                            Text(
                                text = batchProgress.errors.take(3).joinToString("\n"),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.error,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (batchProgress.isRunning) {
                    RavenDangerButton(
                        text = "取消批量加入",
                        onClick = onCancelBatch,
                        modifier = Modifier.weight(1f),
                        outlined = true,
                        maxLines = 2,
                    )
                } else {
                    RavenSecondaryButton(
                        text = "查看下载与收藏",
                        onClick = onOpenDownloads,
                        modifier = Modifier.weight(1f),
                        variant = RavenSecondaryButtonVariant.Surface1,
                        maxLines = 2,
                    )
                }

                RavenPrimaryButton(
                    text = if (summary.missingItems.isEmpty()) "全部已覆盖" else "下载缺失 (${summary.missingItems.size})",
                    onClick = onEnqueueMissing,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("shelf_offline_enqueue_button"),
                    enabled = summary.missingItems.isNotEmpty() && !batchProgress.isRunning,
                    variant = RavenPrimaryButtonVariant.Cta,
                    maxLines = 2,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfEntryActionSheet(
    entry: ShelfEntryUi,
    isCustomShelf: Boolean,
    onOpenOnline: () -> Unit,
    onOpenOffline: (() -> Unit)?,
    onToggleCompleted: () -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = entry.title,
        subtitle = "${entry.siteLabel} · ${entry.kind.displayLabel()}",
    ) {
        RavenGroupedSection {
            RavenGroupedRow(
                title = if (entry.kind.isVideo) "立即播放" else "打开阅读",
                icon = Icons.Outlined.PlayArrow,
                showChevron = true,
                onClick = {
                    onDismiss()
                    onOpenOnline()
                },
            )
            if (onOpenOffline != null) {
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "离线打开",
                    icon = Icons.Outlined.OfflinePin,
                    showChevron = true,
                    onClick = {
                        onDismiss()
                        onOpenOffline()
                    },
                )
            }
            if (isCustomShelf) {
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = if (entry.completed) "标记为未完成" else "标记为已完成",
                    icon = Icons.Outlined.CheckCircle,
                    onClick = {
                        onToggleCompleted()
                        onDismiss()
                    },
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "从此片单移出",
                    icon = Icons.Outlined.DeleteOutline,
                    destructive = true,
                    onClick = {
                        onRemove()
                        onDismiss()
                    },
                )
            }
        }
    }
}

/**
 * Single-screen Shelf Metadata Edit Sheet with custom cover selection.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfMetadataEditBottomSheet(
    shelf: Shelf,
    entries: List<ShelfEntryUi>,
    onSave: (name: String, note: String, isPinned: Boolean, coverKey: String?, clearCover: Boolean) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val isSystem = shelf.isSystem || shelf.id == Shelf.WATCH_LATER_ID
    var name by rememberSaveable(shelf.id) { mutableStateOf(shelf.name) }
    var note by rememberSaveable(shelf.id) { mutableStateOf(shelf.note) }
    var isPinned by rememberSaveable(shelf.id) { mutableStateOf(shelf.isPinned) }
    var selectedCoverKey by rememberSaveable(shelf.id) { mutableStateOf(shelf.coverCompositeKey) }

    val coverCandidates = remember(entries) {
        entries.filter { it.coverUrl.isNotBlank() }
    }
    val canSave = name.trim().isNotEmpty()

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "编辑片单设置",
        subtitle = if (isSystem) "内置稍后看支持备注、置顶与自定义封面" else "自定义名称、备注、置顶与封面",
        modifier = Modifier.testTag("shelf_metadata_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            RavenGroupedSection(title = "基本信息") {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LibraryTextInputField(
                        value = name,
                        onValueChange = { if (!isSystem) name = it.take(ShelfRepository.MAX_SHELF_NAME_LENGTH) },
                        label = "片单名称",
                        placeholder = "输入片单名称",
                        enabled = !isSystem,
                    )
                    LibraryTextInputField(
                        value = note,
                        onValueChange = { note = it.take(ShelfRepository.MAX_SHELF_NOTE_LENGTH) },
                        label = "备注说明",
                        placeholder = "可选备注…",
                        singleLine = false,
                        minLines = 2,
                        maxLines = 4,
                    )
                }
                RavenGroupedDivider()
                RavenGroupedSwitchRow(
                    title = "置顶片单",
                    icon = Icons.Outlined.PushPin,
                    checked = isPinned,
                    onCheckedChange = { isPinned = it },
                )
            }

            if (coverCandidates.isNotEmpty()) {
                ShelfCoverPicker(
                    candidates = coverCandidates,
                    selectedCoverKey = selectedCoverKey,
                    onSelect = { selectedCoverKey = it },
                )
            }

            if (onDelete != null) {
                RavenGroupedSection {
                    RavenGroupedRow(
                        title = "删除片单",
                        icon = Icons.Outlined.DeleteOutline,
                        destructive = true,
                        onClick = onDelete,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RavenSecondaryButton(
                    text = "取消",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    variant = RavenSecondaryButtonVariant.Surface1,
                    maxLines = 2,
                )

                RavenPrimaryButton(
                    text = "保存",
                    onClick = {
                        if (canSave) {
                            onSave(
                                name.trim(),
                                note.trim(),
                                isPinned,
                                selectedCoverKey,
                                selectedCoverKey == null,
                            )
                            onDismiss()
                        }
                    },
                    modifier = Modifier.weight(1f),
                    enabled = canSave,
                    variant = RavenPrimaryButtonVariant.Cta,
                    maxLines = 2,
                )
            }
        }
    }
}

@Composable
private fun ShelfCoverPicker(
    candidates: List<ShelfEntryUi>,
    selectedCoverKey: String?,
    onSelect: (String?) -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenGroupedSection(title = "自定义封面") {
        LazyRow(
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "auto_cover") {
                val selected = selectedCoverKey == null
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(RavenShapes.ControlShape)
                        .background(colors.surface2)
                        .border(
                            width = if (selected) 2.dp else 0.5.dp,
                            color = if (selected) colors.crimson else colors.hairline,
                            shape = RavenShapes.ControlShape,
                        )
                        .clickable(role = Role.Button) { onSelect(null) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "自动",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) colors.crimson else colors.inkSecondary,
                    )
                }
            }
            items(items = candidates, key = { "cover_${it.compositeKey}" }) { entry ->
                val selected = selectedCoverKey == entry.compositeKey
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(RavenShapes.ControlShape)
                        .border(
                            width = if (selected) 2.dp else 0.5.dp,
                            color = if (selected) colors.crimson else colors.hairline,
                            shape = RavenShapes.ControlShape,
                        )
                        .clickable(role = Role.Button) { onSelect(entry.compositeKey) },
                ) {
                    RavenImage(
                        url = entry.coverUrl,
                        siteId = entry.siteId,
                        contentDescription = entry.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}
