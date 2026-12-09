package com.raven.app.feature.player

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef

@Composable
internal fun AudioCoverAndMetadata(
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
internal fun AudioWorkWideBody(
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
