package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.playback.AudioPlaybackState

/**
 * 快速控制面板内嵌的紧凑音轨列表：默认只展示基础音频目录（当前播放轨所在目录），
 * 顶部胶囊可一键切换到其他目录；点击任意音轨立即切换播放。
 */
@Composable
internal fun AudioQuickTrackList(
    state: AudioPlaybackState,
    onSelectTrack: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tracks = remember(state.trackLabels) {
        state.trackLabels.mapIndexed { index, label -> parseAudioTrackEntry(index, label, quality = "") }
    }
    val folders = remember(tracks) { tracks.mapNotNullTo(linkedSetOf()) { it.folder }.toList() }
    val activeFolder = tracks.getOrNull(state.currentTrackIndex)?.folder
    var selectedFolder by remember(state.compositeKey, folders, activeFolder) {
        mutableStateOf(activeFolder ?: resolveDefaultAudioFolder(folders))
    }
    val visibleTracks = remember(tracks, selectedFolder) { filterAudioTracks(tracks, selectedFolder) }
    val visibleActivePos = visibleTracks.indexOfFirst { it.index == state.currentTrackIndex }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = (visibleActivePos - 1).coerceAtLeast(0),
    )
    Column(modifier = modifier.fillMaxWidth()) {
        if (folders.size >= 2) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AudioFolderMenu(
                    folders = folders,
                    selectedFolder = selectedFolder,
                    trackCount = tracks.size,
                    onSelectFolder = { selectedFolder = it },
                )
                Text(
                    text = audioFolderSummary(selectedFolder, visibleTracks.size),
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = LocalRavenColors.current.inkTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(items = visibleTracks, key = { it.index }) { track ->
                AudioQuickTrackRow(
                    index = track.index,
                    label = track.title,
                    active = track.index == state.currentTrackIndex,
                    isPlaying = state.isPlaying,
                    onClick = { onSelectTrack(track.index) },
                )
            }
        }
    }
}

@Composable
private fun AudioQuickTrackRow(
    index: Int,
    label: String,
    active: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val interactionSource = remember { MutableInteractionSource() }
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
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClickLabel = "播放第 ${index + 1} 轨",
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(modifier = Modifier.width(26.dp), verticalAlignment = Alignment.CenterVertically) {
            if (active) {
                RavenMorphIcon(
                    glyph = if (isPlaying) RavenMorphIcons.VolumeOn else RavenMorphIcons.Play,
                    size = 14.dp,
                    tint = colors.crimson,
                )
            } else {
                Text(
                    text = (index + 1).toString().padStart(2, '0'),
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = colors.inkTertiary,
                )
            }
        }
        Text(
            text = label.ifBlank { "音轨 ${index + 1}" },
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) colors.crimson else colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (active) {
            RavenMorphIcon(
                glyph = RavenMorphIcons.VolumeOn,
                size = 14.dp,
                tint = colors.crimson.copy(alpha = 0.65f),
            )
        }
    }
}

/** 从快速控制面板打开的完整播放列表 Sheet（含目录筛选）。 */
@Composable
internal fun AudioQuickPlaylistSheet(
    state: AudioPlaybackState,
    onDismiss: () -> Unit,
    onSelectTrack: (Int) -> Unit,
) {
    val tracks = remember(state.trackLabels) {
        state.trackLabels.mapIndexed { index, label -> parseAudioTrackEntry(index, label, quality = "") }
    }
    AudioPlaylistSheet(
        tracks = tracks,
        folders = tracks.mapNotNullTo(linkedSetOf()) { it.folder }.toList(),
        activeIndex = state.currentTrackIndex,
        resumeTrackIndex = null,
        isPlaying = state.isPlaying,
        onSelect = { index ->
            onSelectTrack(index)
            onDismiss()
        },
        onMoveTrack = { _, _ -> },
        onRemoveTrack = {},
        editable = false,
        onDismiss = onDismiss,
    )
}
