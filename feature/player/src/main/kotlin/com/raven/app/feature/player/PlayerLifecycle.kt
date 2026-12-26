package com.raven.app.feature.player

import com.raven.app.core.common.log.RavenLog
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
                evaluateStallPromptTick(session.elapsedRealtimeMs())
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
                    runCatchingCancellable { progressPolicy.persist(target, force = false) }
                        .onFailure {
                            RavenLog.w("Player", "Unable to persist periodic playback progress (${it.javaClass.simpleName})", it)
                        }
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

    internal fun evaluateStallPromptTick(nowElapsedMs: Long = session.elapsedRealtimeMs()) {
        val target = session.activeTarget.value
        val engine = playback.state.value
        if (!engine.isInitialized || engine.isOffline || engine.isLocal ||
            target == null || engine.siteId != target.siteId || engine.mediaId != target.mediaId
        ) {
            clearDowngradePromptState()
            return
        }
        val currentStream = engine.currentStream ?: return
        val local = session.localState.value
        if (local.activeDowngradePrompt != null) {
            if (local.downgradePromptStreamUrl != currentStream.url) {
                clearDowngradePromptState()
                return
            }
            if (engine.isBuffering && engine.playWhenReady) {
                if (local.downgradePromptRecoveredAtElapsedMs != null) {
                    session.localState.update { it.copy(downgradePromptRecoveredAtElapsedMs = null) }
                }
            } else {
                val recoveredAt = local.downgradePromptRecoveredAtElapsedMs
                if (recoveredAt == null) {
                    session.localState.update { it.copy(downgradePromptRecoveredAtElapsedMs = nowElapsedMs) }
                } else if (nowElapsedMs - recoveredAt >= DOWNGRADE_PROMPT_RECOVERY_DISMISS_MS) {
                    clearDowngradePromptState()
                }
            }
            return
        }
        val streamKey = "${target.compositeKey}:${currentStream.url}"
        if (local.declinedDowngradeStreamKey == streamKey) return
        val suggested = playback.evaluateStallTick() ?: return
        if (suggested.url == currentStream.url) return
        val currentLabel = currentStream.label.ifBlank { currentStream.quality }
        val targetLabel = suggested.label.ifBlank { suggested.quality }
        session.localState.update {
            it.copy(
                activeDowngradePrompt = ActiveDowngradePrompt(
                    targetStream = suggested,
                    currentQualityLabel = currentLabel,
                    targetQualityLabel = targetLabel,
                ),
                downgradePromptStreamUrl = currentStream.url,
                downgradePromptRecoveredAtElapsedMs = null,
            )
        }
    }

    fun confirmDowngradePrompt() {
        val targetStream = session.localState.value.activeDowngradePrompt?.targetStream
            ?: playback.state.value.pendingDowngrade?.stream
            ?: return
        session.localState.update {
            it.copy(
                activeDowngradePrompt = null,
                downgradePromptStreamUrl = null,
                downgradePromptRecoveredAtElapsedMs = null,
                declinedDowngradeStreamKey = null,
            )
        }
        playback.clearPendingDowngrade()
        playback.applyStallDowngrade(targetStream)
    }

    fun dismissDowngradePrompt() {
        val target = session.activeTarget.value
        val currentUrl = playback.state.value.currentStream?.url
        playback.clearPendingDowngrade()
        session.localState.update {
            it.copy(
                activeDowngradePrompt = null,
                downgradePromptStreamUrl = null,
                downgradePromptRecoveredAtElapsedMs = null,
                declinedDowngradeStreamKey = if (target != null && currentUrl != null) {
                    "${target.compositeKey}:$currentUrl"
                } else {
                    it.declinedDowngradeStreamKey
                },
            )
        }
    }

    private fun clearDowngradePromptState() {
        val local = session.localState.value
        if (local.activeDowngradePrompt == null &&
            local.downgradePromptStreamUrl == null &&
            local.downgradePromptRecoveredAtElapsedMs == null
        ) {
            return
        }
        session.localState.update {
            it.copy(
                activeDowngradePrompt = null,
                downgradePromptStreamUrl = null,
                downgradePromptRecoveredAtElapsedMs = null,
            )
        }
    }

    companion object {
        internal const val DOWNGRADE_PROMPT_RECOVERY_DISMISS_MS: Long = 10_000L
    }
}
