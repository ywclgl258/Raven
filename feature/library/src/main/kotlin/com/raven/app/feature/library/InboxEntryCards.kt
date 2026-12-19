package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactMediaRow
import com.raven.app.core.designsystem.component.RavenGalleryCard
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenVideoCard
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenTabularSmallTextStyle
import com.raven.app.core.model.UpdateInboxItem

@Composable
internal fun SubscriptionUpdateListRow(
    entry: UpdateInboxItem,
    siteLabel: String,
    sourcePrefix: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    RavenCompactMediaRow(
        item = entry.item,
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        subtitle = "$siteLabel · $sourcePrefix：${entry.sourceLabel}",
        readoutText = formatRelativeTime(entry.discoveredAt),
        statusContent = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!entry.isRead) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(colors.crimson),
                    )
                    RavenStatusPill(text = "未读", tone = RavenStatusTone.ACCENT)
                }
                RavenStatusPill(text = "$sourcePrefix · ${entry.sourceLabel}")
            }
        },
        trailingContent = {
            RavenIconButton(
                onClick = onMenuClick,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("inbox_list_menu_${entry.id}"),
                contentDescription = "更新操作",
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.MoreVert,
                    contentDescription = null,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        },
    )
}

@Composable
internal fun BoxScope.InboxCardMenuButton(
    colors: RavenExtendedColors,
    entry: UpdateInboxItem,
    onMenuClick: () -> Unit,
) {
    RavenIconButton(
        onClick = onMenuClick,
        modifier = Modifier
            .align(Alignment.TopEnd)
            .size(48.dp)
            .testTag("inbox_menu_${entry.id}"),
        contentDescription = "更新操作",
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(colors.canvas.copy(alpha = 0.62f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.MoreVert,
                contentDescription = null,
                tint = colors.inkPrimary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
internal fun SubscriptionUpdateCard(
    entry: UpdateInboxItem,
    siteLabel: String,
    sourcePrefix: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val unreadBadge = if (!entry.isRead) "未读" else null

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("inbox_item_${entry.id}"),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (entry.item.kind.isVideo) {
                RavenVideoCard(
                    item = entry.item,
                    onClick = onClick,
                    onLongClick = onLongClick,
                    badgeText = unreadBadge,
                    showMetadata = false,
                )
            } else {
                RavenGalleryCard(
                    item = entry.item,
                    onClick = onClick,
                    onLongClick = onLongClick,
                    badgeText = unreadBadge,
                    showCaption = false,
                )
            }
            InboxCardMenuButton(colors, entry, onMenuClick)
        }

        Text(
            text = entry.item.title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.inkPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "$siteLabel · $sourcePrefix：${entry.sourceLabel}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = formatRelativeTime(entry.discoveredAt),
            style = RavenTabularSmallTextStyle,
            color = colors.inkTertiary,
            maxLines = 2,
        )
    }
}
