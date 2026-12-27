@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.player

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenSheetContentColumn
import com.raven.app.core.designsystem.component.RavenShelfOption
import com.raven.app.core.designsystem.component.RavenShelfPickerSheet
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.media.download.PlaybackQueueSession
import com.raven.app.core.media.playback.AudioSleepTimerState
import kotlinx.coroutines.flow.StateFlow

internal enum class AudioWorkSheet {
    Playlist,
    QueueEdit,
    SleepTimer,
    Speed,
    Equalizer,
    ShelfPicker,
    Downloads,
    DlsiteDetail,
    MoreActions,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudioWorkSheetHost(
    activeSheet: AudioWorkSheet?,
    ui: AudioWorkUiState,
    actions: AudioWorkActions,
    queue: PlaybackQueueSession?,
    downloadTracks: List<AudioDownloadTrack>,
    downloads: AudioWorkDownloads,
    canDownloadToLibrary: Boolean,
    onChooseDownloadTrack: (AudioDownloadTrack) -> Unit,
    onOpenSheet: (AudioWorkSheet) -> Unit,
    onDismiss: () -> Unit,
    sleepTimerState: StateFlow<AudioSleepTimerState>? = null,
) {
    when (activeSheet) {
        null -> Unit
        AudioWorkSheet.Downloads -> AudioWorkDownloadSheet(
            tracks = downloadTracks,
            downloads = downloads,
            onChooseTrack = onChooseDownloadTrack,
            onDownloadToLibrary = actions.library.downloadToLibrary,
            completedDownload = ui.completedDownload,
            stopPlayback = ui.usesDownloadedAudio(ui.playback),
            onDelete = { actions.library.deleteDownload(it); onDismiss() },
            canDownloadToLibrary = canDownloadToLibrary,
            onDismiss = onDismiss,
        )
        AudioWorkSheet.Playlist,
        AudioWorkSheet.QueueEdit,
        AudioWorkSheet.SleepTimer,
        AudioWorkSheet.Speed,
        AudioWorkSheet.Equalizer -> AudioPlaybackSheets(
            activeSheet = activeSheet,
            ui = ui,
            actions = actions,
            queue = queue,
            sleepTimerState = sleepTimerState,
            onOpenSheet = onOpenSheet,
            onDismiss = onDismiss,
        )
        AudioWorkSheet.ShelfPicker,
        AudioWorkSheet.DlsiteDetail,
        AudioWorkSheet.MoreActions -> AudioWorkActionSheets(
            activeSheet = activeSheet,
            ui = ui,
            actions = actions,
            queue = queue,
            sleepTimerState = sleepTimerState,
            onOpenSheet = onOpenSheet,
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun AudioPlaybackSheets(
    activeSheet: AudioWorkSheet,
    ui: AudioWorkUiState,
    actions: AudioWorkActions,
    queue: PlaybackQueueSession?,
    sleepTimerState: StateFlow<AudioSleepTimerState>?,
    onOpenSheet: (AudioWorkSheet) -> Unit,
    onDismiss: () -> Unit,
) {
    when (activeSheet) {
        AudioWorkSheet.Playlist -> if (ui.tracks.isNotEmpty()) {
            AudioPlaylistSheet(
                tracks = ui.tracks,
                folders = ui.trackFolders,
                activeIndex = ui.activeTrackIndex,
                resumeTrackIndex = ui.savedResume?.trackIndex,
                isPlaying = ui.isLoadedWorkActive && (ui.playback?.isPlaying == true),
                onSelect = { index ->
                    actions.transport.selectTrack(index)
                    onDismiss()
                },
                onMoveTrack = actions.queue.movePlaybackTrack,
                onRemoveTrack = actions.queue.removePlaybackTrack,
                onDismiss = onDismiss,
                queueCount = queue?.items?.size,
                onOpenQueueEdit = { onOpenSheet(AudioWorkSheet.QueueEdit) },
            )
        }
        AudioWorkSheet.QueueEdit -> AudioQueueEditSheet(
            queue = queue,
            onMove = actions.queue.moveQueueItem,
            onRemove = actions.queue.removeQueueItem,
            onDismiss = onDismiss,
        )
        AudioWorkSheet.SleepTimer -> {
            val sleepTimer = if (sleepTimerState != null) {
                sleepTimerState.collectAsStateWithLifecycle().value
            } else {
                ui.sleepTimer
            }
            AudioSleepTimerSheet(
                sleepTimer = sleepTimer,
                onDismiss = onDismiss,
                onSetMinutes = actions.playback.setSleepTimerMinutes,
                onSetAfterCurrentTrack = actions.playback.setSleepAfterCurrentTrack,
                onCancelTimer = actions.playback.cancelSleepTimer,
            )
        }
        AudioWorkSheet.Speed -> AudioSpeedSheet(
            currentSpeed = ui.effectiveSpeed,
            seekStepSeconds = ui.audioSeekStepSeconds,
            onDismiss = onDismiss,
            onSelectSpeed = actions.playback.setSpeed,
            onSelectSeekStep = actions.playback.setSeekStepSeconds,
        )
        AudioWorkSheet.Equalizer -> AudioEqualizerSheet(
            enabled = ui.audioEqualizerEnabled,
            bands = ui.audioEqualizerBands,
            onEnabledChange = actions.equalizer.setEqualizerEnabled,
            onBandChange = actions.equalizer.setEqualizerBand,
            onPreset = actions.equalizer.applyEqualizerPreset,
            onDismiss = onDismiss,
        )
        else -> Unit
    }
}

@Composable
private fun AudioWorkActionSheets(
    activeSheet: AudioWorkSheet,
    ui: AudioWorkUiState,
    actions: AudioWorkActions,
    queue: PlaybackQueueSession?,
    sleepTimerState: StateFlow<AudioSleepTimerState>?,
    onOpenSheet: (AudioWorkSheet) -> Unit,
    onDismiss: () -> Unit,
) {
    when (activeSheet) {
        AudioWorkSheet.ShelfPicker -> RavenShelfPickerSheet(
            title = ui.detail?.item?.title ?: ui.route.title.ifBlank { "音声作品" },
            shelves = ui.shelves.map { summary ->
                RavenShelfOption(
                    id = summary.shelf.id,
                    name = summary.shelf.name,
                    itemCount = summary.itemCount,
                    selected = summary.shelf.id in ui.containingShelfIds,
                    isSystem = summary.shelf.isSystem,
                )
            },
            onToggleShelf = actions.library.setShelfMembership,
            onCreateShelf = actions.library.createShelfAndAdd,
            onDismiss = onDismiss,
        )
        AudioWorkSheet.DlsiteDetail -> {
            val code = DlsiteWorkIds.extractProductCode(ui.resolvedMediaId)
                ?: DlsiteWorkIds.extractProductCode(ui.detail?.item?.title.orEmpty())
            if (code != null) {
                DlsiteDetailSheet(productCode = code, onDismiss = onDismiss)
            }
        }
        AudioWorkSheet.MoreActions -> AudioWorkMoreSheet(
            ui = ui,
            queueCount = queue?.items?.size,
            sleepTimerState = sleepTimerState,
            onOpenShelf = { onOpenSheet(AudioWorkSheet.ShelfPicker) },
            onOpenEqualizer = { onOpenSheet(AudioWorkSheet.Equalizer) },
            onOpenLyrics = actions.transport.openLyrics,
            onOpenSpeed = { onOpenSheet(AudioWorkSheet.Speed) },
            onOpenSleepTimer = { onOpenSheet(AudioWorkSheet.SleepTimer) },
            onOpenQueueEdit = { onOpenSheet(AudioWorkSheet.QueueEdit) },
            onStopPlayback = actions.playback.stopPlayback,
            onDismiss = onDismiss,
        )
        else -> Unit
    }
}

/** 音声详情页「更多操作」分组弹层：收纳均衡器、歌词、倍速、定时、队列与停止播放。 */
@Composable
private fun AudioWorkMoreSheet(
    ui: AudioWorkUiState,
    queueCount: Int?,
    sleepTimerState: StateFlow<AudioSleepTimerState>?,
    onOpenShelf: () -> Unit,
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
        RavenSheetContentColumn(spacing = 16.dp) {
            RavenGroupedSection {
                RavenGroupedRow(
                    title = if (ui.containingShelfIds.isNotEmpty()) "已加片单" else "加入片单",
                    icon = RavenIcons.Outlined.CollectionsBookmark,
                    showChevron = true,
                    onClick = { onDismiss(); onOpenShelf() },
                )
            }
            AudioMoreAudioSection(
                ui = ui,
                hasSubtitles = hasSubtitles,
                sleepTimerState = sleepTimerState,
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
    sleepTimerState: StateFlow<AudioSleepTimerState>?,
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
        AudioSleepTimerRow(
            fallback = ui.sleepTimer,
            sleepTimerState = sleepTimerState,
            onClick = { onDismiss(); onOpenSleepTimer() },
        )
    }
}

@Composable
private fun AudioSleepTimerRow(
    fallback: AudioSleepTimerState,
    sleepTimerState: StateFlow<AudioSleepTimerState>?,
    onClick: () -> Unit,
) {
    val sleepTimer = if (sleepTimerState != null) {
        sleepTimerState.collectAsStateWithLifecycle().value
    } else {
        fallback
    }
    RavenGroupedRow(
        title = "睡眠定时",
        value = if (sleepTimer.isActive) sleepTimer.formattedRemaining else "关闭",
        icon = RavenIcons.Outlined.Bedtime,
        showChevron = true,
        onClick = onClick,
    )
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
