package com.raven.app.feature.player

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSheetDetent
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenFrostedBox
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.designsystem.theme.ravenSpringPress

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerQueueSheet(
    uiState: PlayerUiState,
    onDismiss: () -> Unit,
    onSelectItem: (Int) -> Unit,
    onRemoveItem: (Int) -> Unit,
    onUpdateAutoContinue: (Boolean) -> Unit,
    onCancelAutoContinue: () -> Unit,
    onSelectRepeatMode: (QueueRepeatMode) -> Unit,
    onToggleShuffle: (Boolean) -> Unit,
) {
    val colors = LocalRavenColors.current
    val queue = uiState.queue
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        detent = RavenSheetDetent.Medium,
        title = "播放队列",
        subtitle = queue?.let { "当前 ${it.currentIndex + 1}/${it.totalCount} · 剩余 ${it.remainingCount} 项" },
    ) {
        if (queue == null) {
            Text(
                text = "当前没有进行中的播放队列",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.inkSecondary,
            )
            return@RavenBottomSheet
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PlayerQueueModeControls(queue.repeatMode, queue.shuffle, onSelectRepeatMode, onToggleShuffle)

            RavenGroupedSection(
                title = "连续播放",
                footer = "仅在播放器前台显示倒计时时生效，不会在后台轮询或自动切源。",
            ) {
                RavenGroupedSwitchRow(
                    title = "自动连播",
                    subtitle = "当前项结束后等待 5 秒自动播放下一项，默认关闭",
                    checked = queue.autoContinueEnabled,
                    onCheckedChange = onUpdateAutoContinue,
                    icon = RavenIcons.Outlined.SkipNext,
                )
            }

            if (queue.autoContinueCountdownActive) {
                RavenSecondaryButton(
                    text = "取消自动连播 · ${queue.autoContinueRemainingSeconds} 秒后继续",
                    onClick = onCancelAutoContinue,
                    modifier = Modifier.fillMaxWidth(),
                    variant = RavenSecondaryButtonVariant.CrimsonTint,
                    maxLines = 2,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RavenStatusPill(
                    text = "正在播放 ${queue.currentIndex + 1}",
                    tone = RavenStatusTone.ACCENT,
                )
                if (queue.offlineOnly) {
                    RavenStatusPill(text = "纯离线", tone = RavenStatusTone.SUCCESS)
                }
            }

            Text(
                text = "移除当前项将切换至下一项（末项则回到上一项）；移除唯一项会结束队列。",
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkSecondary,
            )

            PlayerQueueItems(onSelectItem, onRemoveItem, queue, Modifier.weight(1f))
        }
    }
}

/**
 * Queue-level repeat/shuffle controls shared by the queue sheet. Repeat decides what "next" means;
 * the auto-continue switch still decides whether the next item starts automatically.
 */
@Composable
private fun PlayerQueueModeControls(
    repeatMode: QueueRepeatMode,
    shuffle: Boolean,
    onSelectRepeatMode: (QueueRepeatMode) -> Unit,
    onToggleShuffle: (Boolean) -> Unit,
) {
    RavenGroupedSection(
        title = "循环与随机",
        footer = "单集循环会立即重播当前视频；队列循环在末集后回到首集。是否自动进入下一项仍由自动连播开关决定。",
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QueueRepeatMode.entries.forEach { mode ->
                RavenFilterChip(
                    label = mode.label,
                    selected = mode == repeatMode,
                    onClick = { onSelectRepeatMode(mode) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        RavenGroupedDivider()
        RavenGroupedSwitchRow(
            title = "随机播放",
            subtitle = "自动连播或手动下一项时随机选择队列条目",
            checked = shuffle,
            onCheckedChange = onToggleShuffle,
            icon = RavenIcons.Outlined.Shuffle,
        )
    }
}

@Composable
private fun PlayerQueueItems(
    onSelectItem: (Int) -> Unit,
    onRemoveItem: (Int) -> Unit,
    queue: PlayerQueueUiState,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val queueListState = rememberLazyListState(
        initialFirstVisibleItemIndex = (queue.currentIndex - 1).coerceAtLeast(0),
    )
    LazyColumn(
        state = queueListState,
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(
            items = queue.items,
            key = { _, item -> item.compositeKey },
        ) { index, item ->
            val isCurrent = index == queue.currentIndex
            val interactionSource = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RavenShapes.ControlShape)
                    .background(if (isCurrent) colors.crimson.copy(alpha = 0.12f) else colors.surface1)
                    .ravenSpringPress(interactionSource = interactionSource, enabled = !isCurrent)
                    .clickable(interactionSource = interactionSource,
                        indication = LocalIndication.current,
                        enabled = !isCurrent,
                        role = Role.Button,
                    ) {
                        feedback.perform(RavenFeedbackEffect.TAP)
                        onSelectItem(index)
                    }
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
                QueueRemoveButton(item.title, onClick = { onRemoveItem(index) })
            }
        }
    }
}

@Composable
private fun QueueRemoveButton(title: String, onClick: () -> Unit) {
    val colors = LocalRavenColors.current
    RavenIconButton(onClick = onClick, contentDescription = "从队列移除 $title") {
        Icon(
            imageVector = RavenIcons.Outlined.DeleteOutline,
            contentDescription = null,
            tint = colors.inkTertiary,
        )
    }
}

@Composable
internal fun PlayerQueueEndedOverlay(
    queue: PlayerQueueUiState,
    onConfirmNext: () -> Unit,
    onEndQueue: () -> Unit,
    onOpenQueue: () -> Unit,
    onCancelAutoContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val nextItem = queue.nextItem
    if (nextItem == null && !queue.hasNext) return
    val nextTitle = nextItem?.title ?: if (queue.shuffle) "随机播放下一项" else "播放队列首项"
    val nextPosition = nextItem?.let { item ->
        queue.items.indexOfFirst { it.compositeKey == item.compositeKey }
    }?.takeIf { it >= 0 }?.plus(1) ?: (queue.currentIndex + 2)

    RavenFrostedBox(
        shape = RavenShapes.CardShape,
        reduceTransparency = reduceTransparency,
        borderColor = colors.rimHighlight,
        modifier = modifier.padding(horizontal = 24.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "队列下一项 ($nextPosition / ${queue.totalCount})",
                style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold),
                color = colors.crimson,
            )
            Text(
                text = nextTitle,
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RavenPrimaryButton(
                    text = if (queue.autoContinueCountdownActive) {
                            "立即播放 (${queue.autoContinueRemainingSeconds}s)"
                        } else {
                            "立即播放"
                        },
                    onClick = onConfirmNext,
                    variant = RavenPrimaryButtonVariant.Cta,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    leadingIcon = RavenIcons.Filled.SkipNext,
                    maxLines = 2,
                )
                RavenSecondaryButton(
                    text = if (queue.autoContinueCountdownActive) "取消连播" else "结束队列",
                    onClick = if (queue.autoContinueCountdownActive) onCancelAutoContinue else onEndQueue,
                    variant = RavenSecondaryButtonVariant.Surface2,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    leadingIcon = RavenIcons.Outlined.Close,
                    maxLines = 2,
                )
            }
            RavenSecondaryButton(
                text = "播放队列 · ${queue.currentIndex + 1}/${queue.totalCount} · 剩余 ${queue.remainingCount} 项",
                onClick = onOpenQueue,
                modifier = Modifier.fillMaxWidth(),
                maxLines = 2,
            )
        }
    }
}
