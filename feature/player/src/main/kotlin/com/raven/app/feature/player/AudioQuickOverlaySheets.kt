package com.raven.app.feature.player

import androidx.compose.runtime.Composable
import com.raven.app.core.media.playback.AudioPlaybackController
import com.raven.app.core.media.playback.AudioPlaybackState
import com.raven.app.core.media.playback.AudioSleepTimerState

/** 快速控制面板上叠层打开的倍速 / 睡眠定时 / 播放列表 Sheet。 */
@Composable
internal fun AudioQuickOverlaySheets(
    activeSheet: AudioWorkSheet?,
    state: AudioPlaybackState,
    sleepTimer: AudioSleepTimerState,
    controller: AudioPlaybackController,
    onDismiss: () -> Unit,
) {
    when (activeSheet) {
        AudioWorkSheet.Speed -> AudioSpeedSheet(
            currentSpeed = state.speed,
            seekStepSeconds = (controller.seekStepMs / 1_000L).toInt(),
            onDismiss = onDismiss,
            onSelectSpeed = controller::setSpeed,
            onSelectSeekStep = controller::setSeekStepSeconds,
        )
        AudioWorkSheet.SleepTimer -> AudioSleepTimerSheet(
            sleepTimer = sleepTimer,
            onDismiss = onDismiss,
            onSetMinutes = { minutes -> controller.setSleepTimerMinutes(minutes) },
            onSetAfterCurrentTrack = { controller.setSleepAfterCurrentTrack() },
            onCancelTimer = { controller.cancelSleepTimer() },
        )
        AudioWorkSheet.Playlist -> AudioQuickPlaylistSheet(
            state = state,
            onDismiss = onDismiss,
            onSelectTrack = { index ->
                controller.seekToTrack(index)
                if (!state.isPlaying) controller.resume()
            },
        )
        else -> Unit
    }
}
