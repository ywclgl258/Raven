package com.raven.app.feature.library

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenRadioButton
import com.raven.app.core.designsystem.icon.RavenIcons

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfSortBottomSheet(
    availableSorts: List<ShelfViewSort>,
    selectedSort: ShelfViewSort,
    isSmartShelf: Boolean,
    onSelectSort: (ShelfViewSort) -> Unit,
    onDismiss: () -> Unit,
) {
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
                        RavenRadioButton(
                            selected = sort == selectedSort,
                            onClick = null,
                        )
                    },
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
                icon = RavenIcons.Outlined.PlayArrow,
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
                    icon = RavenIcons.Outlined.OfflinePin,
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
                    icon = if (entry.completed) RavenIcons.Filled.CheckCircle else RavenIcons.Outlined.CheckCircle,
                    onClick = {
                        onToggleCompleted()
                        onDismiss()
                    },
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "从此片单移出",
                    icon = RavenIcons.Outlined.DeleteOutline,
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
