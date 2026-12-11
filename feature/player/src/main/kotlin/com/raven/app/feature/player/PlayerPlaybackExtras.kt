package com.raven.app.feature.player

import com.raven.app.core.media.playback.PlayerPlaybackDiagnostics
import kotlinx.coroutines.flow.update

/**
 * Session-level playback mode actions extracted from [PlayerViewModel] to keep the ViewModel small:
 * orientation lock cycling, queue repeat/shuffle, and the decode-stats HUD toggle. All state is
 * transient (never persisted); the engine repeat mode is reset when a new player session starts.
 */
internal class PlayerPlaybackExtras(
    private val session: PlayerSessionState,
    private val playback: PlayerPlaybackPort,
    private val queue: PlayerQueueController,
) {
    private val localState = session.localState

    init {
        // A previous app session may have left REPEAT_MODE_ONE on the shared engine.
        playback.setRepeatMode(false)
    }

    fun cycleOrientationLock() {
        localState.update { it.copy(ui = it.ui.copy(orientationLock = it.ui.orientationLock.next())) }
    }

    fun setQueueRepeatMode(mode: QueueRepeatMode) {
        if (localState.value.queueRepeatMode == mode) return
        localState.update { it.copy(queueRepeatMode = mode) }
        playback.setRepeatMode(mode == QueueRepeatMode.ONE)
        queue.onQueueOptionsChanged()
    }

    fun setQueueShuffle(enabled: Boolean) {
        if (localState.value.queueShuffle == enabled) return
        localState.update { it.copy(queueShuffle = enabled) }
        queue.onQueueOptionsChanged()
    }

    fun setDiagnosticsHudVisible(visible: Boolean) {
        localState.update { it.copy(ui = it.ui.copy(showDiagnosticsHud = visible)) }
    }

    fun playbackDiagnostics(): PlayerPlaybackDiagnostics? = playback.playbackDiagnostics()
}
