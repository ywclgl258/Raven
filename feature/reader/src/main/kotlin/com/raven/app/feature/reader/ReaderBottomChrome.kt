package com.raven.app.feature.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
internal fun ReaderQueueConfirmation(
    activeQueueSession: PlaybackQueueSession,
    actions: ReaderScreenActions,
) {
    QueueNextConfirmationCard(
        session = activeQueueSession,
        onContinueNext = actions.advanceQueue,
        onDismiss = actions.dismissQueueNextCard,
        onEndQueue = actions.endQueueSession,
    )
}

@Composable
internal fun BoxScope.ReaderFloatingQueueConfirmation(
    uiState: ReaderUiState,
    actions: ReaderScreenActions,
    motionReduced: Boolean,
) {
    val activeQueueSession = uiState.queueSession
    AnimatedVisibility(
        visible = uiState.showQueueNextCard && activeQueueSession?.hasNext == true && !uiState.chromeVisible,
        enter = if (motionReduced) {
            EnterTransition.None
        } else {
            RavenMotion.mediaChromeEnter(motionReduced) +
                slideInVertically(tween(RavenMotion.NAV_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)) { it }
        },
        exit = if (motionReduced) {
            ExitTransition.None
        } else {
            RavenMotion.mediaChromeExit(motionReduced) +
                slideOutVertically(tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing)) { it }
        },
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(bottom = 36.dp),
    ) {
        if (activeQueueSession != null) {
            ReaderQueueConfirmation(activeQueueSession, actions)
        }
    }
}

@Composable
internal fun ReaderBoundControls(uiState: ReaderUiState, actions: ReaderScreenActions) {
    val scrubPreview by actions.scrubPreviewState.collectAsStateWithLifecycle()
    ReaderBottomControlBar(
        uiState = uiState,
        scrubPreview = scrubPreview,
        onScrubPreview = actions.previewScrubPage,
        onScrubCancel = actions.endScrubPreview,
        onScrubCommit = { targetPage ->
            actions.endScrubPreview()
            actions.jumpToPage(targetPage, 0, false, uiState.displayMediaId)
        },
        onOpenThumbnails = { actions.openSheet(ReaderSheet.THUMBNAILS) },
        onOpenBookmarks = { actions.openSheet(ReaderSheet.BOOKMARKS) },
        onToggleSpreadOffset = actions.toggleSpreadPageOffset,
        onToggleModePanel = { actions.toggleQuickPanel(ReaderQuickPanel.MODE) },
        onToggleBrightnessPanel = { actions.toggleQuickPanel(ReaderQuickPanel.BRIGHTNESS_AUTO_PAGE) },
        onOpenSettings = { actions.openSheet(ReaderSheet.SETTINGS) },
        onPreviousChapter = actions.openPreviousChapter,
        onNextChapter = actions.openNextChapter,
        onOpenChapters = { actions.openSheet(ReaderSheet.CHAPTERS) },
        onJumpToPage = { page -> actions.jumpToPage(page, 0, false, uiState.displayMediaId) },
    )
}

@Composable
internal fun BoxScope.ReaderBottomChrome(
    uiState: ReaderUiState,
    actions: ReaderScreenActions,
    motionReduced: Boolean,
) {
    val activeQueueSession = uiState.queueSession
    AnimatedVisibility(
        visible = uiState.chromeVisible && uiState.detail != null && uiState.pageNumbers.isNotEmpty(),
        enter = RavenMotion.mediaChromeEnter(motionReduced),
        exit = RavenMotion.mediaChromeExit(motionReduced),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .testTag(ReaderTestTags.READER_BOTTOM_BAR),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (uiState.showQueueNextCard && activeQueueSession?.hasNext == true) {
                ReaderQueueConfirmation(activeQueueSession, actions)
                Spacer(Modifier.height(8.dp))
            }

            ReaderInlineQuickPanels(uiState, actions, motionReduced)

            ReaderBoundControls(uiState, actions)
        }
    }
}
