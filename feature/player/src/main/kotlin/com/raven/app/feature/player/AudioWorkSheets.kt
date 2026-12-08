@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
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
    onDismiss: () -> Unit,
) {
    var selectedFolder by remember(folders) { mutableStateOf(resolveDefaultAudioFolder(folders)) }
    val visibleTracks = remember(tracks, selectedFolder) {
        filterAudioTracks(tracks, selectedFolder)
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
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
