package com.raven.app.feature.library


import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.ravenBurstFeedback
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.Shelf

@Composable
internal fun ShelfSummaryCard(
    summary: ShelfWithSummary,
    onClick: () -> Unit,
    onEditClick: () -> Unit,
    onTogglePinClick: () -> Unit,
    onDeleteClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val shelf = summary.shelf
    val isWatchLater = shelf.id == Shelf.WATCH_LATER_ID

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(12.dp)
            .testTag("shelf_card_${shelf.id}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Cover preview box
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RavenShapes.ControlShape)
                .background(colors.surface2)
                .border(0.5.dp, colors.hairline, RavenShapes.ControlShape),
            contentAlignment = Alignment.Center,
        ) {
            val cover = summary.previewCoverUrls.firstOrNull()
            if (!cover.isNullOrBlank()) {
                RavenImage(
                    url = cover,
                    contentDescription = shelf.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.BookmarkBorder,
                    contentDescription = null,
                    tint = if (isWatchLater) colors.crimson else colors.inkSecondary,
                    modifier = Modifier.size(26.dp),
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = shelf.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (shelf.isPinned) {
                    RavenStatusPill(
                        text = "置顶",
                        tone = RavenStatusTone.ACCENT,
                        icon = Icons.Outlined.PushPin,
                    )
                } else if (isWatchLater) {
                    RavenStatusPill(
                        text = "内置",
                        tone = RavenStatusTone.NEUTRAL,
                    )
                }
            }

            if (shelf.note.isNotBlank()) {
                Text(
                    text = shelf.note,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Text(
                text = buildString {
                    append("${summary.itemCount} 项作品")
                    if (summary.completedCount > 0) {
                        append(" · 已完成 ${summary.completedCount}")
                    }
                },
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = colors.inkTertiary,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = onTogglePinClick,
                modifier = Modifier
                    .size(40.dp)
                    .ravenBurstFeedback(trigger = shelf.isPinned, burstColor = colors.crimson),
            ) {
                Icon(
                    imageVector = Icons.Outlined.PushPin,
                    contentDescription = if (shelf.isPinned) "取消置顶" else "置顶",
                    tint = if (shelf.isPinned) colors.crimson else colors.inkTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(
                onClick = onEditClick,
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Edit,
                    contentDescription = "编辑片单",
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (onDeleteClick != null) {
                IconButton(
                    onClick = onDeleteClick,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "删除片单",
                        tint = colors.inkTertiary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun SmartShelfSummaryCard(
    summary: SmartShelfSummary,
    onClick: () -> Unit,
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val smart = summary.smartShelf

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(12.dp)
            .testTag("smart_shelf_card_${smart.id}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RavenShapes.ControlShape)
                .background(colors.crimson.copy(alpha = 0.14f))
                .border(0.5.dp, colors.crimson.copy(alpha = 0.30f), RavenShapes.ControlShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = colors.crimson,
                modifier = Modifier.size(24.dp),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = smart.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (smart.isPinned) {
                    RavenStatusPill(text = "置顶", tone = RavenStatusTone.ACCENT)
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!smart.filterSpec.isEmpty) {
                    val spec = smart.filterSpec
                    RavenStatusPill(text = "组合规则", tone = RavenStatusTone.ACCENT)
                    if (spec.includeTags.isNotEmpty()) {
                        RavenStatusPill(text = "${spec.includeTags.size} 标签", tone = RavenStatusTone.NEUTRAL)
                    }
                    if (spec.siteIds.isNotEmpty()) {
                        RavenStatusPill(text = "${spec.siteIds.size} 站点", tone = RavenStatusTone.NEUTRAL)
                    }
                    if (spec.offlineOnly) {
                        RavenStatusPill(text = "仅离线", tone = RavenStatusTone.NEUTRAL)
                    }
                } else {
                    RavenStatusPill(text = smart.rule.displayLabel(), tone = RavenStatusTone.NEUTRAL)
                    smart.mediaKindFilter?.let { kind ->
                        RavenStatusPill(text = kind.displayLabel(), tone = RavenStatusTone.NEUTRAL)
                    }
                    summary.siteLabel?.let { label ->
                        RavenStatusPill(text = label, tone = RavenStatusTone.NEUTRAL)
                    }
                }
            }

            Text(
                text = "实时匹配 ${summary.matchCount} 项作品",
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = colors.inkTertiary,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onEditClick, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = Icons.Outlined.Edit,
                    contentDescription = "编辑智能片单",
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = onDeleteClick, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "删除智能片单",
                    tint = colors.inkTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
