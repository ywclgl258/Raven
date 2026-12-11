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
    state: ReaderUiState,
    lifecycle: Lifecycle,
    zoomSteps: MutableSharedFlow<Float>,
    navigateAdjacentPage: (forward: Boolean) -> Boolean,
): Boolean {
    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
        event.isCtrlPressed || event.isAltPressed || event.isMetaPressed ||
        (event.action != AndroidKeyEvent.ACTION_DOWN && event.action != AndroidKeyEvent.ACTION_UP)
    ) {
        return false
    }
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
        if (pressed) navigateAdjacentPage(forward)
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
    actions: ReaderScreenActions,
    currentUiState: () -> ReaderUiState,
    navigator: ReaderNavigator,
    sessionKey: Any,
    keyboardHandler: (AndroidKeyEvent) -> Boolean,
    registerVolumeKeyHandler: (((up: Boolean, isLongPress: Boolean) -> Boolean)?) -> Unit,
    registerKeyboardHandler: ((AndroidKeyEvent) -> Boolean) -> (() -> Unit),
) {
    val currentRegisterVolume by rememberUpdatedState(registerVolumeKeyHandler)
    val currentKeyboardHandler by rememberUpdatedState(keyboardHandler)
    val currentRegisterKeyboardHandler by rememberUpdatedState(registerKeyboardHandler)
    val currentActions by rememberUpdatedState(actions)
    val sessionToken = remember(sessionKey) {
        "reader_${System.identityHashCode(sessionKey)}_${UUID.randomUUID()}"
    }
    var windowSession by remember(sessionKey, navigator) { mutableStateOf<ReaderWindowSession?>(null) }

    // Acquire an ownership-scoped window session and register hardware listeners; releasing on exit
    // only resets window attributes when this screen is still the active owner (prevents A->B race).
    DisposableEffect(sessionKey, navigator) {
        val session = navigator.acquireWindowSession(
            sessionToken = sessionToken,
            fallbackRegisterVolumeKeyHandler = currentRegisterVolume,
        )
        windowSession = session
        session.registerVolumeKeyHandler { up, isLongPress ->
            currentActions.pageActions.handleVolumeKey(up, isLongPress)
        }
        val snapshot = currentUiState()
        session.setSystemBarsVisible(snapshot.chromeVisible)
        session.setReaderBrightness(snapshot.effectiveBrightnessFloat)
        session.setKeepScreenOn(snapshot.preferences.keepScreenOn)
        val unregisterKeyboard = currentRegisterKeyboardHandler { event -> currentKeyboardHandler(event) }
        val releaseDownloads = currentActions.exportActions.protectOpenDownloads()
        onDispose {
            releaseDownloads()
            unregisterKeyboard()
            currentActions.sessionActions.flushProgress()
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
        actions.sessionActions.setAutoPagePausedByLifecycle(true)
        actions.sessionActions.flushProgress()
        actions.sessionActions.stopReadingSession()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        actions.sessionActions.setAutoPagePausedByLifecycle(false)
        actions.sessionActions.startReadingSession()
        actions.sessionActions.onScreenStarted()
    }
}
