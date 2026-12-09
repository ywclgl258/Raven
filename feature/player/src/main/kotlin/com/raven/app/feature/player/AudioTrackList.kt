package com.raven.app.feature.player

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.playback.AudioRepeatMode
import com.raven.app.core.media.playback.AudioSleepTimerState
import kotlin.math.abs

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
    var selectedFolder by remember(folders) { mutableStateOf(resolveDefaultAudioFolder(folders)) }
    val visibleTracks = remember(tracks, selectedFolder) {
        filterAudioTracks(tracks, selectedFolder)
    }
    val motionReduced = LocalMotionReduced.current
    val visiblePos = visibleTracks.indexOfFirst { it.index == activeIndex }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (visiblePos - 1).coerceAtLeast(0))
    var lastFollowedPos by rememberSaveable { mutableIntStateOf(visiblePos) }
    LaunchedEffect(visiblePos, motionReduced) {
        if (visiblePos < 0 || visiblePos == lastFollowedPos) return@LaunchedEffect
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == visiblePos }) {
            val scrollIndex = (visiblePos - 1).coerceAtLeast(0)
            if (motionReduced || lastFollowedPos < 0) {
                listState.scrollToItem(scrollIndex)
            } else {
                listState.animateScrollToItem(scrollIndex)
            }
        }
        lastFollowedPos = visiblePos
    }
    Column(modifier = modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
        AudioPlaylistHeader(
            trackCount = tracks.size,
            activeIndex = activeIndex,
            resumeTrackIndex = resumeTrackIndex,
            visibleCount = visibleTracks.size,
        )
        if (folders.size >= 2) {
            Spacer(modifier = Modifier.height(8.dp))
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
    visibleCount: Int = trackCount,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (visibleCount == trackCount) {
                "音轨列表（$trackCount）"
            } else {
                "音轨（$visibleCount / $trackCount）"
            },
            style = MaterialTheme.typography.titleMedium.tabular(),
            fontWeight = FontWeight.SemiBold,
            color = colors.inkPrimary,
        )
        Spacer(modifier = Modifier.weight(1f))
        val positionLabel = when {
            activeIndex in 0 until trackCount -> "第 ${activeIndex + 1} / $trackCount 轨"
            resumeTrackIndex != null && resumeTrackIndex in 0 until trackCount ->
                "上次听到第 ${resumeTrackIndex + 1} 轨"
            else -> null
        }
        if (positionLabel != null) {
            Text(
                text = positionLabel,
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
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
    modifier: Modifier = Modifier,
) {
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RavenShapes.ControlShape)
            .background(audioTrackContainerColor(active, isResumeMark, colors))
            .border(
                width = 0.5.dp,
                color = audioTrackBorderColor(active, isResumeMark, colors),
                shape = RavenShapes.ControlShape,
            )
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClickLabel = "播放音轨 ${track.index + 1}",
            ) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (active) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(18.dp)
                    .clip(RavenShapes.PillShape)
                    .background(colors.crimson),
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        AudioTrackLeadingIndicator(track, active, isPlaying, isResumeMark)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (active || isResumeMark) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) colors.crimsonText else colors.inkPrimary,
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
        AudioTrackBadges(track, active, isResumeMark)
    }
}

@Composable
private fun AudioTrackBadges(track: AudioTrackEntry, active: Boolean, isResumeMark: Boolean) {
    val colors = LocalRavenColors.current
    if (isResumeMark) {
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = "上次听到",
            style = MaterialTheme.typography.labelSmall,
            color = colors.crimsonText,
            modifier = Modifier
                .clip(RavenShapes.BadgeShape)
                .background(colors.crimson.copy(alpha = 0.14f))
                .padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
    if (track.quality.isNotBlank()) {
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = track.quality,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) colors.crimsonText else colors.inkTertiary,
            modifier = Modifier
                .clip(RavenShapes.BadgeShape)
                .background(colors.surface2)
                .padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun AudioTrackLeadingIndicator(
    track: AudioTrackEntry,
    active: Boolean,
    isPlaying: Boolean,
    isResumeMark: Boolean,
) {
    val colors = LocalRavenColors.current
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
                color = if (isResumeMark) colors.crimsonText else colors.inkTertiary,
            )
        }
    }
}

private fun audioTrackContainerColor(active: Boolean, isResumeMark: Boolean, colors: RavenExtendedColors): Color =
    when {
        active -> colors.surface2
        isResumeMark -> colors.surface1
        else -> colors.surface1.copy(alpha = 0.72f)
    }

private fun audioTrackBorderColor(active: Boolean, isResumeMark: Boolean, colors: RavenExtendedColors): Color =
    when {
        active -> colors.crimson.copy(alpha = 0.35f)
        isResumeMark -> colors.crimson.copy(alpha = 0.25f)
        else -> colors.hairline
    }

@Composable
internal fun AudioPanelFooterRow(
    repeatMode: AudioRepeatMode,
    shuffleMode: Boolean,
    speed: Float,
    sleepTimer: AudioSleepTimerState,
    trackCount: Int,
    onCycleRepeatMode: () -> Unit,
    onToggleShuffle: () -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenSleepTimerSheet: () -> Unit,
    onOpenPlaylist: () -> Unit,
) {
    val repeatIcon = when (repeatMode) {
        AudioRepeatMode.SEQUENTIAL -> RavenIcons.AutoMirrored.PlaylistPlay
        AudioRepeatMode.REPEAT_ALL -> RavenIcons.Outlined.Repeat
        AudioRepeatMode.REPEAT_ONE -> RavenIcons.Outlined.RepeatOne
    }
    val repeatShortLabel = when (repeatMode) {
        AudioRepeatMode.SEQUENTIAL -> "顺序"
        AudioRepeatMode.REPEAT_ALL -> "循环"
        AudioRepeatMode.REPEAT_ONE -> "单曲"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AudioUtilityPill(
            icon = repeatIcon,
            label = repeatShortLabel,
            highlighted = repeatMode != AudioRepeatMode.SEQUENTIAL,
            onClickLabel = "切换播放模式，当前${repeatMode.label}",
            onClick = onCycleRepeatMode,
        )
        AudioUtilityPill(
            icon = RavenIcons.Outlined.Shuffle,
            label = "随机",
            highlighted = shuffleMode,
            onClickLabel = if (shuffleMode) "关闭随机播放，恢复原序" else "开启随机播放",
            onClick = onToggleShuffle,
        )
        AudioUtilityPill(
            icon = RavenIcons.Outlined.Speed,
            label = formatAudioSpeedLabel(speed),
            highlighted = abs(speed - 1.0f) >= 0.01f,
            onClickLabel = "调节播放倍速",
            onClick = onOpenSpeedSheet,
        )
        AudioUtilityPill(
            icon = if (sleepTimer.isActive) RavenIcons.Filled.Bedtime else RavenIcons.Outlined.Bedtime,
            label = if (sleepTimer.isActive) sleepTimer.formattedRemaining else "定时",
            highlighted = sleepTimer.isActive,
            onClickLabel = "设置睡眠定时",
            onClick = onOpenSleepTimerSheet,
        )
        if (trackCount > 0) {
            AudioUtilityPill(
                icon = RavenIcons.AutoMirrored.QueueMusic,
                label = "$trackCount",
                highlighted = false,
                onClickLabel = "打开播放列表",
                onClick = onOpenPlaylist,
            )
        }
    }
}
