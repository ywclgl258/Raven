package com.raven.app.feature.player

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.model.MediaItem

internal fun LazyListScope.audioCompactTrackList(
    ui: AudioWorkUiState,
    onSelectTrack: (Int) -> Unit,
    item: MediaItem?,
    tracks: List<AudioTrackEntry>,
    folders: List<String>,
    visibleTracks: List<AudioTrackEntry>,
    activeIndex: Int,
    isPlaying: Boolean,
    selectedFolderState: MutableState<String?>,
) {
    var selectedFolder by selectedFolderState
    if (tracks.isNotEmpty()) {
        item(key = "playlist_header") {
            AudioPlaylistHeader(
                trackCount = tracks.size,
                activeIndex = activeIndex,
                resumeTrackIndex = ui.savedResume?.trackIndex,
                visibleCount = visibleTracks.size,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        if (folders.size >= 2) {
            item(key = "playlist_folders") {
                AudioFolderFilterRow(
                    tracks = tracks,
                    folders = folders,
                    selectedFolder = selectedFolder,
                    onSelectFolder = { selectedFolder = it },
                )
            }
        }
        items(items = visibleTracks, key = { "track_${it.index}" }) { track ->
            AudioTrackRowItem(
                track = track,
                active = track.index == activeIndex,
                isResumeMark = activeIndex !in tracks.indices && track.index == ui.savedResume?.trackIndex,
                isPlaying = isPlaying,
                showFolder = selectedFolder == null,
                onClick = { onSelectTrack(track.index) },
            )
        }
    }
}
