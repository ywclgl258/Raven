package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.playback.AudioPlaybackState

/**
 * 快速控制面板内嵌的紧凑音轨列表：默认只展示基础音频目录（当前播放轨所在目录），
 * 顶部目录芯片可一键切换到其他目录；点击任意音轨立即切换播放。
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
            // Inline chips stay in the sheet's own window: a nested modal RavenMenu sheet inside
            // the already-modal quick sheet breaks touch routing after the folder changes.
            AudioFolderFilterRow(
                tracks = tracks,
                folders = folders,
                selectedFolder = selectedFolder,
                onSelectFolder = { selectedFolder = it },
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f),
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
    val rowBackground = if (active) colors.surface2 else colors.surface1.copy(alpha = 0.55f)
    val rowModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 44.dp)
        .clip(RavenShapes.ControlShape)
        .background(rowBackground)
        .then(
            if (active) {
                Modifier.border(0.5.dp, colors.crimson.copy(alpha = 0.35f), RavenShapes.ControlShape)
            } else {
                Modifier
            },
        )
        .ravenSpringPress(interactionSource = interactionSource)
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            role = Role.Button,
            onClickLabel = "播放第 ${index + 1} 轨",
            onClick = onClick,
        )
        .padding(horizontal = 10.dp, vertical = 9.dp)

    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (active) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(16.dp)
                    .clip(RavenShapes.PillShape)
                    .background(colors.crimson),
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Box(
            modifier = Modifier.width(24.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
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
            color = if (active) colors.crimsonText else colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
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
