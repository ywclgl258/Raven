package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.Shelf

@Composable
internal fun ShelfCover(
    summary: ShelfWithSummary,
    shelf: Shelf,
    isWatchLater: Boolean,
) {
    val colors = LocalRavenColors.current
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
                imageVector = RavenIcons.Outlined.BookmarkBorder,
                contentDescription = null,
                tint = if (isWatchLater) colors.crimson else colors.inkSecondary,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

@Composable
internal fun RowScope.ShelfDescription(
    summary: ShelfWithSummary,
    shelf: Shelf,
    isWatchLater: Boolean,
) {
    val colors = LocalRavenColors.current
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
                    icon = RavenIcons.Filled.PushPin,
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
}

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
        ShelfCover(summary, shelf, isWatchLater)

        ShelfDescription(summary, shelf, isWatchLater)

        ShelfMenu(onEditClick, onTogglePinClick, onDeleteClick, shelf)
    }
}
