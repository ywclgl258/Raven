package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

@Composable
internal fun PlayerQueueItems(
    onSelectItem: (Int) -> Unit,
    onRemoveItem: (Int) -> Unit,
    queue: PlayerQueueUiState,
) {
    val colors = LocalRavenColors.current
    val queueListState = rememberLazyListState(
        initialFirstVisibleItemIndex = (queue.currentIndex - 1).coerceAtLeast(0),
    )
    LazyColumn(
        state = queueListState,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 520.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(
            items = queue.items,
            key = { _, item -> item.compositeKey },
        ) { index, item ->
            val isCurrent = index == queue.currentIndex
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RavenShapes.ControlShape)
                    .background(if (isCurrent) colors.crimson.copy(alpha = 0.12f) else colors.surface1)
                    .clickable(
                        enabled = !isCurrent,
                        role = Role.Button,
                    ) { onSelectItem(index) }
                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "${index + 1}",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isCurrent) colors.crimson else colors.inkTertiary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(28.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isCurrent) colors.crimson else colors.inkPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = when {
                            isCurrent -> "当前项"
                            index < queue.currentIndex -> "已播放"
                            else -> "待播放"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkSecondary,
                    )
                }
                RavenIconButton(
                    onClick = { onRemoveItem(index) },
                    contentDescription = "从队列移除 ${item.title}",
                ) {
                    Icon(
                        imageVector = RavenIcons.Outlined.DeleteOutline,
                        contentDescription = null,
                        tint = colors.inkTertiary,
                    )
                }
            }
        }
    }
}
