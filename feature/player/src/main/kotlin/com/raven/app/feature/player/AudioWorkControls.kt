package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.playback.AudioRepeatMode
import com.raven.app.core.media.playback.AudioSleepTimerState
import kotlin.math.abs

internal const val AUDIO_SEEK_STEP_MS: Long = 10_000L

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
internal fun AudioPanelFooterRow(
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
        AudioRepeatMode.SEQUENTIAL -> RavenIcons.AutoMirrored.PlaylistPlay
        AudioRepeatMode.REPEAT_ALL -> RavenIcons.Outlined.Repeat
        AudioRepeatMode.REPEAT_ONE -> RavenIcons.Outlined.RepeatOne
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
        Spacer(modifier = Modifier.weight(1f))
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

@Composable
private fun AudioUtilityPill(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    onClickLabel: String,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val contentColor = if (highlighted) colors.crimson else colors.inkSecondary
        Row(
            modifier = Modifier
                // 48 dp 最小触控热区：外层承接点击，内层视觉胶囊保持紧凑
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .clip(RavenShapes.PillShape)
                .background(if (highlighted) colors.crimson.copy(alpha = 0.12f) else colors.surface2)
                .border(
                    width = 0.5.dp,
                    color = if (highlighted) colors.crimson.copy(alpha = 0.35f) else colors.hairline,
                    shape = RavenShapes.PillShape,
                )
                .ravenSpringPress(interactionSource = interactionSource)
                .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button, onClickLabel = onClickLabel) {
                    feedback.perform(RavenFeedbackEffect.TAP)
                    onClick()
                }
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
internal fun AudioWorkSecondaryActions(
    onOpenShelfPicker: () -> Unit = {},
    onStopPlayback: () -> Unit = {},
    onOpenDownloads: (() -> Unit)? = null,
    onOpenPlaylist: () -> Unit = {},
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RavenIconButton(
            onClick = onOpenShelfPicker,
            contentDescription = "加入片单",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.CollectionsBookmark,
                contentDescription = null,
                tint = colors.inkPrimary,
            )
        }
        RavenIconButton(
            onClick = onStopPlayback,
            contentDescription = "停止音声播放",
        ) {
            Icon(
                imageVector = RavenIcons.Filled.StopCircle,
                contentDescription = null,
                tint = colors.inkSecondary,
            )
        }
        if (onOpenDownloads != null) {
            RavenIconButton(
                onClick = onOpenDownloads,
                contentDescription = stringResource(R.string.audio_download_title),
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.Download,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        }
        RavenIconButton(
            onClick = onOpenPlaylist,
            contentDescription = "打开播放列表",
        ) {
            Icon(
                imageVector = RavenIcons.AutoMirrored.QueueMusic,
                contentDescription = null,
                tint = colors.inkPrimary,
            )
        }
    }
}
