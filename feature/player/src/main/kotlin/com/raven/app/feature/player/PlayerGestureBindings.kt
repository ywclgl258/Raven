package com.raven.app.feature.player

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val DOUBLE_TAP_HUD_MS: Long = 800L

internal fun readSystemBrightnessFraction(context: Context): Float = runCatching {
    val raw = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
    (raw / 255f).coerceIn(0.05f, 1f)
}.getOrDefault(0.5f)

private fun readMediaVolumeRatio(audioManager: AudioManager?): Float {
    if (audioManager == null) return 0.5f
    val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
    return current.toFloat() / max.toFloat()
}

private fun applyMediaVolumeRatio(audioManager: AudioManager?, fraction: Float): Float {
    if (audioManager == null) return fraction.coerceIn(0f, 1f)
    val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    val target = (fraction.coerceIn(0f, 1f) * max).roundToInt().coerceIn(0, max)
    runCatching {
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
    }
    return target.toFloat() / max.toFloat()
}

private fun handlePlayerDoubleTap(
    seekByConfiguredStep: (Boolean) -> Unit,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    scope: CoroutineScope,
    toggleFullscreenAction: () -> Unit,
    zone: PlayerTapZone,
) {
    when (zone) {
        PlayerTapZone.LEFT_REWIND,
        PlayerTapZone.RIGHT_FORWARD,
        -> {
            val forward = zone == PlayerTapZone.RIGHT_FORWARD
            seekByConfiguredStep(forward)
            val skip = overlay.doubleTapAccumulator.recordSkip(
                zone = zone,
                stepSeconds = uiState.playbackPreferences.seekStepSeconds,
                nowMs = SystemClock.uptimeMillis(),
            )
            overlay.doubleTapHudJob?.cancel()
            overlay.gestureHudState = PlayerGestureHudState.DoubleTapSkip(
                forward = skip.forward,
                stepSeconds = skip.totalSeconds,
                pulseKey = skip.pulseKey,
            )
            overlay.doubleTapHudJob = scope.launch {
                delay(DOUBLE_TAP_HUD_MS)
                if (overlay.gestureHudState is PlayerGestureHudState.DoubleTapSkip) {
                    overlay.gestureHudState = PlayerGestureHudState.Hidden
                }
            }
        }
        PlayerTapZone.CENTER_FULLSCREEN -> {
            overlay.doubleTapAccumulator.reset()
            toggleFullscreenAction()
        }
    }
}

@Composable
internal fun PlayerGestureBindings(
    actions: PlayerGestureActions,
    navigator: PlayerNavigator,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    audioManager: AudioManager?,
    brightness: MutableFloatState,
    scope: CoroutineScope,
    toggleFullscreenAction: () -> Unit,
) {
    PlayerGestureLayer(
        state = PlayerGestureState(
            isLocked = uiState.local.isLocked,
            durationMs = uiState.effectiveDurationMs,
            currentPositionMs = uiState.positionMs,
            // `uiState.positionMs` is structurally zeroed and `progressState` is a
            // WhileSubscribed flow that freezes once the controls leave composition (4.5s auto
            // hide). A swipe that starts from a frozen/zero value would jump wildly, so the
            // gesture start must read the live player position instead.
            currentPositionMsProvider = actions.currentPositionMs,
            sensitivitySeconds = uiState.playbackPreferences.gestureSensitivitySeconds,
            currentBrightnessProvider = { brightness.floatValue },
            currentVolumeRatioProvider = { readMediaVolumeRatio(audioManager) },
            longPressBaseSpeed = uiState.playbackPreferences.longPressSpeed,
        ),
        taps = PlayerGestureTapActions(
            onSingleTap = {
                val nextVisible = !overlay.controlsVisible
                overlay.controlsVisible = nextVisible
                if (nextVisible) overlay.markControlsInteraction()
            },
            onLockedTap = {
                overlay.unlockPillVisible = true
                overlay.unlockPillTick += 1
            },
            onDoubleTapZone = { zone ->
                handlePlayerDoubleTap(actions.seekByConfiguredStep, uiState, overlay, scope, toggleFullscreenAction, zone)
            },
            onLongPressStart = { actions.startTemporarySpeed() },
            onLongPressEnd = { actions.stopTemporarySpeed() },
            onLongPressSpeedChange = { speed -> actions.updateTemporarySpeed(speed) },
            onLongPressLock = { actions.lockTemporarySpeed() },
        ),
        drags = PlayerGestureDragActions(
            onSeekDragPreview = { targetMs, deltaMs ->
                overlay.doubleTapHudJob?.cancel()
                overlay.gestureHudState = PlayerGestureHudState.Seek(
                    targetMs = targetMs,
                    durationMs = uiState.effectiveDurationMs,
                    deltaMs = deltaMs,
                )
                actions.requestSeekPreviewFrame(targetMs)
            },
            onSeekDragCommit = { targetMs ->
                overlay.gestureHudState = PlayerGestureHudState.Hidden
                actions.clearSeekPreviewFrame()
                actions.seekTo(targetMs)
            },
            onSeekDragCancel = {
                overlay.gestureHudState = PlayerGestureHudState.Hidden
                actions.clearSeekPreviewFrame()
            },
            onBrightnessChange = { fraction ->
                overlay.doubleTapHudJob?.cancel()
                brightness.floatValue = fraction
                navigator.setWindowBrightness(fraction)
                overlay.gestureHudState = PlayerGestureHudState.Brightness(fraction)
            },
            onVolumeChange = { fraction ->
                overlay.doubleTapHudJob?.cancel()
                val quantized = applyMediaVolumeRatio(audioManager, fraction)
                overlay.gestureHudState = PlayerGestureHudState.Volume(quantized)
            },
            onVerticalDragEnd = {
                overlay.gestureHudState = PlayerGestureHudState.Hidden
            },
        ),
    )
}
