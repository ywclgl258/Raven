@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular

@Composable
internal fun AudioPlaylistSheet(
    tracks: List<AudioTrackEntry>,
    folders: List<String>,
    activeIndex: Int,
    resumeTrackIndex: Int?,
    isPlaying: Boolean,
    onSelect: (Int) -> Unit,
    onMoveTrack: (Int, Int) -> Unit,
    onRemoveTrack: (Int) -> Unit,
    onDismiss: () -> Unit,
    queueCount: Int? = null,
    onOpenQueueEdit: (() -> Unit)? = null,
    editable: Boolean = true,
) {
    var selectedFolder by remember(folders) { mutableStateOf(resolveDefaultAudioFolder(folders)) }
    var editing by rememberSaveable { mutableStateOf(false) }
    val visibleTracks = remember(tracks, selectedFolder) {
        filterAudioTracks(tracks, selectedFolder)
    }
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "播放列表（${tracks.size}）",
        subtitle = when {
            editing -> "长按拖动排序 · 右侧删除音轨"
            activeIndex in tracks.indices -> "当前第 ${activeIndex + 1} 轨 · 点击任意音轨立即切换播放"
            else -> "点击任意音轨开始播放"
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AudioPlaylistToolbar(
                editing = editing,
                canEdit = editable && tracks.size > 1 && selectedFolder == null,
                queueCount = queueCount,
                onToggleEdit = { editing = !editing },
                onOpenQueueEdit = onOpenQueueEdit,
            )
            if (folders.size >= 2 && !editing) {
                AudioFolderFilterRow(
                    tracks = tracks,
                    folders = folders,
                    selectedFolder = selectedFolder,
                    onSelectFolder = { selectedFolder = it },
                )
            }
            if (editing) {
                AudioPlaylistEditList(
                    tracks = tracks,
                    activeIndex = activeIndex,
                    isPlaying = isPlaying,
                    onSelect = onSelect,
                    onMove = onMoveTrack,
                    onRemove = onRemoveTrack,
                )
            } else {
                AudioPlaylistReadOnlyList(
                    visibleTracks = visibleTracks,
                    activeIndex = activeIndex,
                    resumeTrackIndex = resumeTrackIndex,
                    isPlaying = isPlaying,
                    showFolder = selectedFolder == null,
                    onSelect = onSelect,
                )
            }
        }
    }
}

@Composable
private fun AudioPlaylistToolbar(
    editing: Boolean,
    canEdit: Boolean,
    queueCount: Int?,
    onToggleEdit: () -> Unit,
    onOpenQueueEdit: (() -> Unit)?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (queueCount != null && onOpenQueueEdit != null) {
            RavenFilterChip(
                label = "书架队列 ($queueCount)",
                selected = false,
                onClick = onOpenQueueEdit,
            )
        }
        if (canEdit) {
            RavenTextButton(
                text = if (editing) "完成" else "编辑音轨",
                onClick = onToggleEdit,
                size = RavenButtonSize.Small,
            )
        }
    }
}

@Composable
private fun AudioPlaylistEditList(
    tracks: List<AudioTrackEntry>,
    activeIndex: Int,
    isPlaying: Boolean,
    onSelect: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
) {
    val colors = LocalRavenColors.current
    AudioReorderList(
        items = tracks,
        onMove = onMove,
        modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
    ) { _, track, handle ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            AudioTrackRowItem(
                track = track,
                active = track.index == activeIndex,
                isPlaying = isPlaying,
                onClick = { onSelect(track.index) },
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = RavenIcons.Outlined.SwapVert,
                contentDescription = "拖动排序",
                tint = colors.inkTertiary,
                modifier = handle.size(28.dp).padding(horizontal = 2.dp),
            )
            RavenIconButton(onClick = { onRemove(track.index) }, contentDescription = "移除音轨") {
                Icon(RavenIcons.Outlined.Delete, contentDescription = null, tint = colors.inkTertiary)
            }
        }
    }
}

@Composable
private fun AudioPlaylistReadOnlyList(
    visibleTracks: List<AudioTrackEntry>,
    activeIndex: Int,
    resumeTrackIndex: Int?,
    isPlaying: Boolean,
    showFolder: Boolean,
    onSelect: (Int) -> Unit,
) {
    val initialPos = remember(visibleTracks, activeIndex) {
        visibleTracks.indexOfFirst { it.index == activeIndex }.let { if (it >= 0) (it - 1).coerceAtLeast(0) else 0 }
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialPos)
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        items(items = visibleTracks, key = { it.index }) { track ->
            AudioTrackRowItem(
                track = track,
                active = track.index == activeIndex,
                isResumeMark = activeIndex < 0 && track.index == resumeTrackIndex,
                isPlaying = isPlaying,
                showFolder = showFolder,
                onClick = { onSelect(track.index) },
            )
        }
    }
}

/** 音声目录筛选芯片条：多版本/多目录（如 SE有 / SE無 / 特典）一键切换。 */
@Composable
internal fun AudioFolderFilterRow(
    tracks: List<AudioTrackEntry>,
    folders: List<String>,
    selectedFolder: String?,
    onSelectFolder: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "folder_all") {
            RavenFilterChip(
                label = "全部 (${tracks.size})",
                selected = selectedFolder == null,
                onClick = { onSelectFolder(null) },
            )
        }
        items(items = folders, key = { "folder_$it" }) { folder ->
            val count = tracks.count { it.folder == folder }
            RavenFilterChip(
                label = "$folder ($count)",
                selected = selectedFolder == folder,
                onClick = { onSelectFolder(folder) },
            )
        }
    }
}
