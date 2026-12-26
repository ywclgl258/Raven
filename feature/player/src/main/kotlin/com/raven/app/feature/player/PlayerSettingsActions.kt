package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun PlayerPlaybackActions(
    uiState: PlayerUiState,
    onOpenAbLoop: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onLockScreen: () -> Unit,
    onRequestPip: () -> Unit,
    supportsPip: Boolean,
) {
    PlayerSettingsRow {
        QuickActionTile(
            icon = RavenIcons.Outlined.Repeat,
            label = "A-B 循环",
            badge = when {
                uiState.loopRange.isActive -> "已开启"
                uiState.loopRange.hasStart -> "已设 A"
                else -> null
            },
            highlighted = uiState.loopRange.hasStart,
            onClick = onOpenAbLoop,
            modifier = Modifier.weight(1f),
        )
        PlayerSleepTimerTile(
            fallback = uiState.sleepTimer,
            onClick = onOpenSleepTimer,
            modifier = Modifier.weight(1f),
        )
        QuickActionTile(
            icon = RavenIcons.Outlined.Lock,
            label = "锁定画面",
            onClick = onLockScreen,
            modifier = Modifier.weight(1f),
        )
        QuickActionTile(
            icon = RavenIcons.Outlined.PictureInPictureAlt,
            label = "画中画",
            enabled = supportsPip,
            onClick = onRequestPip,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun PlayerMediaActions(
    uiState: PlayerUiState,
    onOpenAddBookmark: () -> Unit,
    onOpenDownload: () -> Unit,
    onOpenExternalPlayers: () -> Unit,
    onOpenQuality: () -> Unit,
    hasExternal: Boolean,
) {
    PlayerSettingsRow {
        QuickActionTile(
            icon = RavenIcons.Outlined.BookmarkAdd,
            label = "时间书签",
            badge = uiState.timeBookmarks.size.takeIf { it > 0 }?.toString(),
            onClick = onOpenAddBookmark,
            modifier = Modifier.weight(1f),
        )
        QuickActionTile(
            icon = if (uiState.isOfflineDownloaded) RavenIcons.Filled.Download else RavenIcons.Outlined.Download,
            label = if (uiState.isOfflineDownloaded) "已离线" else "下载视频",
            highlighted = uiState.isOfflineDownloaded,
            enabled = !uiState.isLocal,
            onClick = onOpenDownload,
            modifier = Modifier.weight(1f),
        )
        QuickActionTile(
            icon = RavenIcons.AutoMirrored.OpenInNew,
            label = "站外播放",
            enabled = hasExternal,
            onClick = onOpenExternalPlayers,
            modifier = Modifier.weight(1f),
        )
        QuickActionTile(
            icon = RavenIcons.Outlined.Hd,
            label = if (uiState.hasNativeSources) "线路与画质" else "清晰度",
            badge = uiState.activeQualityLabel,
            enabled = uiState.canChooseQuality,
            onClick = onOpenQuality,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun PlayerPresentationActions(
    uiState: PlayerUiState,
    resizeModeLabel: String,
    onOpenPicture: () -> Unit,
    onOpenTracks: () -> Unit,
    onOpenShelfPicker: () -> Unit,
    onOpenCast: () -> Unit,
) {
    PlayerSettingsRow {
        QuickActionTile(
            icon = RavenIcons.Outlined.AspectRatio,
            label = "画面比例",
            badge = resizeModeLabel,
            onClick = onOpenPicture,
            modifier = Modifier.weight(1f),
        )
        QuickActionTile(
            icon = RavenIcons.Outlined.Subtitles,
            label = "音轨字幕",
            badge = (uiState.audioTracks.size + uiState.subtitleTracks.size).takeIf { it > 0 }?.toString(),
            enabled = uiState.canLoadExternalSubtitle,
            onClick = onOpenTracks,
            modifier = Modifier.weight(1f),
        )
        QuickActionTile(
            icon = RavenIcons.Outlined.CollectionsBookmark,
            label = "加入片单",
            onClick = onOpenShelfPicker,
            modifier = Modifier.weight(1f),
        )
        QuickActionTile(
            icon = if (uiState.local.activeCastDevice != null) {
                RavenIcons.Filled.CastConnected
            } else {
                RavenIcons.Outlined.Cast
            },
            label = "局域网投屏",
            highlighted = uiState.local.activeCastDevice != null,
            onClick = onOpenCast,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
internal fun PlayerQueueActions(uiState: PlayerUiState, onOpenQueue: () -> Unit, onOpenSkipRule: () -> Unit) {
    PlayerSettingsRow {
        val skipBadge = uiState.local.activeSkipRule?.let { r ->
            when {
                r.introEndMs > r.introStartMs -> "片头 ${(r.introEndMs - r.introStartMs) / 1_000L}s"
                r.outroStartMs > 0L -> "片尾 ${r.outroStartMs / 1_000L}s"
                else -> null
            }
        }
        QuickActionTile(
            icon = RavenIcons.Outlined.SkipNext,
            label = "跳过片头尾",
            badge = skipBadge,
            highlighted = uiState.local.activeSkipRule != null,
            onClick = onOpenSkipRule,
            modifier = Modifier.weight(1f),
        )
        if (uiState.queue != null) {
            QuickActionTile(
                icon = RavenIcons.AutoMirrored.QueueMusic,
                label = "播放队列",
                badge = "${uiState.queue.currentIndex + 1}/${uiState.queue.totalCount}",
                highlighted = true,
                onClick = onOpenQueue,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PlayerSleepTimerTile(
    fallback: PlayerSleepTimerState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sleepTimerFlow = LocalPlayerSleepTimerState.current
    val sleepTimer = if (sleepTimerFlow != null) {
        sleepTimerFlow.collectAsStateWithLifecycle().value
    } else {
        fallback
    }
    QuickActionTile(
        icon = if (sleepTimer.isActive) RavenIcons.Filled.Bedtime else RavenIcons.Outlined.Bedtime,
        label = "睡眠定时",
        badge = sleepTimer.formattedRemaining.takeIf { it.isNotEmpty() },
        highlighted = sleepTimer.isActive,
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
private fun PlayerSettingsRow(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}
