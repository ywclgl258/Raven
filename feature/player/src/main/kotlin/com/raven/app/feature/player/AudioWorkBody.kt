package com.raven.app.feature.player

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import com.raven.app.core.designsystem.component.RavenLoadingSkeleton
import com.raven.app.core.designsystem.component.RavenWorkErrorState
import com.raven.app.core.designsystem.component.RavenWorkDetailLayout
import com.raven.app.core.designsystem.component.RavenWorkDetailList
import com.raven.app.core.designsystem.component.RavenWorkLoading
import com.raven.app.core.designsystem.component.ravenWorkSections
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.model.WorkSection
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun AudioWorkBody(
    actions: AudioWorkActions,
    onOpenTag: (TagRef) -> Unit,
    onOpenAuthor: (AuthorRef) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    ui: AudioWorkUiState,
    playbackProgress: StateFlow<AudioProgressSnapshot>,
    layout: RavenWorkDetailLayout,
    onOpenSheet: (AudioWorkSheet) -> Unit,
    canDownloadAudio: Boolean,
    onLongPressTag: (TagRef) -> Unit = {},
    onLongPressAuthor: (AuthorRef) -> Unit = {},
) {
    when {
        ui.isLoading && ui.detail == null -> RavenWorkLoading(
            layout = layout,
            placeholderItem = ui.placeholderItem,
            coverAspectRatio = 1.25f,
            coverContentScale = ContentScale.Fit,
        )
        ui.loadError != null && ui.detail == null -> RavenWorkErrorState(
            item = ui.placeholderItem,
            title = "无法加载音声作品",
            message = ui.loadError.orEmpty(),
            onRetry = actions.transport.reload,
        )
        else -> BoxWithConstraints(Modifier.fillMaxSize()) {
            val panelLimit = maxHeight * 0.7f
            Column(Modifier.fillMaxSize()) {
                AudioWorkContent(
                    ui, actions, layout, onOpenTag, onOpenAuthor, onOpenMedia, onOpenSheet, canDownloadAudio,
                    onLongPressTag = onLongPressTag,
                    onLongPressAuthor = onLongPressAuthor,
                    modifier = Modifier.weight(1f),
                )
                if (ui.canControlPlayback) AudioPlaybackPanel(
                    ui = ui,
                    playbackProgress = playbackProgress,
                    actions = AudioPanelActions(
                        onPrimaryPlayPause = actions.transport.playPrimaryAction,
                        onSeekTo = actions.transport.seekTo,
                        onSeekBy = actions.transport.seekBy,
                        onPrevTrack = actions.transport.skipToPreviousTrack,
                        onNextTrack = actions.transport.skipToNextTrack,
                        onCycleRepeatMode = actions.transport.cycleRepeatMode,
                        onToggleShuffle = actions.transport.toggleShuffle,
                        onOpenSpeedSheet = { onOpenSheet(AudioWorkSheet.Speed) },
                        onOpenSleepTimerSheet = { onOpenSheet(AudioWorkSheet.SleepTimer) },
                        onOpenPlaylist = { onOpenSheet(AudioWorkSheet.Playlist) },
                        onRetryPlayback = actions.playback.retryPlayback,
                    ),
                    modifier = Modifier.heightIn(max = panelLimit),
                )
            }
        }
    }
}

@Composable
private fun AudioWorkContent(
    ui: AudioWorkUiState,
    actions: AudioWorkActions,
    layout: RavenWorkDetailLayout,
    onOpenTag: (TagRef) -> Unit,
    onOpenAuthor: (AuthorRef) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    onOpenSheet: (AudioWorkSheet) -> Unit,
    canDownloadAudio: Boolean,
    modifier: Modifier,
    onLongPressTag: (TagRef) -> Unit = {},
    onLongPressAuthor: (AuthorRef) -> Unit = {},
) {
    val transport = actions.transport
    val isPlaying = ui.isLoadedWorkActive && ui.playback?.isPlaying == true
    val supplementary = remember(ui.detail, ui.workLayout, onOpenMedia) {
        audioSections(ui.detail, ui.workLayout, onOpenMedia)
    }
    val folders = ui.trackFolders
    val selectedFolderState = remember(ui.resolvedCompositeKey, folders) {
        mutableStateOf(resolveDefaultAudioFolder(folders))
    }
    val selectedFolder by selectedFolderState
    val visibleTracks = remember(ui.tracks, selectedFolder) { filterAudioTracks(ui.tracks, selectedFolder) }
    RavenWorkDetailList(
        layout = layout,
        modifier = modifier,
        overview = {
            AudioWorkOverview(
                ui, actions, onOpenTag, onOpenAuthor, onOpenSheet, canDownloadAudio,
                onLongPressTag = onLongPressTag,
                onLongPressAuthor = onLongPressAuthor,
            )
            if (layout.twoPane) {
                supplementary.forEach { (section, content) -> key(section) { content() } }
            }
        },
        wideBody = {
            if (ui.isLoading && !ui.canControlPlayback) {
                RavenLoadingSkeleton()
            } else AudioTrackListPane(
                tracks = ui.tracks,
                folders = ui.trackFolders,
                activeIndex = ui.activeTrackIndex,
                resumeTrackIndex = ui.savedResume?.trackIndex,
                isPlaying = isPlaying,
                onSelect = transport.selectTrack,
                modifier = Modifier.fillMaxSize(),
            )
        },
    ) {
        val sections = supplementary.map { (section, content) ->
            val render: LazyListScope.() -> Unit = { item(key = section.name, contentType = section) { content() } }
            section to render
        }
        ravenWorkSections(
            ui.workLayout,
            WorkSection.TRACKS to {
                audioCompactTrackList(ui, transport.selectTrack, visibleTracks, isPlaying, selectedFolderState)
            },
            *sections.toTypedArray(),
        )
    }
}

private fun audioSections(
    detail: VideoDetail?,
    layout: WorkLayout,
    onOpenMedia: (MediaItem) -> Unit,
): Map<WorkSection, @Composable () -> Unit> = buildMap {
    val comments = detail?.comments.orEmpty()
    val related = detail?.related.orEmpty()
    layout.sections(WorkSection.COMMENTS, WorkSection.RELATED).forEach { section ->
        if (section == WorkSection.COMMENTS && comments.isNotEmpty()) put(section) { AudioCommentsSection(comments) }
        if (section == WorkSection.RELATED && related.isNotEmpty()) put(section) { AudioRelatedRow(related, onOpenMedia) }
    }
}

private fun LazyListScope.audioCompactTrackList(
    ui: AudioWorkUiState,
    onSelectTrack: (Int) -> Unit,
    visibleTracks: List<AudioTrackEntry>,
    isPlaying: Boolean,
    selectedFolderState: MutableState<String?>,
) {
    val tracks = ui.tracks
    val folders = ui.trackFolders
    val activeIndex = ui.activeTrackIndex
    var selectedFolder by selectedFolderState
    if (tracks.isNotEmpty()) {
        item(key = "playlist_header", contentType = "playlist_header") {
            AudioPlaylistHeader(
                trackCount = tracks.size,
                activeIndex = activeIndex,
                resumeTrackIndex = ui.savedResume?.trackIndex,
                visibleCount = visibleTracks.size,
            )
        }
        if (folders.size >= 2) {
            item(key = "playlist_folders", contentType = "playlist_folders") {
                AudioFolderFilterRow(
                    tracks = tracks,
                    folders = folders,
                    selectedFolder = selectedFolder,
                    onSelectFolder = { selectedFolder = it },
                )
            }
        }
        items(items = visibleTracks, key = { "track_${it.index}" }, contentType = { "track" }) { track ->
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
