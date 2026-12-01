package com.raven.app.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.media.download.PlaybackQueueSession

@Composable
internal fun ReaderQueueConfirmation(viewModel: ReaderViewModel, activeQueueSession: PlaybackQueueSession) {
    QueueNextConfirmationCard(
        session = activeQueueSession,
        onContinueNext = { viewModel.advanceQueue() },
        onDismiss = viewModel::dismissQueueNextCard,
        onEndQueue = viewModel::endQueueSession,
    )
}

@Composable
internal fun BoxScope.ReaderFloatingQueueConfirmation(
    uiState: ReaderUiState,
    viewModel: ReaderViewModel,
    motionReduced: Boolean,
) {
    val activeQueueSession = uiState.queueSession
    AnimatedVisibility(
        visible = uiState.showQueueNextCard && activeQueueSession?.hasNext == true && !uiState.chromeVisible,
        enter = if (motionReduced) {
            EnterTransition.None
        } else {
            fadeIn(tween(160, easing = RavenMotion.HarmonyDecelerationEasing)) +
                slideInVertically(tween(200, easing = RavenMotion.HarmonyDecelerationEasing)) { it }
        },
        exit = if (motionReduced) {
            ExitTransition.None
        } else {
            fadeOut(tween(140, easing = RavenMotion.HarmonyDecelerationEasing)) +
                slideOutVertically(tween(160, easing = RavenMotion.HarmonyDecelerationEasing)) { it }
        },
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(bottom = 36.dp),
    ) {
        if (activeQueueSession != null) {
            ReaderQueueConfirmation(viewModel, activeQueueSession)
        }
    }
}

@Composable
internal fun ReaderBoundControls(uiState: ReaderUiState, viewModel: ReaderViewModel) {
    val scrubPreview by viewModel.scrubPreviewState.collectAsStateWithLifecycle()
    ReaderBottomControlBar(
        uiState = uiState,
        scrubPreview = scrubPreview,
        onScrubPreview = viewModel::previewScrubPage,
        onScrubCancel = viewModel::endScrubPreview,
        onScrubCommit = { targetPage ->
            viewModel.endScrubPreview()
            viewModel.jumpToPage(targetPage, chapterId = uiState.displayMediaId)
        },
        onOpenThumbnails = { viewModel.openSheet(ReaderSheet.THUMBNAILS) },
        onOpenBookmarks = { viewModel.openSheet(ReaderSheet.BOOKMARKS) },
        onToggleSpreadOffset = viewModel::toggleSpreadPageOffset,
        onToggleModePanel = { viewModel.toggleQuickPanel(ReaderQuickPanel.MODE) },
        onToggleBrightnessPanel = { viewModel.toggleQuickPanel(ReaderQuickPanel.BRIGHTNESS_AUTO_PAGE) },
        onOpenSettings = { viewModel.openSheet(ReaderSheet.SETTINGS) },
        onPreviousChapter = viewModel::openPreviousChapter,
        onNextChapter = viewModel::openNextChapter,
        onOpenChapters = { viewModel.openSheet(ReaderSheet.CHAPTERS) },
    )
}

@Composable
internal fun BoxScope.ReaderBottomChrome(uiState: ReaderUiState, viewModel: ReaderViewModel, motionReduced: Boolean) {
    val activeQueueSession = uiState.queueSession
    AnimatedVisibility(
        visible = uiState.chromeVisible && uiState.detail != null && uiState.pageNumbers.isNotEmpty(),
        enter = if (motionReduced) {
            EnterTransition.None
        } else {
            fadeIn(tween(150, easing = RavenMotion.HarmonyDecelerationEasing)) +
                slideInVertically(tween(180, easing = RavenMotion.HarmonyDecelerationEasing)) { it }
        },
        exit = if (motionReduced) {
            ExitTransition.None
        } else {
            fadeOut(tween(140, easing = RavenMotion.HarmonyDecelerationEasing)) +
                slideOutVertically(tween(160, easing = RavenMotion.HarmonyDecelerationEasing)) { it }
        },
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .testTag(ReaderTestTags.READER_BOTTOM_BAR),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Queue next card also accessible above bottom bar when chrome is shown
            if (uiState.showQueueNextCard && activeQueueSession?.hasNext == true) {
                ReaderQueueConfirmation(viewModel, activeQueueSession)
            }

            // Inline Quick Panels (Mode / Brightness + Auto-Page)
            ReaderInlineQuickPanels(uiState, viewModel, motionReduced)

            ReaderBoundControls(uiState, viewModel)
        }
    }
}
