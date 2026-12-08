package com.raven.app.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.media.playback.AudioRepeatMode

private data class AudioPanelDerivedState(
    val active: Boolean,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val isEnded: Boolean,
    val hasStreams: Boolean,
    val errorText: String?,
    val statusLine: String?,
    val positionMs: Long,
    val durationMs: Long,
    val canSeekBack: Boolean,
    val canSeekForward: Boolean,
    val canPrev: Boolean,
    val canNext: Boolean,
    val trackCount: Int,
)

private fun resolveAudioPanelState(ui: AudioWorkUiState): AudioPanelDerivedState {
    val playback = ui.playback
    val active = playback != null && ui.isLoadedWorkActive
    val tracks = ui.tracks
    val previewIndex = ui.previewTrackIndex
    val currentTrack = tracks.getOrNull(previewIndex)
    val durationMs = if (active) playback.durationMs else 0L
    val positionMs = when {
        active -> playback.positionMs
        ui.savedResume != null -> ui.savedResume.positionMs
        else -> 0L
    }
    val statusLine = currentTrack?.let { track ->
        val statusPrefix = when {
            active && playback.isBuffering -> "缓冲中 · "
            active -> ""
            ui.savedResume != null -> "上次听到 · "
            else -> "准备就绪 · "
        }
        "$statusPrefix${previewIndex + 1} / ${tracks.size} · ${track.title}"
    }
    val isEnded = active && !playback.isPlaying && !playback.isBuffering &&
        durationMs > 0L && positionMs >= (durationMs - 500L).coerceAtLeast(0L) &&
        previewIndex >= tracks.lastIndex.coerceAtLeast(0)
    val repeatAll = ui.repeatMode == AudioRepeatMode.REPEAT_ALL
    return AudioPanelDerivedState(
        active = active,
        isPlaying = active && playback.isPlaying,
        isBuffering = active && playback.isBuffering,
        isEnded = isEnded,
        hasStreams = tracks.isNotEmpty(),
        errorText = if (active) playback.errorMessage else ui.loadError,
        statusLine = statusLine,
        positionMs = positionMs,
        durationMs = durationMs,
        canSeekBack = active && (durationMs > 0L || positionMs > 0L),
        canSeekForward = active && durationMs > 0L,
        canPrev = active && tracks.size > 1 && (previewIndex > 0 || repeatAll),
        canNext = tracks.size > 1 && (!active || previewIndex < tracks.lastIndex || repeatAll),
        trackCount = tracks.size,
    )
}

@Composable
internal fun AudioPlaybackPanel(
    ui: AudioWorkUiState,
    onPrimaryPlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onPrevTrack: () -> Unit,
    onNextTrack: () -> Unit,
    onCycleRepeatMode: () -> Unit,
    onToggleShuffle: () -> Unit,
    onOpenSpeedSheet: () -> Unit,
    onOpenSleepTimerSheet: () -> Unit,
    onOpenPlaylist: () -> Unit,
    onRetryPlayback: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val panel = resolveAudioPanelState(ui)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline)
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        AudioPanelStatus(panel, onRetryPlayback)
        AudioTrackSubtitles(ui)
        AudioProgressBar(
            active = panel.active,
            positionMs = panel.positionMs,
            durationMs = panel.durationMs,
            onSeekTo = onSeekTo,
        )
        Spacer(modifier = Modifier.height(4.dp))
        AudioTransportRow(
            active = panel.active,
            isPlaying = panel.isPlaying,
            isBuffering = panel.isBuffering,
            isEnded = panel.isEnded,
            hasStreams = panel.hasStreams,
            canSeekBack = panel.canSeekBack,
            canSeekForward = panel.canSeekForward,
            multiTrack = panel.trackCount > 1,
            canPrev = panel.canPrev,
            canNext = panel.canNext,
            seekStepMs = ui.audioSeekStepSeconds * 1_000L,
            onPrimaryPlayPause = onPrimaryPlayPause,
            onSeekBy = onSeekBy,
            onPrev = onPrevTrack,
            onNext = onNextTrack,
        )
        Spacer(modifier = Modifier.height(6.dp))
        AudioPanelFooterRow(
            repeatMode = ui.repeatMode,
            shuffleMode = ui.shuffleMode,
            speed = ui.effectiveSpeed,
            sleepTimer = ui.sleepTimer,
            trackCount = panel.trackCount,
            onCycleRepeatMode = onCycleRepeatMode,
            onToggleShuffle = onToggleShuffle,
            onOpenSpeedSheet = onOpenSpeedSheet,
            onOpenSleepTimerSheet = onOpenSleepTimerSheet,
            onOpenPlaylist = onOpenPlaylist,
        )
    }
}

@Composable
private fun AudioPanelStatus(panel: AudioPanelDerivedState, onRetryPlayback: () -> Unit) {
    val colors = LocalRavenColors.current
    if (panel.errorText != null) {
        AudioInlineErrorBanner(
            message = panel.errorText,
            onRetry = onRetryPlayback,
        )
        Spacer(modifier = Modifier.height(6.dp))
    }
    if (panel.statusLine != null) {
        Text(
            text = panel.statusLine,
            style = MaterialTheme.typography.labelMedium.tabular(),
            color = if (panel.active) colors.inkPrimary else colors.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
