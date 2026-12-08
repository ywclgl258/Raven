package com.raven.app.feature.reader

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.theme.LocalRavenColors
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableSharedFlow

@Composable
internal fun ReaderViewportLayout(
    uiState: ReaderUiState,
    viewModel: ReaderViewModel,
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
    BoxWithConstraints(
        modifier = (scrollTouch?.run {
            modifier.observeTouches({ viewModel.uiState.value.resumeStripScrollAfterTouch }) {
                viewModel.setSmoothStripScroll(false)
            }
        } ?: modifier)
            .fillMaxSize()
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
                            viewModel.handleVolumeKey(up = isVolUp, isLongPress = isLongPress)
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
        val density = LocalDensity.current
        val viewportWidthPx = (maxWidth.value * density.density).roundToInt()
        val viewportHeightPx = (maxHeight.value * density.density).roundToInt()
        LaunchedEffect(viewportWidthPx, viewportHeightPx) {
            viewModel.onViewportSizeChanged(viewportWidthPx, viewportHeightPx)
        }
        val isLandscape = maxWidth > maxHeight
        LaunchedEffect(isLandscape) {
            viewModel.onViewportOrientationChanged(isLandscape)
        }

        ReaderContentStage(uiState, viewModel, navigator, scrollTouch, keyboardZoomSteps)
        ReaderStatusOverlays(uiState, motionReduced)
        ReaderAutoWebtoonNotice(uiState, viewModel, motionReduced)
        ReaderTopChrome(uiState, viewModel, navigator, openWorkDetail, motionReduced)
        ReaderFloatingQueueConfirmation(uiState, viewModel, motionReduced)
        ReaderBottomChrome(uiState, viewModel, motionReduced)
        ReaderExportProgress(uiState, motionReduced)
        ReaderSnackbar(uiState, snackbarHostState)
    }
}
