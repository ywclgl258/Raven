package com.raven.app.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenContentCrossfade
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.model.ReaderMode

@Composable
internal fun ReaderInlineQuickPanels(uiState: ReaderUiState, viewModel: ReaderViewModel, motionReduced: Boolean) {
    AnimatedVisibility(
        visible = uiState.activeQuickPanel != ReaderQuickPanel.NONE,
        enter = if (motionReduced) {
            EnterTransition.None
        } else {
            expandVertically(tween(180, easing = RavenMotion.HarmonyDecelerationEasing)) +
                fadeIn(tween(160, easing = RavenMotion.HarmonyDecelerationEasing))
        },
        exit = if (motionReduced) {
            ExitTransition.None
        } else {
            shrinkVertically(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)) +
                fadeOut(tween(120, easing = RavenMotion.HarmonyDecelerationEasing))
        },
    ) {
        RavenContentCrossfade(targetState = uiState.activeQuickPanel) { panel ->
            when (panel) {
                ReaderQuickPanel.MODE -> {
                    ReaderQuickModePanel(
                        currentMode = uiState.preferences.mode,
                        currentFit = uiState.preferences.fit,
                        isLandscapeViewport = uiState.isLandscapeViewport,
                        stripPageGapDp = uiState.preferences.stripPageGapDp,
                        onSelectMode = viewModel::setReadingMode,
                        onSelectFit = viewModel::setReaderFit,
                        onSelectStripGap = viewModel::setStripPageGapDp,
                    )
                }
                ReaderQuickPanel.BRIGHTNESS_AUTO_PAGE -> {
                    ReaderQuickBrightnessAutoPagePanel(
                        brightnessPercent = uiState.preferences.brightnessPercent,
                        smoothStripScroll = uiState.smoothStripScroll,
                        onSmoothStripScrollChange = viewModel::setSmoothStripScroll.takeIf { uiState.preferences.mode == ReaderMode.STRIP },
                        autoPageIntervalSeconds = uiState.autoPageIntervalSeconds,
                        slideshowOrder = uiState.slideshowOrder,
                        onBrightnessPercentChange = viewModel::setBrightnessPercent,
                        onAutoPageIntervalChange = viewModel::setAutoPageInterval,
                        onSlideshowOrderChange = viewModel::setSlideshowOrder,
                    )
                }
                ReaderQuickPanel.NONE -> Unit
            }
        }
    }
}
