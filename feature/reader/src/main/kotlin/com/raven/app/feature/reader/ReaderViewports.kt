package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.reader.ReaderGeometry
import kotlinx.coroutines.flow.SharedFlow

@Composable
internal fun StripReaderViewport(
    uiState: ReaderUiState,
    events: SharedFlow<ReaderEvent>,
    scrollTouch: StripScrollTouch?,
    onStripProgressChanged: (
        anchorChapterId: String,
        anchorPage: Int,
        visiblePagesByChapter: Map<String, Set<Int>>,
        scrollOffsetPx: Int,
        remainingItemsToBottom: Int,
    ) -> Unit,
    onConsumePendingOffset: () -> Unit,
    onSingleTap: () -> Unit,
    onRetryPage: (chapterMediaId: String, pageNumber: Int) -> Unit,
    onRetryAppendChapter: () -> Unit,
    onInteractionChanged: (Boolean) -> Unit,
    onEndReached: () -> Unit,
    onChapterPullReleased: () -> Unit,
    keyboardZoomSteps: SharedFlow<Float>,
) {
    val colors = LocalRavenColors.current
    val colorFilter = rememberReaderColorFilter(uiState.preferences)
    val pageNumbers = uiState.pageNumbers
    val stripEntries = rememberStripEntries(uiState, pageNumbers)
    val appendedChapterMap = remember(uiState.appendedChapters) {
        uiState.appendedChapters.associateBy { it.mediaId }
    }
    val listState = rememberStripListState(uiState, pageNumbers)

    val motionReduced = LocalMotionReduced.current
    val transform = rememberReaderZoomState(Unit)
    val isZoomed by remember { derivedStateOf { transform.zoom > ReaderGeometry.MIN_ZOOM + 0.01f } }
    val stripAutoScrollEnabled = scrollTouch != null && !motionReduced && !isZoomed && !uiState.isLoading &&
        !uiState.showReaderTutorial && !uiState.chromeVisible &&
        uiState.activeSheet == ReaderSheet.NONE &&
        uiState.activeQuickPanel == ReaderQuickPanel.NONE && !uiState.isChapterTransitionLoading &&
        uiState.pendingStripRestoreOffsetPx == null
    if (stripAutoScrollEnabled) {
        StripAutoScrollEffect(listState, uiState.preferences.autoScrollSpeedDp, scrollTouch)
    }
    val nextChapter = uiState.nextStripChapter
    val chapterPull = rememberStripChapterPull(
        listState = listState,
        nextChapterId = nextChapter?.id,
        enabled = nextChapter != null && !isZoomed && !uiState.isChapterTransitionLoading &&
            !uiState.isAppendingNextChapter && uiState.activeSheet == ReaderSheet.NONE,
        onRelease = onChapterPullReleased,
    )

    StripScrollNavigation(
        uiState, events, stripEntries, listState, pageNumbers, transform,
        keyboardZoomSteps, onInteractionChanged, onConsumePendingOffset,
    )

    StripReadingProgress(stripEntries, listState, nextChapter, onStripProgressChanged)

    // Observe the settled final frame too: an automatic scroll releases its mutation at the edge.
    StripEndEffect(uiState, stripEntries, listState, scrollTouch, onEndReached)

    StripReaderFrame(
        uiState, onSingleTap, onRetryPage, onRetryAppendChapter, transform, isZoomed,
        stripEntries, appendedChapterMap, listState, stripAutoScrollEnabled, nextChapter,
        colorFilter, chapterPull, colors,
    )
}
