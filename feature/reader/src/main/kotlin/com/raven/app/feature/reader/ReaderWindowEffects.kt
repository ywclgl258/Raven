package com.raven.app.feature.reader

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.raven.app.core.model.ReaderMode
import java.util.UUID
import kotlinx.coroutines.flow.MutableSharedFlow

internal fun handleReaderKeyboardEvent(
    event: AndroidKeyEvent,
    viewModel: ReaderViewModel,
    lifecycle: Lifecycle,
    zoomSteps: MutableSharedFlow<Float>,
): Boolean {
    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
        event.isCtrlPressed || event.isAltPressed || event.isMetaPressed ||
        (event.action != AndroidKeyEvent.ACTION_DOWN && event.action != AndroidKeyEvent.ACTION_UP)
    ) {
        return false
    }
    val state = viewModel.uiState.value
    if (state.activeSheet != ReaderSheet.NONE || state.showReaderTutorial || state.authRequired ||
        state.detail == null || state.pageNumbers.isEmpty()
    ) return false

    val pressed = event.action == AndroidKeyEvent.ACTION_DOWN
    val rtl = when (state.preferences.mode) {
        ReaderMode.RTL -> true
        ReaderMode.SPREAD -> state.spreadRtl
        else -> false
    }
    val forward = when (event.keyCode) {
        AndroidKeyEvent.KEYCODE_DPAD_LEFT -> rtl
        AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> !rtl
        AndroidKeyEvent.KEYCODE_DPAD_UP, AndroidKeyEvent.KEYCODE_PAGE_UP -> false
        AndroidKeyEvent.KEYCODE_DPAD_DOWN, AndroidKeyEvent.KEYCODE_PAGE_DOWN, AndroidKeyEvent.KEYCODE_SPACE -> true
        else -> null
    }
    if (forward != null) {
        if (pressed) viewModel.navigateAdjacentPage(forward)
        return true
    }

    val zoomStep = when (event.keyCode) {
        AndroidKeyEvent.KEYCODE_PLUS, AndroidKeyEvent.KEYCODE_NUMPAD_ADD -> 0.25f
        AndroidKeyEvent.KEYCODE_EQUALS -> if (event.isShiftPressed) 0.25f else return false
        AndroidKeyEvent.KEYCODE_MINUS, AndroidKeyEvent.KEYCODE_NUMPAD_SUBTRACT -> -0.25f
        else -> return false
    }
    if (pressed) zoomSteps.tryEmit(zoomStep)
    return true
}

@Composable
internal fun ReaderWindowEffects(
    uiState: ReaderUiState,
    viewModel: ReaderViewModel,
    navigator: ReaderNavigator,
    keyboardHandler: (AndroidKeyEvent) -> Boolean,
    registerVolumeKeyHandler: (((up: Boolean, isLongPress: Boolean) -> Boolean)?) -> Unit,
    registerKeyboardHandler: ((AndroidKeyEvent) -> Boolean) -> (() -> Unit),
) {
    val currentRegisterVolume by rememberUpdatedState(registerVolumeKeyHandler)
    val currentKeyboardHandler by rememberUpdatedState(keyboardHandler)
    val currentRegisterKeyboardHandler by rememberUpdatedState(registerKeyboardHandler)
    val sessionToken = remember(viewModel) {
        "reader_${System.identityHashCode(viewModel)}_${UUID.randomUUID()}"
    }
    var windowSession by remember(viewModel, navigator) { mutableStateOf<ReaderWindowSession?>(null) }

    // Acquire an ownership-scoped window session and register hardware listeners; releasing on exit
    // only resets window attributes when this screen is still the active owner (prevents A->B race).
    DisposableEffect(viewModel, navigator) {
        val session = navigator.acquireWindowSession(
            sessionToken = sessionToken,
            fallbackRegisterVolumeKeyHandler = currentRegisterVolume,
        )
        windowSession = session
        session.registerVolumeKeyHandler { up, isLongPress ->
            viewModel.handleVolumeKey(up = up, isLongPress = isLongPress)
        }
        val snapshot = viewModel.uiState.value
        session.setSystemBarsVisible(snapshot.chromeVisible)
        session.setReaderBrightness(snapshot.effectiveBrightnessFloat)
        session.setKeepScreenOn(snapshot.preferences.keepScreenOn)
        val unregisterKeyboard = currentRegisterKeyboardHandler { event -> currentKeyboardHandler(event) }
        val releaseDownloads = viewModel.protectOpenDownloads()
        onDispose {
            releaseDownloads()
            unregisterKeyboard()
            viewModel.flushProgress()
            session.release()
            if (windowSession === session) {
                windowSession = null
            }
        }
    }

    // Sync immersive system bars, window brightness, and keepScreenOn through the owned window session.
    LaunchedEffect(uiState.chromeVisible, windowSession) {
        windowSession?.setSystemBarsVisible(uiState.chromeVisible)
    }
    LaunchedEffect(uiState.effectiveBrightnessFloat, windowSession) {
        windowSession?.setReaderBrightness(uiState.effectiveBrightnessFloat)
    }
    LaunchedEffect(uiState.preferences.keepScreenOn, windowSession) {
        windowSession?.setKeepScreenOn(uiState.preferences.keepScreenOn)
    }
    // Also pause active auto-page loop and flush reading progress when the screen stops; resume on start.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        viewModel.setAutoPagePausedByLifecycle(true)
        viewModel.flushProgress()
        viewModel.stopReadingSession()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        viewModel.setAutoPagePausedByLifecycle(false)
        viewModel.startReadingSession()
        viewModel.onScreenStarted()
    }
}
