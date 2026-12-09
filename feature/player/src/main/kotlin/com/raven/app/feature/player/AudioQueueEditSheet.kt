@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenCardSurface
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.download.PlaybackQueueSession

/** Drag-reorder and remove shelf queue entries; the currently playing entry cannot be removed. */
@Composable
internal fun AudioQueueEditSheet(
    queue: PlaybackQueueSession?,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "书架队列",
        subtitle = "长按右侧箭头拖动排序 · 当前播放项不可移除",
    ) {
        if (queue == null || queue.items.isEmpty()) {
            Box(Modifier.fillMaxWidth().heightIn(min = 160.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = "当前没有书架播放队列",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalRavenColors.current.inkTertiary,
                )
            }
            return@RavenBottomSheet
        }
        AudioReorderList(
            items = queue.items,
            onMove = onMove,
            modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp),
        ) { index, item, handle ->
            AudioQueueEditRow(
                position = index,
                title = item.title,
                siteLabel = item.siteId.value,
                current = index == queue.currentIndex,
                canRemove = index != queue.currentIndex,
                handle = handle,
                onRemove = { onRemove(index) },
            )
        }
    }
}

@Composable
private fun AudioQueueEditRow(
    position: Int,
    title: String,
    siteLabel: String,
    current: Boolean,
    canRemove: Boolean,
    handle: Modifier,
    onRemove: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .ravenCardSurface(
                shape = RavenShapes.ControlShape,
                container = if (current) colors.surface2 else colors.surface1,
                borderColor = if (current) colors.crimson.copy(alpha = 0.35f) else colors.hairline,
            )
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = (position + 1).toString().padStart(2, '0'),
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = if (current) colors.crimsonText else colors.inkTertiary,
            modifier = Modifier.width(24.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                color = if (current) colors.crimsonText else colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (current) "正在播放 · $siteLabel" else siteLabel,
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkTertiary,
                maxLines = 1,
            )
        }
        Icon(
            imageVector = RavenIcons.Outlined.SwapVert,
            contentDescription = "拖动排序",
            tint = colors.inkTertiary,
            modifier = handle.size(28.dp),
        )
        RavenIconButton(
            onClick = onRemove,
            enabled = canRemove,
            contentDescription = if (canRemove) "移除队列项" else "当前播放项不可移除",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Delete,
                contentDescription = null,
                tint = if (canRemove) colors.inkTertiary else colors.inkTertiary.copy(alpha = 0.35f),
            )
        }
    }
}
