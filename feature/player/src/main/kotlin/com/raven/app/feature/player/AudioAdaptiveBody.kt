package com.raven.app.feature.player

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef

@Composable
internal fun ColumnScope.AudioAdaptiveBody(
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
                onPrimaryPlayPause = actions.playPrimaryAction,
                onRestartFromBeginning = actions.restartFromBeginning,
                onOpenSheet = onOpenSheet,
                onOpenLyrics = actions.openLyrics,
                onSelectTrack = actions.selectTrack,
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
                onPrimaryPlayPause = actions.playPrimaryAction,
                onRestartFromBeginning = actions.restartFromBeginning,
                onOpenSheet = onOpenSheet,
                onOpenLyrics = actions.openLyrics,
                onSelectTrack = actions.selectTrack,
                onSearchQuery = onOpenSearch,
                onTagClick = tagClickHandler,
                onOpenMedia = onOpenMedia,
            )
        }
    }
}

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
        ui.loadError != null && ui.detail == null -> Box(
            modifier = Modifier
                .fillMaxSize(),
        ) {
            AudioWorkErrorPane(
                message = ui.loadError.orEmpty(),
                onRetry = actions.reload,
            )
        }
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
                onPrimaryPlayPause = actions.playPrimaryAction,
                onSeekTo = actions.seekTo,
                onSeekBy = actions.seekBy,
                onPrevTrack = actions.skipToPreviousTrack,
                onNextTrack = actions.skipToNextTrack,
                onCycleRepeatMode = actions.cycleRepeatMode,
                onToggleShuffle = actions.toggleShuffle,
                onOpenSpeedSheet = { activeSheet = AudioWorkSheet.Speed },
                onOpenSleepTimerSheet = { activeSheet = AudioWorkSheet.SleepTimer },
                onOpenPlaylist = { activeSheet = AudioWorkSheet.Playlist },
                onRetryPlayback = actions.retryPlayback,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}
