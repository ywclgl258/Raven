package com.raven.app.feature.player

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenErrorState
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef

@Composable
internal fun AudioWorkBody(
    actions: AudioWorkActions,
    onOpenSearch: (String) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    ui: AudioWorkUiState,
    compactListState: LazyListState,
    wideLeftScrollState: ScrollState,
    topBarClearance: Dp,
    effectiveAmbientTint: Color?,
    isWide: Boolean,
    activeSheetState: MutableState<AudioWorkSheet?>,
    canDownloadAudio: Boolean,
) {
    val colors = LocalRavenColors.current
    var activeSheet by activeSheetState
    when {
        ui.isLoading -> Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topBarClearance),
            contentAlignment = Alignment.Center,
        ) {
            RavenCircularProgress(color = colors.crimson)
        }
        ui.loadError != null && ui.detail == null -> RavenErrorState(
            title = "无法加载音声作品",
            message = ui.loadError.orEmpty(),
            onRetry = actions.transport.reload,
            modifier = Modifier.fillMaxSize().padding(top = topBarClearance),
        )
        else -> Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                AudioAdaptiveBody(
                    actions, onOpenSearch, onOpenMedia, ui, compactListState, wideLeftScrollState,
                    topBarClearance, effectiveAmbientTint, isWide, canDownloadAudio,
                    onOpenSheet = { activeSheet = it },
                )
            }
            AudioPlaybackPanel(
                ui = ui,
                onPrimaryPlayPause = actions.transport.playPrimaryAction,
                onSeekTo = actions.transport.seekTo,
                onSeekBy = actions.transport.seekBy,
                onPrevTrack = actions.transport.skipToPreviousTrack,
                onNextTrack = actions.transport.skipToNextTrack,
                onCycleRepeatMode = actions.transport.cycleRepeatMode,
                onToggleShuffle = actions.transport.toggleShuffle,
                onOpenSpeedSheet = { activeSheet = AudioWorkSheet.Speed },
                onOpenSleepTimerSheet = { activeSheet = AudioWorkSheet.SleepTimer },
                onOpenPlaylist = { activeSheet = AudioWorkSheet.Playlist },
                onRetryPlayback = actions.playback.retryPlayback,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@Composable
private fun ColumnScope.AudioAdaptiveBody(
    actions: AudioWorkActions,
    onOpenSearch: (String) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
    ui: AudioWorkUiState,
    compactListState: LazyListState,
    wideLeftScrollState: ScrollState,
    topBarClearance: Dp,
    effectiveAmbientTint: Color?,
    isWide: Boolean,
    canDownloadAudio: Boolean,
    onOpenSheet: (AudioWorkSheet) -> Unit,
) {
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth(),
    ) {
        val tagClickHandler: (TagRef) -> Unit = { tag ->
            onOpenSearch(tag.slug.ifBlank { tag.label })
        }
        if (isWide) {
            AudioWorkWideBody(
                ui = ui,
                leftScrollState = wideLeftScrollState,
                topContentInset = topBarClearance,
                ambientTint = effectiveAmbientTint,
                canDownloadAudio = canDownloadAudio,
                onPrimaryPlayPause = actions.transport.playPrimaryAction,
                onRestartFromBeginning = actions.transport.restartFromBeginning,
                onOpenSheet = onOpenSheet,
                onOpenLyrics = actions.transport.openLyrics,
                onSelectTrack = actions.transport.selectTrack,
                onSearchQuery = onOpenSearch,
                onTagClick = tagClickHandler,
                onOpenMedia = onOpenMedia,
            )
        } else {
            AudioWorkCompactBody(
                ui = ui,
                listState = compactListState,
                topContentInset = topBarClearance,
                ambientTint = effectiveAmbientTint,
                canDownloadAudio = canDownloadAudio,
                onPrimaryPlayPause = actions.transport.playPrimaryAction,
                onRestartFromBeginning = actions.transport.restartFromBeginning,
                onOpenSheet = onOpenSheet,
                onOpenLyrics = actions.transport.openLyrics,
                onSelectTrack = actions.transport.selectTrack,
                onSearchQuery = onOpenSearch,
                onTagClick = tagClickHandler,
                onOpenMedia = onOpenMedia,
            )
        }
    }
}

