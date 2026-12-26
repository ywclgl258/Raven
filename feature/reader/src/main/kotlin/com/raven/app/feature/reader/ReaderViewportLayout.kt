package com.raven.app.feature.reader

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.theme.LocalRavenColors
import kotlinx.coroutines.flow.MutableSharedFlow

@Composable
internal fun ReaderViewportLayout(
    uiState: ReaderUiState,
    actions: ReaderScreenActions,
    navigator: ReaderNavigator,
    modifier: Modifier,
    scrollTouch: StripScrollTouch?,
    keyboardZoomSteps: MutableSharedFlow<Float>,
    focusRequester: FocusRequester,
    snackbarHostState: SnackbarHostState,
    keyboardHandler: (AndroidKeyEvent) -> Boolean,
    openWorkDetail: () -> Unit,
    motionReduced: Boolean,
) {
    val colors = LocalRavenColors.current
    val currentViewportActions by rememberUpdatedState(actions.viewportActions)
    Box(
        modifier = (scrollTouch?.run {
            modifier.observeTouches({ actions.viewportActions.resumeStripScrollAfterTouch() }) {
                actions.automationPreferences.setSmoothStripScroll(false)
            }
        } ?: modifier)
            .fillMaxSize()
            .onSizeChanged { size ->
                currentViewportActions.onViewportSizeChanged(size.width, size.height)
                if (size.width > 0 && size.height > 0) {
                    currentViewportActions.onViewportOrientationChanged(size.width > size.height)
                }
            }
            .background(colors.canvas)
            .focusRequester(focusRequester)
            .onPreviewKeyEvent { keyEvent ->
                val isVolUp = keyEvent.key == Key.VolumeUp
                val isVolDown = keyEvent.key == Key.VolumeDown
                if (isVolUp || isVolDown) {
                    if (!uiState.preferences.volumeKeyPaging) return@onPreviewKeyEvent false
                    return@onPreviewKeyEvent if (keyEvent.type == KeyEventType.KeyDown) {
                        val native: AndroidKeyEvent = keyEvent.nativeKeyEvent
                        val isLongPress = native.isLongPress || native.repeatCount >= 4
                        // Avoid firing multiple rapid single-page steps while holding key until long-press fires.
                        if (native.repeatCount == 0 || native.repeatCount == 4 || native.isLongPress) {
                            actions.pageActions.handleVolumeKey(isVolUp, isLongPress)
                        } else {
                            true
                        }
                    } else {
                        true
                    }
                }
                keyboardHandler(keyEvent.nativeKeyEvent)
            }
            .focusable()
            .testTag(ReaderTestTags.READER_SCREEN),
    ) {
        ReaderContentStage(uiState, navigator, actions, scrollTouch, keyboardZoomSteps)
        ReaderStatusOverlays(uiState, motionReduced)
        ReaderAutoWebtoonNotice(uiState, actions.panelActions.undoAutoWebtoonSwitch, motionReduced)
        ReaderTopChrome(uiState, navigator, actions, openWorkDetail, motionReduced)
        ReaderTutorial(uiState, actions)
        ReaderFloatingQueueConfirmation(uiState, actions, motionReduced)
        ReaderBottomChrome(uiState, actions, motionReduced)
        ReaderExportProgress(uiState, motionReduced)
        ReaderSnackbar(uiState, snackbarHostState)
    }
}
