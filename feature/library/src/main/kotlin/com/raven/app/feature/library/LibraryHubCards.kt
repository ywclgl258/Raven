package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.database.model.ShelfWithSummary
import com.raven.app.core.designsystem.component.RavenCrimsonProgressBar
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.model.Shelf

@Composable
internal fun LibraryShelfCard(
    title: String,
    pinned: Boolean,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier,
    cover: String? = null,
    accentIcon: Boolean = false,
    menu: @Composable () -> Unit,
    details: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val largeText = LocalDensity.current.fontScale >= 1.4f
    Column(
        modifier = modifier
            .fillMaxWidth()
            .ravenCardSurface()
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 12.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ShelfCover(cover, icon, accentIcon, pinned)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!largeText) details()
            }
            menu()
        }
        if (largeText) details()
    }
}

@Composable
private fun ShelfCover(cover: String?, icon: ImageVector, accentIcon: Boolean, pinned: Boolean) {
    val colors = LocalRavenColors.current
    Box {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RavenShapes.SmallShape)
                .background(if (accentIcon) colors.crimson.copy(alpha = 0.12f) else colors.surface2)
                .border(0.5.dp, colors.hairline, RavenShapes.SmallShape),
            contentAlignment = Alignment.Center,
        ) {
            if (!cover.isNullOrBlank()) {
                RavenImage(
                    url = cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (accentIcon) colors.crimson else colors.inkSecondary,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        if (pinned) {
            Icon(
                imageVector = RavenIcons.Filled.PushPin,
                contentDescription = "置顶",
                tint = colors.onCrimsonFill,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 4.dp, y = (-4).dp)
                    .size(20.dp)
                    .background(colors.crimsonFill, RavenShapes.PillShape)
                    .padding(4.dp),
            )
        }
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

    LibraryShelfCard(
        title = shelf.name,
        pinned = shelf.isPinned,
        icon = RavenIcons.Outlined.BookmarkBorder,
        onClick = onClick,
        modifier = modifier.testTag("shelf_card_${shelf.id}"),
        cover = summary.previewCoverUrls.firstOrNull { it.isNotBlank() },
        accentIcon = isWatchLater,
        menu = { ShelfMenu(onEditClick, onTogglePinClick, onDeleteClick, shelf) },
    ) {
        if (isWatchLater && !shelf.isPinned) RavenStatusPill(text = "内置", tone = RavenStatusTone.NEUTRAL)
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
                if (summary.completedCount > 0) append(" · 已完成 ${summary.completedCount}")
            },
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = colors.inkTertiary,
        )
        if (summary.itemCount > 0 && summary.completedCount > 0) {
            RavenCrimsonProgressBar(
                fraction = summary.completedCount.toFloat() / summary.itemCount,
                modifier = Modifier.fillMaxWidth().clip(RavenShapes.PillShape),
            )
        }
    }
}
