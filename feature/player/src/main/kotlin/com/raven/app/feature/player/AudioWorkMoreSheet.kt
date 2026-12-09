@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons

/** 音声详情页「更多操作」分组弹层：收纳均衡器、歌词、倍速、定时、队列与停止播放。 */
@Composable
internal fun AudioWorkMoreSheet(
    ui: AudioWorkUiState,
    queueCount: Int?,
    onOpenEqualizer: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenQueueEdit: () -> Unit,
    onStopPlayback: () -> Unit,
    onDismiss: () -> Unit,
) {
    val hasSubtitles = ui.playbackStreams.any { it.subtitles.isNotEmpty() }
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "更多操作",
        subtitle = ui.detail?.item?.title ?: ui.route.title.ifBlank { null },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            AudioMoreAudioSection(
                ui = ui,
                hasSubtitles = hasSubtitles,
                onOpenEqualizer = onOpenEqualizer,
                onOpenLyrics = onOpenLyrics,
                onOpenSpeed = onOpenSpeed,
                onOpenSleepTimer = onOpenSleepTimer,
                onDismiss = onDismiss,
            )
            if (queueCount != null || ui.isLoadedWorkActive) {
                AudioMorePlaybackSection(
                    queueCount = queueCount,
                    isLoadedWorkActive = ui.isLoadedWorkActive,
                    onOpenQueueEdit = onOpenQueueEdit,
                    onStopPlayback = onStopPlayback,
                    onDismiss = onDismiss,
                )
            }
        }
    }
}

@Composable
private fun AudioMoreAudioSection(
    ui: AudioWorkUiState,
    hasSubtitles: Boolean,
    onOpenEqualizer: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenSpeed: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onDismiss: () -> Unit,
) {
    RavenGroupedSection(title = "音频与定时") {
        RavenGroupedRow(
            title = "均衡器",
            subtitle = if (ui.audioEqualizerEnabled) "已开启 5 段调节" else "未开启",
            icon = RavenIcons.Outlined.GraphicEq,
            showChevron = true,
            onClick = { onDismiss(); onOpenEqualizer() },
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "全屏歌词",
            subtitle = if (hasSubtitles) "同步查看当前音轨字幕" else "当前作品暂无字幕文件",
            icon = RavenIcons.Outlined.Subtitles,
            enabled = hasSubtitles,
            showChevron = hasSubtitles,
            onClick = if (hasSubtitles) ({ onDismiss(); onOpenLyrics() }) else null,
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "倍速与步长",
            value = formatAudioSpeedLabel(ui.effectiveSpeed),
            icon = RavenIcons.Outlined.Speed,
            showChevron = true,
            onClick = { onDismiss(); onOpenSpeed() },
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "睡眠定时",
            value = if (ui.sleepTimer.isActive) ui.sleepTimer.formattedRemaining else "关闭",
            icon = RavenIcons.Outlined.Bedtime,
            showChevron = true,
            onClick = { onDismiss(); onOpenSleepTimer() },
        )
    }
}

@Composable
private fun AudioMorePlaybackSection(
    queueCount: Int?,
    isLoadedWorkActive: Boolean,
    onOpenQueueEdit: () -> Unit,
    onStopPlayback: () -> Unit,
    onDismiss: () -> Unit,
) {
    RavenGroupedSection(title = "队列与控制") {
        if (queueCount != null) {
            RavenGroupedRow(
                title = "书架播放队列",
                value = "$queueCount 项",
                icon = RavenIcons.AutoMirrored.QueueMusic,
                showChevron = true,
                onClick = { onDismiss(); onOpenQueueEdit() },
            )
        }
        if (isLoadedWorkActive) {
            if (queueCount != null) RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = "停止后台播放",
                subtitle = "关闭当前作品播放会话与通知栏",
                icon = RavenIcons.Outlined.StopCircle,
                destructive = true,
                onClick = { onDismiss(); onStopPlayback() },
            )
        }
    }
}