@Composable
private fun AudioWorkCompactBody(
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

private fun LazyListScope.audioCompactTrackList(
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

@Composable
private fun AudioCoverAndMetadata(
    ui: AudioWorkUiState,
    ambientTint: Color?,
    canDownloadAudio: Boolean,
    onPrimaryPlayPause: () -> Unit,
    onRestartFromBeginning: () -> Unit,
    onOpenSheet: (AudioWorkSheet) -> Unit,
    onOpenLyrics: () -> Unit,
    onSearchQuery: (String) -> Unit,
    onTagClick: (TagRef) -> Unit,
    onOpenMedia: (MediaItem) -> Unit,
) {
    val tags = collectAudioDisplayTags(ui)
    AudioWorkCover(
        coverUrl = ui.detail?.item?.coverUrl ?: ui.route.coverUrl,
        siteId = ui.siteId,
        title = ui.detail?.item?.title ?: ui.route.title,
        isPlaying = ui.isLoadedWorkActive && (ui.playback?.isPlaying == true),
        onToggle = onPrimaryPlayPause,
        shape = RavenShapes.CardShape,
        glowTint = ambientTint,
        modifier = Modifier
            .widthIn(max = 240.dp)
            .fillMaxWidth()
            .aspectRatio(1f),
    )
    Spacer(modifier = Modifier.height(16.dp))
    AudioWorkMeta(
        ui = ui,
        onSearchQuery = onSearchQuery,
        onTagClick = onTagClick,
        centered = true,
        showTags = false,
    )
    Spacer(modifier = Modifier.height(14.dp))
    AudioPrimaryActionBar(
        ui = ui,
        onPrimaryPlayPause = onPrimaryPlayPause,
        onRestartFromBeginning = onRestartFromBeginning,
    )
    Spacer(modifier = Modifier.height(12.dp))
    AudioWorkDetailActionBar(
        ui = ui,
        canDownloadAudio = canDownloadAudio,
        onOpenSheet = onOpenSheet,
        onOpenLyrics = onOpenLyrics,
    )
    if (tags.isNotEmpty()) {
        Spacer(modifier = Modifier.height(RavenSpacing.Section))
        ExpandableTagChips(tags = tags, onTagClick = onTagClick)
    }
    ui.detail?.description?.takeIf { it.isNotBlank() }?.let { description ->
        Spacer(modifier = Modifier.height(RavenSpacing.Section))
        AudioWorkDescription(description)
    }
    ui.detail?.comments?.takeIf { it.isNotEmpty() }?.let { comments ->
        Spacer(modifier = Modifier.height(RavenSpacing.Section))
        AudioCommentsSection(comments = comments)
    }
    ui.detail?.related?.takeIf { it.isNotEmpty() }?.let { related ->
        Spacer(modifier = Modifier.height(RavenSpacing.Section))
        AudioRelatedRow(items = related, onOpen = onOpenMedia)
    }
    Spacer(modifier = Modifier.height(RavenSpacing.PageBottom))
}

@Composable
private fun AudioWorkWideBody(
    ui: AudioWorkUiState,
    leftScrollState: ScrollState,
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
    val colors = LocalRavenColors.current
    Row(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(0.44f)
                .fillMaxHeight()
                .verticalScroll(leftScrollState)
                .padding(
                    start = 20.dp,
                    end = 20.dp,
                    top = topContentInset + 16.dp,
                    bottom = AUDIO_PLAYBACK_PANEL_CLEARANCE,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AudioCoverAndMetadata(
                ui, ambientTint, canDownloadAudio, onPrimaryPlayPause, onRestartFromBeginning,
                onOpenSheet, onOpenLyrics, onSearchQuery, onTagClick, onOpenMedia,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(0.5.dp)
                .background(colors.hairline),
        )
        AudioTrackListPane(
            tracks = ui.tracks,
            folders = ui.trackFolders,
            activeIndex = ui.activeTrackIndex,
            resumeTrackIndex = ui.savedResume?.trackIndex,
            isPlaying = ui.isLoadedWorkActive && (ui.playback?.isPlaying == true),
            onSelect = onSelectTrack,
            modifier = Modifier
                .weight(0.56f)
                .fillMaxHeight()
                .padding(top = topContentInset),
        )
    }
}
