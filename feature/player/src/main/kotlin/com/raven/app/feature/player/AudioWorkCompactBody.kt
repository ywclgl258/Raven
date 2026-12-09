package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef

@Composable
internal fun AudioWorkCompactBody(
    ui: AudioWorkUiState,
    listState: LazyListState,
    topContentInset: Dp,
    ambientTint: Color?,
    canDownloadAudio: Boolean,
    onPrimaryPlayPause: () -> Unit,
    onRestartFromBeginning: () -> Unit,
    onOpenSheet: (AudioWorkSheet) -> Unit,
    onOpenLyrics: () -> Unit,
    onSelectTrack: (Int) -> Unit,
    onSearchQuery: (String) -> Unit,
    onTagClick: (TagRef) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
) {
    val tracks = ui.tracks
    val folders = ui.trackFolders
    val selectedFolderState = remember(ui.resolvedCompositeKey, folders) {
        mutableStateOf(resolveDefaultAudioFolder(folders))
    }
    var selectedFolder by selectedFolderState
    val visibleTracks = remember(tracks, selectedFolder) {
        filterAudioTracks(tracks, selectedFolder)
    }
    val activeIndex = ui.activeTrackIndex
    val isPlaying = ui.isLoadedWorkActive && (ui.playback?.isPlaying == true)
    val item = ui.detail?.item
    val tags = collectAudioDisplayTags(ui)

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topContentInset + 14.dp,
            bottom = RavenSpacing.PageBottom + AUDIO_PLAYBACK_PANEL_CLEARANCE,
        ),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        audioCompactHeader(ui, onPrimaryPlayPause, ambientTint)
        item(key = "creators") {
            AudioCreatorChips(ui = ui, onSearchQuery = onSearchQuery, centered = true)
        }
        item(key = "primary_actions") {
            AudioPrimaryActionBar(
                ui = ui,
                onPrimaryPlayPause = onPrimaryPlayPause,
                onRestartFromBeginning = onRestartFromBeginning,
            )
        }
        item(key = "detail_actions") {
            AudioWorkDetailActionBar(
                ui = ui,
                canDownloadAudio = canDownloadAudio,
                onOpenSheet = onOpenSheet,
                onOpenLyrics = onOpenLyrics,
            )
        }
        audioCompactTrackList(
            ui, onSelectTrack, item, tracks, folders, visibleTracks, activeIndex, isPlaying,
            selectedFolderState,
        )
        audioCompactMetadata(ui, onTagClick, onOpenMedia, item, tags)
    }
}
