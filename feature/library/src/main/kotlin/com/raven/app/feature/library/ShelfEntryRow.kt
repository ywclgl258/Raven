package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactMediaRow
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
internal fun ShelfMoveButtons(
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    val colors = LocalRavenColors.current
    if (canMoveUp || canMoveDown) {
        RavenIconButton(
            onClick = onMoveUp,
            enabled = canMoveUp,
            modifier = Modifier.size(48.dp),
            contentDescription = "上移",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.KeyboardArrowUp,
                contentDescription = null,
                tint = if (canMoveUp) colors.inkSecondary else colors.inkTertiary.copy(alpha = 0.35f),
                modifier = Modifier.size(20.dp),
            )
        }
        RavenIconButton(
            onClick = onMoveDown,
            enabled = canMoveDown,
            modifier = Modifier.size(48.dp),
            contentDescription = "下移",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = if (canMoveDown) colors.inkSecondary else colors.inkTertiary.copy(alpha = 0.35f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
internal fun ShelfEntryRow(
    entry: ShelfEntryUi,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onClick: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier,
    reorderMode: Boolean = false,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onLongClick: () -> Unit = onMenuClick,
) {
    val colors = LocalRavenColors.current

    RavenCompactMediaRow(
        item = entry.mediaItem,
        onClick = onClick,
        onLongClick = onLongClick,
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
            if (selectionMode) {
                SelectCheckBadge(selected = selected)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (reorderMode) {
                        ShelfMoveButtons(canMoveUp, canMoveDown, onMoveUp, onMoveDown)
                    }
                    RavenIconButton(
                        onClick = onMenuClick,
                        modifier = Modifier.size(48.dp),
                        contentDescription = "更多操作",
                    ) {
                        Icon(
                            imageVector = RavenIcons.Outlined.MoreVert,
                            contentDescription = null,
                            tint = colors.inkSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        },
        modifier = modifier,
    )
}
