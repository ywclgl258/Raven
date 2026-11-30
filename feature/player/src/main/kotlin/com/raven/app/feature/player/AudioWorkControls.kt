package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.playback.AudioRepeatMode
import com.raven.app.core.media.playback.AudioSleepTimerState
import kotlin.math.abs

private const val AUDIO_SEEK_STEP_MS: Long = 10_000L

@Composable
internal fun AudioTrackListPane(
    tracks: List<AudioTrackEntry>,
    folders: List<String>,
    activeIndex: Int,
    resumeTrackIndex: Int?,
    isPlaying: Boolean,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    var selectedFolder by remember(folders) { mutableStateOf<String?>(null) }
    val visibleTracks = remember(tracks, selectedFolder) {
        if (selectedFolder == null) tracks else tracks.filter { it.folder == selectedFolder }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(activeIndex, visibleTracks.size) {
        val visiblePos = visibleTracks.indexOfFirst { it.index == activeIndex }
        if (visiblePos >= 0) {
            listState.animateScrollToItem((visiblePos - 1).coerceAtLeast(0))
        }
    }
    Column(
        modifier = modifier.padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        AudioPlaylistHeader(
            trackCount = tracks.size,
            activeIndex = activeIndex,
            resumeTrackIndex = resumeTrackIndex,
        )
        if (folders.size >= 2) {
            Spacer(modifier = Modifier.height(10.dp))
            AudioFolderFilterRow(
                tracks = tracks,
                folders = folders,
                selectedFolder = selectedFolder,
                onSelectFolder = { selectedFolder = it },
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        if (visibleTracks.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "暂无可播放音轨",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkTertiary,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                items(items = visibleTracks, key = { it.index }) { track ->
                    AudioTrackRowItem(
                        track = track,
                        active = track.index == activeIndex,
                        isResumeMark = activeIndex !in tracks.indices && track.index == resumeTrackIndex,
                        isPlaying = isPlaying,
                        showFolder = selectedFolder == null,
                        onClick = { onSelect(track.index) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun AudioPlaylistHeader(
    trackCount: Int,
    activeIndex: Int,
    resumeTrackIndex: Int? = null,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "音轨列表（$trackCount）",
            style = MaterialTheme.typography.titleSmall.tabular(),
            fontWeight = FontWeight.SemiBold,
            color = colors.inkPrimary,
        )
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = when {
                activeIndex in 0 until trackCount -> "第 ${activeIndex + 1} / $trackCount 轨"
                resumeTrackIndex != null && resumeTrackIndex in 0 until trackCount ->
                    "上次听到第 ${resumeTrackIndex + 1} 轨"
                else -> "点击音轨开始播放"
            },
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = colors.inkTertiary,
        )
    }
}

@Composable
internal fun AudioTrackRowItem(
    track: AudioTrackEntry,
    active: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    isResumeMark: Boolean = false,
    showFolder: Boolean = true,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RavenShapes.ControlShape)
            .background(
                when {
                    active -> colors.crimson.copy(alpha = 0.12f)
                    isResumeMark -> colors.surface2
                    else -> colors.surface1
                },
            )
            .border(
                width = 0.5.dp,
                color = when {
                    active -> colors.crimson.copy(alpha = 0.45f)
                    isResumeMark -> colors.crimson.copy(alpha = 0.28f)
                    else -> colors.hairline
                },
                shape = RavenShapes.ControlShape,
            )
            .clickable(role = Role.Button, onClickLabel = "播放音轨 ${track.index + 1}") { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.width(28.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (active) {
                RavenMorphIcon(
                    glyph = if (isPlaying) RavenMorphIcons.VolumeOn else RavenMorphIcons.Play,
                    size = 15.dp,
                    tint = colors.crimson,
                )
            } else {
                Text(
                    text = (track.index + 1).toString().padStart(2, '0'),
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = if (isResumeMark) colors.crimson else colors.inkTertiary,
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (active || isResumeMark) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) colors.crimson else colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (showFolder) {
                track.folder?.let { folder ->
                    Text(
                        text = folder,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.inkTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (isResumeMark) {
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "上次听到",
                style = MaterialTheme.typography.labelSmall,
                color = colors.crimson,
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .background(colors.crimson.copy(alpha = 0.12f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
        if (track.quality.isNotBlank()) {
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = track.quality,
                style = MaterialTheme.typography.labelSmall,
                color = if (active) colors.crimson else colors.inkTertiary,
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .background(colors.surface2)
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
    }
}

private data class AudioPanelDerivedState(
    val active: Boolean,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val isEnded: Boolean,
    val hasStreams: Boolean,
    val errorText: String?,
    val statusLine: String?,
    val positionMs: Long,
    val durationMs: Long,
    val canSeekBack: Boolean,
    val canSeekForward: Boolean,
    val canPrev: Boolean,
    val canNext: Boolean,
    val trackCount: Int,
)

private fun resolveAudioPanelState(ui: AudioWorkUiState): AudioPanelDerivedState {
    val playback = ui.playback
    val active = playback != null && ui.isLoadedWorkActive
    val tracks = ui.tracks
    val previewIndex = ui.previewTrackIndex
    val currentTrack = tracks.getOrNull(previewIndex)
    val durationMs = if (active) playback.durationMs else 0L
    val positionMs = when {
        active -> playback.positionMs
        ui.savedResume != null -> ui.savedResume.positionMs
        else -> 0L
    }
    val statusLine = currentTrack?.let { track ->
        val statusPrefix = when {
            active && playback.isBuffering -> "缓冲中 · "
            active -> ""
            ui.savedResume != null -> "上次听到 · "
            else -> "准备就绪 · "
        }
        "$statusPrefix${previewIndex + 1} / ${tracks.size} · ${track.title}"
    }
    val isEnded = active && !playback.isPlaying && !playback.isBuffering &&
        durationMs > 0L && positionMs >= (durationMs - 500L).coerceAtLeast(0L) &&
        previewIndex >= tracks.lastIndex.coerceAtLeast(0)
    val repeatAll = ui.repeatMode == AudioRepeatMode.REPEAT_ALL
    return AudioPanelDerivedState(
        active = active,
        isPlaying = active && playback.isPlaying,
        isBuffering = active && playback.isBuffering,
        isEnded = isEnded,
        hasStreams = tracks.isNotEmpty(),
        errorText = if (active) playback.errorMessage else ui.loadError,
        statusLine = statusLine,
        positionMs = positionMs,
        durationMs = durationMs,
        canSeekBack = active && (durationMs > 0L || positionMs > 0L),
        canSeekForward = active && durationMs > 0L,
        canPrev = active && tracks.size > 1 && (previewIndex > 0 || repeatAll),
        canNext = tracks.size > 1 && (!active || previewIndex < tracks.lastIndex || repeatAll),
        trackCount = tracks.size,
    )
}

@Composable
internal fun AudioPlaybackPanel(
    ui: AudioWorkUiState,
    onPrimaryPlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onPrevTrack: () -> Unit,
    onNextTrack: () -> Unit,
    onCycleRepeatMode: () -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenSleepTimerSheet: () -> Unit,
    onOpenPlaylist: () -> Unit,
    onRetryPlayback: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val panel = resolveAudioPanelState(ui)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline)
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        if (panel.errorText != null) {
            AudioInlineErrorBanner(
                message = panel.errorText,
                onRetry = onRetryPlayback,
            )
            Spacer(modifier = Modifier.height(6.dp))
        }
        if (panel.statusLine != null) {
            Text(
                text = panel.statusLine,
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = if (panel.active) colors.inkPrimary else colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        AudioProgressBar(
            active = panel.active,
            positionMs = panel.positionMs,
            durationMs = panel.durationMs,
            onSeekTo = onSeekTo,
        )
        Spacer(modifier = Modifier.height(4.dp))
        AudioTransportRow(
            active = panel.active,
            isPlaying = panel.isPlaying,
            isBuffering = panel.isBuffering,
            isEnded = panel.isEnded,
            hasStreams = panel.hasStreams,
            canSeekBack = panel.canSeekBack,
            canSeekForward = panel.canSeekForward,
            multiTrack = panel.trackCount > 1,
            canPrev = panel.canPrev,
            canNext = panel.canNext,
            onPrimaryPlayPause = onPrimaryPlayPause,
            onSeekBy = onSeekBy,
            onPrev = onPrevTrack,
            onNext = onNextTrack,
        )
        Spacer(modifier = Modifier.height(6.dp))
        AudioPanelFooterRow(
            repeatMode = ui.repeatMode,
            speed = ui.effectiveSpeed,
            sleepTimer = ui.sleepTimer,
            trackCount = panel.trackCount,
            onCycleRepeatMode = onCycleRepeatMode,
            onOpenSpeedSheet = onOpenSpeedSheet,
            onOpenSleepTimerSheet = onOpenSleepTimerSheet,
            onOpenPlaylist = onOpenPlaylist,
        )
    }
}

@Composable
private fun AudioInlineErrorBanner(
    message: String,
    onRetry: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RavenShapes.ControlShape)
            .background(colors.crimson.copy(alpha = 0.12f))
            .border(0.5.dp, colors.crimson.copy(alpha = 0.35f), RavenShapes.ControlShape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.labelSmall,
            color = colors.crimson,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "重试",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.inkPrimary,
            modifier = Modifier
                .clip(RavenShapes.PillShape)
                .background(colors.crimsonFill)
                .clickable(role = Role.Button) { onRetry() }
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun AudioProgressBar(
    active: Boolean,
    positionMs: Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
) {
    val colors = LocalRavenColors.current
    var dragging by remember { mutableStateOf(false) }
    var dragPosition by remember { mutableFloatStateOf(0f) }

    Slider(
        value = when {
            dragging -> dragPosition
            durationMs > 0L && active -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        },
        onValueChange = {
            dragging = true
            dragPosition = it
        },
        onValueChangeFinished = {
            if (durationMs > 0L && active) {
                onSeekTo((dragPosition * durationMs).toLong())
            }
            dragging = false
        },
        enabled = active && durationMs > 0L,
        colors = SliderDefaults.colors(
            thumbColor = colors.crimson,
            activeTrackColor = colors.crimson,
            inactiveTrackColor = colors.surface2,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "播放进度" },
    )
    val displayedPositionMs = if (dragging && durationMs > 0L) {
        (dragPosition * durationMs).toLong().coerceIn(0L, durationMs)
    } else {
        positionMs
    }
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = RavenFormatters.formatDurationMs(displayedPositionMs),
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = colors.inkTertiary,
        )
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = if (durationMs > 0L) RavenFormatters.formatDurationMs(durationMs) else "--:--",
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = colors.inkTertiary,
        )
    }
}

@Composable
private fun AudioTransportRow(
    active: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isEnded: Boolean,
    hasStreams: Boolean,
    canSeekBack: Boolean,
    canSeekForward: Boolean,
    multiTrack: Boolean,
    canPrev: Boolean,
    canNext: Boolean,
    onPrimaryPlayPause: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        AudioControlIcon(
            imageVector = Icons.Filled.Replay10,
            label = "后退10秒",
            enabled = canSeekBack,
            onClick = { onSeekBy(-AUDIO_SEEK_STEP_MS) },
        )
        if (multiTrack) {
            AudioControlIcon(
                imageVector = Icons.Filled.SkipPrevious,
                label = "上一轨",
                enabled = canPrev,
                onClick = onPrev,
            )
        }
        Box(
            modifier = Modifier
                .size(58.dp)
                .clip(CircleShape)
                .background(if (active || hasStreams) colors.crimsonFill else colors.surface2)
                .semantics {
                    contentDescription = when {
                        isEnded -> "重播"
                        isPlaying -> "暂停"
                        else -> "播放"
                    }
                }
                .clickable(enabled = active || hasStreams, role = Role.Button) {
                    onPrimaryPlayPause()
                },
            contentAlignment = Alignment.Center,
        ) {
            if (isBuffering) {
                CircularProgressIndicator(
                    modifier = Modifier.size(50.dp),
                    color = colors.inkPrimary.copy(alpha = 0.75f),
                    strokeWidth = 2.dp,
                )
            }
            RavenMorphIcon(
                glyph = when {
                    isEnded -> RavenMorphIcons.Replay
                    isPlaying -> RavenMorphIcons.Pause
                    else -> RavenMorphIcons.Play
                },
                size = 24.dp,
                tint = colors.inkPrimary,
            )
        }
        if (multiTrack) {
            AudioControlIcon(
                imageVector = Icons.Filled.SkipNext,
                label = "下一轨",
                enabled = canNext,
                onClick = onNext,
            )
        }
        AudioControlIcon(
            imageVector = Icons.Filled.Forward10,
            label = "前进10秒",
            enabled = canSeekForward,
            onClick = { onSeekBy(AUDIO_SEEK_STEP_MS) },
        )
    }
}

@Composable
private fun AudioPanelFooterRow(
    repeatMode: AudioRepeatMode,
    speed: Float,
    sleepTimer: AudioSleepTimerState,
    trackCount: Int,
    onCycleRepeatMode: () -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenSleepTimerSheet: () -> Unit,
    onOpenPlaylist: () -> Unit,
) {
    val repeatIcon = when (repeatMode) {
        AudioRepeatMode.SEQUENTIAL -> Icons.AutoMirrored.Rounded.PlaylistPlay
        AudioRepeatMode.REPEAT_ALL -> Icons.Rounded.Repeat
        AudioRepeatMode.REPEAT_ONE -> Icons.Rounded.RepeatOne
    }
    val repeatShortLabel = when (repeatMode) {
        AudioRepeatMode.SEQUENTIAL -> "顺序"
        AudioRepeatMode.REPEAT_ALL -> "列表循环"
        AudioRepeatMode.REPEAT_ONE -> "单轨循环"
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AudioUtilityPill(
            icon = repeatIcon,
            label = repeatShortLabel,
            highlighted = repeatMode != AudioRepeatMode.SEQUENTIAL,
            onClickLabel = "切换播放模式，当前${repeatMode.label}",
            onClick = onCycleRepeatMode,
        )
        AudioUtilityPill(
            icon = Icons.Rounded.Speed,
            label = formatAudioSpeedLabel(speed),
            highlighted = abs(speed - 1.0f) >= 0.01f,
            onClickLabel = "调节播放倍速",
            onClick = onOpenSpeedSheet,
        )
        AudioUtilityPill(
            icon = Icons.Rounded.Bedtime,
            label = if (sleepTimer.isActive) sleepTimer.formattedRemaining else "定时",
            highlighted = sleepTimer.isActive,
            onClickLabel = "设置睡眠定时",
            onClick = onOpenSleepTimerSheet,
        )
        Spacer(modifier = Modifier.weight(1f))
        if (trackCount > 0) {
            AudioUtilityPill(
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                label = "$trackCount",
                highlighted = false,
                onClickLabel = "打开播放列表",
                onClick = onOpenPlaylist,
            )
        }
    }
}

@Composable
private fun AudioUtilityPill(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    onClickLabel: String,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val contentColor = if (highlighted) colors.crimson else colors.inkSecondary
    Row(
        modifier = Modifier
            .clip(RavenShapes.PillShape)
            .background(if (highlighted) colors.crimson.copy(alpha = 0.12f) else colors.surface2)
            .border(
                width = 0.5.dp,
                color = if (highlighted) colors.crimson.copy(alpha = 0.35f) else colors.hairline,
                shape = RavenShapes.PillShape,
            )
            .clickable(role = Role.Button, onClickLabel = onClickLabel) { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = if (highlighted) colors.crimson else colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AudioControlIcon(
    imageVector: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            imageVector = imageVector,
            contentDescription = label,
            tint = if (enabled) colors.inkSecondary else colors.inkTertiary,
        )
    }
}
