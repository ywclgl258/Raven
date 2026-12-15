package com.raven.app.feature.reader

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.RavenMotion

@Composable
internal fun ReaderInlineQuickPanels(
    uiState: ReaderUiState,
    actions: ReaderScreenActions,
    motionReduced: Boolean,
) {
    AnimatedContent(
        targetState = uiState.activeQuickPanel,
        contentAlignment = Alignment.BottomStart,
        transitionSpec = {
            if (motionReduced) {
                (EnterTransition.None togetherWith ExitTransition.None).using(null)
            } else {
                val duration = if (targetState == ReaderQuickPanel.NONE) 150 else 180
                (fadeIn(tween(duration, easing = RavenMotion.HarmonyDecelerationEasing)) togetherWith
                    fadeOut(tween(duration, easing = RavenMotion.HarmonyDecelerationEasing)))
                    .using(SizeTransform { _, _ -> tween(duration, easing = RavenMotion.HarmonyDecelerationEasing) })
            }
        },
        label = "readerQuickPanel",
    ) { panel ->
        if (panel == ReaderQuickPanel.MODE) {
            Box(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                ReaderQuickPanelContent(uiState, actions)
            }
        }
    }
}

@Composable
private fun ReaderQuickPanelContent(
    uiState: ReaderUiState,
    actions: ReaderScreenActions,
) {
    ReaderQuickModePanel(
        currentMode = uiState.preferences.mode,
        currentFit = uiState.preferences.fit,
        isLandscapeViewport = uiState.isLandscapeViewport,
        stripPageGapDp = uiState.preferences.stripPageGapDp,
        upscaleMode = uiState.imageUpscaleMode,
        onSelectMode = actions.layoutPreferences.setReadingMode,
        onSelectFit = actions.layoutPreferences.setReaderFit,
        onSelectStripGap = actions.layoutPreferences.setStripPageGapDp,
        onSelectUpscaleMode = actions.pagePreferences.setImageUpscaleMode,
    )
}
