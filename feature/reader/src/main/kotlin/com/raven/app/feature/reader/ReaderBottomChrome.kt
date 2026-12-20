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
import androidx.compose.runtime.key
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
        onContinueNext = actions.navigationActions.advanceQueue,
        onDismiss = actions.navigationActions.dismissQueueNextCard,
        onEndQueue = actions.navigationActions.endQueueSession,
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
        enter = readerChromeEnter(motionReduced),
        exit = readerChromeExit(motionReduced),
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
    val scrubPreview by actions.streams.scrubPreviewState.collectAsStateWithLifecycle()
    key(uiState.displayMediaId) {
        ReaderBottomControlBar(
            uiState = uiState,
            scrubPreview = scrubPreview,
            onScrubCancel = actions.viewportActions.endScrubPreview,
            actions = readerChromeActions(uiState, actions),
        )
    }
}

@Composable
internal fun readerChromeActions(uiState: ReaderUiState, actions: ReaderScreenActions): ReaderBottomChromeActions {
    val work by actions.work.collectAsStateWithLifecycle()
    return ReaderBottomChromeActions(
        onScrubPreview = actions.viewportActions.previewScrubPage,
        onScrubCommit = { targetPage ->
            actions.viewportActions.endScrubPreview()
            actions.navigationActions.jumpToPage(targetPage, 0, false, uiState.displayMediaId)
        },
        onOpenComments = if (work.hasReaderComments) {
            { actions.panelActions.openSheet(ReaderSheet.Comments()) }
        } else null,
        chapterComments = work.chapterComments != null,
        onToggleSpreadOffset = actions.panelActions.toggleSpreadPageOffset,
        onToggleModePanel = { actions.panelActions.toggleQuickPanel(ReaderQuickPanel.MODE) },
        onOpenSettings = { actions.panelActions.openSheet(ReaderSheet.Settings()) },
        onPreviousChapter = actions.navigationActions.openPreviousChapter,
        onNextChapter = actions.navigationActions.openNextChapter,
        onOpenChapters = { actions.panelActions.openSheet(ReaderSheet.CHAPTERS) },
        onJumpToPage = { page -> actions.navigationActions.jumpToPage(page, 0, false, uiState.displayMediaId) },
        layout = work.layout,
        pages = readerSettingsPages(uiState, actions),
        onPage = { actions.panelActions.openSheet(ReaderSheet.Settings(it)) },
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
        enter = readerChromeEnter(motionReduced),
        exit = readerChromeExit(motionReduced),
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

internal fun readerChromeEnter(reduced: Boolean, top: Boolean = false): EnterTransition {
    if (reduced) return EnterTransition.None
    return RavenMotion.mediaChromeEnter(reduced) + slideInVertically(
        tween(RavenMotion.NAV_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
    ) { height -> (if (top) -height else height) / 6 }
}

internal fun readerChromeExit(reduced: Boolean, top: Boolean = false): ExitTransition {
    if (reduced) return ExitTransition.None
    return RavenMotion.mediaChromeExit(reduced) + slideOutVertically(
        tween(RavenMotion.CHIP_TRANSITION_DURATION_MS, easing = RavenMotion.HarmonyDecelerationEasing),
    ) { height -> (if (top) -height else height) / 6 }
}
