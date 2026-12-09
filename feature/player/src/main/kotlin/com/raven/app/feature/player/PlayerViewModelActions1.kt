package com.raven.app.feature.player

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.VideoStream

/**
 * PlayerViewModel actions as same-package extensions; call sites are unchanged.
 */

internal fun PlayerViewModel.deliverQueueNavigation(id: Long, open: (PlayerSideEffect.QueueNavigation) -> Unit) =
        queueController.deliverNavigation(id, open)

internal fun PlayerViewModel.currentPlayer() = playback.currentPlayer()

internal fun PlayerViewModel.pipAspectRatioPair(): Pair<Int, Int>? = playback.pipAspectRatioPair()

internal fun PlayerViewModel.retryLoad() = opening.retryLoad()

internal fun PlayerViewModel.selectRelatedVideo(item: MediaItem) = opening.selectRelatedVideo(item)

    /** Polls while the calling coroutine is active. Bind to `repeatOnLifecycle(STARTED)`. */
internal suspend fun PlayerViewModel.runForegroundTicker() = lifecycle.runForegroundTicker()

internal fun PlayerViewModel.onForegroundResumed() = sleepTimer.disarm()

internal fun PlayerViewModel.play() = transport.play()

internal fun PlayerViewModel.seekTo(positionMs: Long) = transport.seekTo(positionMs)

internal fun PlayerViewModel.seekByConfiguredStep(forward: Boolean) = transport.seekByConfiguredStep(forward)

internal fun PlayerViewModel.setLoopA(positionMs: Long = currentPlaybackPositionMs()) = transport.setLoopA(positionMs)

internal fun PlayerViewModel.setLoopB(positionMs: Long = currentPlaybackPositionMs()): Boolean = transport.setLoopB(positionMs)

internal fun PlayerViewModel.clearLoop() = transport.clearLoop()

internal fun PlayerViewModel.jumpToLoopStart() = transport.jumpToLoopStart()

internal fun PlayerViewModel.clearNotice() = transport.clearNotice()

internal fun PlayerViewModel.requestSeekPreviewFrame(positionMs: Long) = mediaLoader.requestSeekPreviewFrame(positionMs)

internal fun PlayerViewModel.clearSeekPreviewFrame() = mediaLoader.clearSeekPreviewFrame()

internal fun PlayerViewModel.setSessionSpeed(speed: Float) = settings.setSessionSpeed(speed)

internal fun PlayerViewModel.resetSessionSpeedToDefault() = settings.resetSessionSpeedToDefault()

internal fun PlayerViewModel.startTemporarySpeed() = settings.startTemporarySpeed()

internal fun PlayerViewModel.updateTemporarySpeed(speed: Float) = settings.updateTemporarySpeed(speed)

internal fun PlayerViewModel.lockTemporarySpeed() = settings.lockTemporarySpeed()

internal fun PlayerViewModel.unlockTemporarySpeed() = settings.unlockTemporarySpeed()

internal fun PlayerViewModel.stopTemporarySpeed() = settings.stopTemporarySpeed()

internal fun PlayerViewModel.setVolumeBoostPercent(percent: Int) = settings.setVolumeBoostPercent(percent)

internal fun PlayerViewModel.updateSubtitleAppearance(
        sizePercent: Int,
        bottomPercent: Int,
        strokeAlpha: Float = latestAppSettings.value.subtitleStrokeAlpha,
    ) = settings.updateSubtitleAppearance(sizePercent, bottomPercent, strokeAlpha)

internal fun PlayerViewModel.updateDefaultResizeMode(mode: VideoResizeMode) = settings.updateDefaultResizeMode(mode)

internal fun PlayerViewModel.selectStream(stream: VideoStream, saveAsSiteDefault: Boolean = false) = settings.selectStream(stream, saveAsSiteDefault)

internal fun PlayerViewModel.updateDefaultSpeedPreference(speed: Float) = settings.updateDefaultSpeedPreference(speed)

internal fun PlayerViewModel.updateLongPressSpeedPreference(speed: Float) = settings.updateLongPressSpeedPreference(speed)
