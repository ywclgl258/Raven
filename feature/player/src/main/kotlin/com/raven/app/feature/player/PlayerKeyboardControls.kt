package com.raven.app.feature.player

import android.media.AudioManager
import android.view.InputDevice
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState

@Composable
internal fun PlayerKeyboardControls(
    viewModel: PlayerViewModel,
    uiState: PlayerUiState,
    overlay: PlayerOverlayState,
    isInPipMode: Boolean,
    registerKeyboardHandler: (((KeyEvent) -> Boolean)?) -> Unit,
    audioManager: AudioManager?,
    toggleFullscreenAction: () -> Unit,
) {
    val keyboardHandler by rememberUpdatedState<(KeyEvent) -> Boolean> { event ->
        if (isInPipMode || uiState.isLocked || overlay.activeSheet != null || !event.isPlayerShortcut()) {
            return@rememberUpdatedState false
        }

        val pressed = event.action == KeyEvent.ACTION_DOWN
        val firstPress = pressed && event.repeatCount == 0
        when (event.keyCode) {
            KeyEvent.KEYCODE_SPACE -> if (firstPress) {
                viewModel.togglePlayPause()
                overlay.controlsVisible = true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (pressed) viewModel.seekByConfiguredStep(forward = false)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (pressed) viewModel.seekByConfiguredStep(forward = true)
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (pressed) {
                val direction = if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                audioManager?.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
            }
            KeyEvent.KEYCODE_F -> if (firstPress) toggleFullscreenAction()
            KeyEvent.KEYCODE_M -> if (firstPress) {
                viewModel.currentPlayer()?.let { player ->
                    if (player.volume > 0f) player.mute() else player.unmute()
                }
            }
            KeyEvent.KEYCODE_LEFT_BRACKET, KeyEvent.KEYCODE_RIGHT_BRACKET -> if (pressed) {
                val delta = if (event.keyCode == KeyEvent.KEYCODE_LEFT_BRACKET) -0.25f else 0.25f
                viewModel.setSessionSpeed(viewModel.uiState.value.effectivePlaybackSpeed + delta)
                overlay.controlsVisible = true
            }
            else -> return@rememberUpdatedState false
        }
        true
    }
    val currentRegisterKeyboardHandler by rememberUpdatedState(registerKeyboardHandler)
    DisposableEffect(Unit) {
        currentRegisterKeyboardHandler { event -> keyboardHandler(event) }
        onDispose { currentRegisterKeyboardHandler(null) }
    }
}

private fun KeyEvent.isPlayerShortcut(): Boolean =
    isFromSource(InputDevice.SOURCE_KEYBOARD) && !isCtrlPressed && !isAltPressed && !isMetaPressed &&
        (action == KeyEvent.ACTION_DOWN || action == KeyEvent.ACTION_UP)
