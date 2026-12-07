package com.raven.app.feature.player

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class PlayerLifecycle(
    private val session: PlayerSessionState,
    private val playback: PlayerPlaybackPort,
    private val progressPolicy: PlayerProgressPolicy,
    private val sleepTimer: PlayerSleepTimer,
    private val queue: PlayerQueueController,
    private val skipPrompts: PlayerSkipPrompts,
) {
    suspend fun runForegroundTicker() = coroutineScope {
        // STARTED owns deadline evaluation again; the ON_STOP fallback must stand down.
        sleepTimer.disarm()
        val loopAndPositionJob = launch {
            while (isActive) {
                val engine = playback.state.value
                if (engine.isInitialized) playback.evaluateLoopTick()
                val intervalMs = if (engine.isPlaying || engine.loopRange.isActive) {
                    PlayerViewModel.LOOP_TICK_MS
                } else {
                    PlayerViewModel.IDLE_FOREGROUND_TICK_MS
                }
                delay(intervalMs)
            }
        }
        val stallAndSleepJob = launch {
            while (isActive) {
                delay(PlayerViewModel.STALL_AND_SLEEP_TICK_MS)
                val engine = playback.state.value
                if (engine.isInitialized && !engine.isOffline && !engine.isLocal) {
                    playback.evaluateStallTick()?.let(playback::applyStallDowngrade)
                }
                sleepTimer.evaluateTick(session.elapsedRealtimeMs())
                queue.evaluateTick(session.elapsedRealtimeMs())
                skipPrompts.evaluateSkipRuleTick()
            }
        }
        val progressSaveJob = launch {
            while (isActive) {
                delay(PlayerViewModel.PROGRESS_SAVE_INTERVAL_MS)
                val target = session.activeTarget.value
                if (target != null && playback.state.value.isPlaying) {
                    runCatching { progressPolicy.persist(target, force = false) }
                }
            }
        }
        loopAndPositionJob.join()
        stallAndSleepJob.join()
        progressSaveJob.join()
    }

    fun onBackgrounded(isInPipMode: Boolean, keepBackgroundAudio: Boolean) {
        val target = session.activeTarget.value
        val playingWhenLeaving = playback.state.value.isPlaying
        val playbackIntentActive = playingWhenLeaving || playback.state.value.playWhenReady
        if (!isInPipMode && !keepBackgroundAudio) playback.pause()
        if (!isInPipMode && keepBackgroundAudio && playbackIntentActive && target != null) {
            session.localState.update { it.copy(autoFullscreenTriggeredForKey = target.compositeKey) }
        }
        // Playback may outlive the foreground ticker in PiP or during a background audio handoff.
        sleepTimer.armBackground(playbackContinuesInBackground = isInPipMode || (keepBackgroundAudio && playbackIntentActive))
        if (target != null) progressPolicy.persistAsync(target)
    }
}
