package com.raven.app.core.media.playback

import com.raven.app.core.model.VideoStream

/**
 * Transport and loop controls for [PlayerSessionController].
 *
 * Same-package extensions keeping the session controller under the detekt function ceiling; they
 * only forward to [VideoPlaybackEngine] and its loop controller.
 */
fun PlayerSessionController.play() = engine.play()

fun PlayerSessionController.pause() = engine.pause()

fun PlayerSessionController.togglePlayPause() = engine.togglePlayPause()

fun PlayerSessionController.seekTo(positionMs: Long, exact: Boolean = false) = engine.seekTo(positionMs, exact)

fun PlayerSessionController.seekBy(deltaMs: Long) = engine.seekBy(deltaMs)

fun PlayerSessionController.setPlaybackSpeed(speed: Float) = engine.setPlaybackSpeed(speed)

fun PlayerSessionController.setVolumeBoostPercent(percent: Int) = engine.setVolumeBoostPercent(percent)

fun PlayerSessionController.setRepeatMode(repeatOne: Boolean) = engine.setRepeatMode(repeatOne)

fun PlayerSessionController.playbackDiagnostics(): PlayerPlaybackDiagnostics? = engine.diagnostics()

fun PlayerSessionController.setLoopStart(positionMs: Long? = null): VideoLoopRange =
    engine.loop.setLoopStart(positionMs ?: engine.currentPositionMs())

fun PlayerSessionController.setLoopEnd(positionMs: Long? = null): VideoLoopRange =
    engine.loop.setLoopEnd(positionMs ?: engine.currentPositionMs())

fun PlayerSessionController.clearLoop() = engine.loop.clearLoop()

fun PlayerSessionController.playLoop(range: VideoLoopRange): Boolean = engine.loop.playLoop(range)

fun PlayerSessionController.evaluateLoopTick(): Boolean = engine.loop.evaluateLoopTick()

fun PlayerSessionController.evaluateStallTick(): VideoStream? = engine.evaluateStallTick()

