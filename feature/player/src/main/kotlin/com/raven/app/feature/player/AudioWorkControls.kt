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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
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
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFormatters
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular

@Composable
internal fun AudioTrackListPane(
    tracks: List<AudioTrackEntry>,
    activeIndex: Int,
    isPlaying: Boolean,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val listState = rememberLazyListState()
    LaunchedEffect(activeIndex, tracks.size) {
        if (activeIndex in tracks.indices) {
            listState.animateScrollToItem((activeIndex - 1).coerceAtLeast(0))
        }
    }
    Column(
        modifier = modifier.padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        AudioPlaylistHeader(
            trackCount = tracks.size,
            activeIndex = activeIndex,
        )
        Spacer(modifier = Modifier.height(10.dp))
        if (tracks.isEmpty()) {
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
                items(items = tracks, key = { it.index }) { track ->
                    AudioTrackRowItem(
                        track = track,
                        active = track.index == activeIndex,
                        isPlaying = isPlaying,
                        onClick = { onSelect(track.index) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudioPlaylistSheet(
    tracks: List<AudioTrackEntry>,
    activeIndex: Int,
    isPlaying: Boolean,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = (activeIndex - 1).coerceAtLeast(0),
    )
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "播放列表（${tracks.size}）",
        subtitle = if (activeIndex in tracks.indices) {
            "当前第 ${activeIndex + 1} 轨 · 点击任意音轨立即切换播放"
        } else {
            "点击任意音轨开始播放"
        },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = 20.dp),
        ) {
            items(items = tracks, key = { it.index }) { track ->
                AudioTrackRowItem(
                    track = track,
                    active = track.index == activeIndex,
                    isPlaying = isPlaying,
                    onClick = { onSelect(track.index) },
                )
            }
        }
    }
}

@Composable
internal fun AudioPlaylistHeader(
    trackCount: Int,
    activeIndex: Int,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "播放列表（$trackCount）",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.inkPrimary,
        )
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = if (activeIndex in 0 until trackCount) {
                "第 ${activeIndex + 1} / $trackCount 轨"
            } else {
                "点击音轨播放"
            },
            style = MaterialTheme.typography.labelSmall,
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
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RavenShapes.ControlShape)
            .background(if (active) colors.crimson.copy(alpha = 0.12f) else colors.surface1)
            .border(
                width = 0.5.dp,
                color = if (active) colors.crimson.copy(alpha = 0.45f) else colors.hairline,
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
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkTertiary,
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) colors.crimson else colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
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
        if (track.quality.isNotBlank()) {
            Spacer(modifier = Modifier.width(8.dp))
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

@Composable
internal fun AudioPlaybackPanel(
    ui: AudioWorkUiState,
    onToggle: () -> Unit,
    onStartWork: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onSelectTrack: (Int) -> Unit,
    onOpenPlaylist: () -> Unit,
    onSpeed: (Float) -> Unit,
) {
    val colors = LocalRavenColors.current
    val playback = ui.playback
    val active = playback != null && ui.isLoadedWorkActive
    val tracks = ui.tracks
    val hasStreams = tracks.isNotEmpty()
    val currentIndex = if (active) playback.currentTrackIndex.coerceIn(0, (tracks.size - 1).coerceAtLeast(0)) else 0
    val currentTrack = tracks.getOrNull(currentIndex)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface1)
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        if (currentTrack != null) {
            Text(
                text = "${currentIndex + 1} / ${tracks.size} · ${currentTrack.title}",
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        val durationMs = if (active) playback.durationMs else 0L
        val positionMs = if (active) playback.positionMs else 0L
        val isEnded = active && !playback.isPlaying && !playback.isBuffering &&
            durationMs > 0L && positionMs >= (durationMs - 500L).coerceAtLeast(0L) &&
            currentIndex >= tracks.lastIndex.coerceAtLeast(0)
        val canSeekBack = active && (durationMs > 0L || positionMs > 0L)
        val canSeekForward = active && durationMs > 0L
        AudioProgressBar(
            active = active,
            positionMs = positionMs,
            durationMs = durationMs,
            onSeekTo = onSeekTo,
        )
        Spacer(modifier = Modifier.height(4.dp))
        AudioTransportRow(
            active = active,
            isPlaying = active && playback.isPlaying,
            isEnded = isEnded,
            hasStreams = hasStreams,
            canSeekBack = canSeekBack,
            canSeekForward = canSeekForward,
            multiTrack = tracks.size > 1,
            canPrev = active && currentIndex > 0,
            canNext = tracks.size > 1 && (!active || currentIndex < tracks.lastIndex),
            onToggle = onToggle,
            onStartWork = onStartWork,
            onSeekBy = onSeekBy,
            onPrev = { onSelectTrack(currentIndex - 1) },
            onNext = { onSelectTrack(if (active) currentIndex + 1 else 0) },
        )
        Spacer(modifier = Modifier.height(4.dp))
        AudioPanelFooterRow(
            active = active,
            speed = if (active) playback.speed else 1.0f,
            errorText = if (active) playback.errorMessage else ui.loadError,
            trackCount = tracks.size,
            onSpeed = onSpeed,
            onOpenPlaylist = onOpenPlaylist,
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
            durationMs > 0L && active -> positionMs.toFloat() / durationMs.toFloat()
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
            text = RavenFormatters.formatDurationMs(if (durationMs > 0L) durationMs else 0L),
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = colors.inkTertiary,
        )
    }
}

@Composable
private fun AudioTransportRow(
    active: Boolean,
    isPlaying: Boolean,
    isEnded: Boolean,
    hasStreams: Boolean,
    canSeekBack: Boolean,
    canSeekForward: Boolean,
    multiTrack: Boolean,
    canPrev: Boolean,
    canNext: Boolean,
    onToggle: () -> Unit,
    onStartWork: () -> Unit,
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
            onClick = { onSeekBy(-10_000L) },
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
                .background(if (active || hasStreams) colors.crimson else colors.surface2)
                .semantics {
                    contentDescription = when {
                        isEnded -> "重播"
                        isPlaying -> "暂停"
                        else -> "播放"
                    }
                }
                .clickable(enabled = active || hasStreams, role = Role.Button) {
                    if (active) onToggle() else onStartWork()
                },
            contentAlignment = Alignment.Center,
        ) {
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
            imageVector = Icons.Filled.Forward30,
            label = "前进30秒",
            enabled = canSeekForward,
            onClick = { onSeekBy(30_000L) },
        )
    }
}

@Composable
private fun AudioPanelFooterRow(
    active: Boolean,
    speed: Float,
    errorText: String?,
    trackCount: Int,
    onSpeed: (Float) -> Unit,
    onOpenPlaylist: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "倍速 ×${trimSpeed(speed)}" + (errorText?.let { " · $it" } ?: ""),
            style = MaterialTheme.typography.labelSmall,
            color = if (errorText != null) colors.crimson else colors.inkTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .clip(RavenShapes.PillShape)
                .clickable(enabled = active, role = Role.Button) { onSpeed(speed) }
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
        if (trackCount > 0) {
            Row(
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .background(colors.surface2)
                    .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
                    .clickable(role = Role.Button, onClickLabel = "播放列表") { onOpenPlaylist() }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "播放列表（$trackCount）",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.inkPrimary,
                )
            }
        }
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

private fun trimSpeed(speed: Float): String {
    val rounded = kotlin.math.round(speed * 100f) / 100f
    return if (rounded % 1f == 0f) rounded.toInt().toString() else rounded.toString()
}
