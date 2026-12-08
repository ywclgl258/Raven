package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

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

            PlayerQueueItems(onSelectItem, onRemoveItem, queue)
        }
    }
}
