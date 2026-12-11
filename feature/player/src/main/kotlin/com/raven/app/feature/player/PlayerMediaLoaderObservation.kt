package com.raven.app.feature.player

import androidx.media3.common.Player
import com.raven.app.core.media.playback.PlayerEngineState
import com.raven.app.core.media.playback.PlayerSessionController
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Observes engine state while playback is live:
 * - refreshes an expired stream URL once on online (non-decoder) errors,
 * - persists completion exactly once and asks the queue to start auto-continue,
 * - requests one-shot auto-fullscreen for manual playback only.
 */
internal fun PlayerMediaLoader.startEngineObservation(onEnded: () -> Unit) {
    session.scope.launch {
        val observer = PlayerEngineObservation(this@startEngineObservation)
        playback.state.collect { engine -> observer.onEngineState(engine, onEnded) }
    }
}

private class PlayerEngineObservation(private val loader: PlayerMediaLoader) {
    private var observedTargetKey: String? = null
    private var wasPlaying = false
    private var pendingManualPlayKey: String? = null

    suspend fun onEngineState(engine: PlayerEngineState, onEnded: () -> Unit) {
        val target = loader.session.activeTarget.value ?: return
        val matchesTarget = engine.isInitialized &&
            engine.siteId == target.siteId &&
            engine.mediaId == target.mediaId

        if (observedTargetKey != target.compositeKey) {
            observedTargetKey = target.compositeKey
            wasPlaying = false
            pendingManualPlayKey = null
        }

        if (matchesTarget) {
            markReadyIfNeeded(engine, target)
            refreshExpiredStreamIfNeeded(engine, target)
            persistEndedIfNeeded(engine, target, onEnded)
        }
        updateManualPlayFullscreen(engine, target, matchesTarget)
    }

    private fun markReadyIfNeeded(engine: PlayerEngineState, target: PlayerLaunchArgs) {
        if (engine.playbackState == Player.STATE_READY || engine.isVideoFrameReady || engine.isPlaying) {
            loader.progress.markPlaybackReady(target.compositeKey)
        }
    }

    private fun refreshExpiredStreamIfNeeded(engine: PlayerEngineState, target: PlayerLaunchArgs) {
        val isDecoderError = engine.errorCode?.let(PlayerSessionController::isDecoderErrorCode) == true
        if (engine.errorMessage != null &&
            !isDecoderError &&
            !engine.isOffline &&
            !engine.isLocal &&
            !engine.hasRefreshedExpiredStream &&
            !loader.session.localState.value.ui.isRefreshingExpiredStream
        ) {
            loader.triggerExpiredStreamRefresh(target)
        }
    }

    private suspend fun persistEndedIfNeeded(
        engine: PlayerEngineState,
        target: PlayerLaunchArgs,
        onEnded: () -> Unit,
    ) {
        if (!engine.isEnded || loader.lastHandledEndedKey == target.compositeKey) return
        loader.lastHandledEndedKey = target.compositeKey
        runCatchingCancellable { loader.progress.persist(target, force = true) }
        onEnded()
    }

    private fun updateManualPlayFullscreen(
        engine: PlayerEngineState,
        target: PlayerLaunchArgs,
        matchesTarget: Boolean,
    ) {
        val session = loader.session
        val local = session.localState.value
        val nowPlaying = matchesTarget && engine.isPlaying
        val startedManualPlayEdge = !wasPlaying && nowPlaying && !target.autoplay
        if (matchesTarget) {
            wasPlaying = nowPlaying
        }
        if (!nowPlaying || session.activeSheetOpen.value || target.autoplay) {
            if (pendingManualPlayKey == target.compositeKey) {
                pendingManualPlayKey = null
            }
            return
        }
        if (startedManualPlayEdge &&
            !local.ui.isFullscreen &&
            local.autoFullscreenTriggeredForKey != target.compositeKey &&
            session.effectivePlaybackPrefs.value.autoFullscreen
        ) {
            pendingManualPlayKey = target.compositeKey
        }
        // `target.autoplay` is already normalized by the loader (autoplay preference applied
        // at load time); auto-fullscreen only triggers on a manual play edge while no modal
        // sheet is open (never when auto-playing, and never inside Settings sheet).
        if (pendingManualPlayKey == target.compositeKey &&
            engine.isPlaying &&
            engine.videoWidth > 0 &&
            engine.videoHeight > 0 &&
            !local.ui.isFullscreen &&
            !session.activeSheetOpen.value &&
            local.autoFullscreenTriggeredForKey != target.compositeKey &&
            session.effectivePlaybackPrefs.value.autoFullscreen
        ) {
            pendingManualPlayKey = null
            session.localState.update { it.copy(autoFullscreenTriggeredForKey = target.compositeKey) }
            session.sideEffects.tryEmit(
                PlayerSideEffect.RequestAutoFullscreen(
                    landscape = engine.videoWidth >= engine.videoHeight,
                ),
            )
        }
    }
}
