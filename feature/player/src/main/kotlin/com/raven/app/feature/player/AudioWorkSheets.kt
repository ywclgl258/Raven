@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenFilterChip

@Composable
internal fun AudioPlaylistSheet(
    tracks: List<AudioTrackEntry>,
    folders: List<String>,
    activeIndex: Int,
    resumeTrackIndex: Int?,
    isPlaying: Boolean,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedFolder by remember(folders) { mutableStateOf<String?>(null) }
    val visibleTracks = remember(tracks, selectedFolder) {
        if (selectedFolder == null) tracks else tracks.filter { it.folder == selectedFolder }
    }
    val initialVisiblePos = remember(visibleTracks, activeIndex) {
        visibleTracks.indexOfFirst { it.index == activeIndex }.let { idx ->
            if (idx >= 0) (idx - 1).coerceAtLeast(0) else 0
        }
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialVisiblePos)

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = "播放列表（${tracks.size}）",
        subtitle = if (activeIndex in tracks.indices) {
            "当前第 ${activeIndex + 1} 轨 · 点击任意音轨立即切换播放"
        } else {
            "点击任意音轨开始播放"
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (folders.size >= 2) {
                AudioFolderFilterRow(
                    tracks = tracks,
                    folders = folders,
                    selectedFolder = selectedFolder,
                    onSelectFolder = { selectedFolder = it },
                )
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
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
