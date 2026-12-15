package com.raven.app.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.ReaderBackgroundPalette
import com.raven.app.core.designsystem.theme.ReaderSurfacePalette
import com.raven.app.core.media.reader.ReaderGeometry
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun StripReaderViewport(
    uiState: ReaderUiState,
    work: ReaderWork,
    onMoreComments: (ReaderSheet.Comments) -> Unit,
    requests: StateFlow<StripScrollRequest?>,
    scrollTouch: StripScrollTouch?,
    onStripProgressChanged: StripProgressListener,
    onSingleTap: () -> Unit,
    onRetryPage: (chapterMediaId: String, pageNumber: Int) -> Unit,
    onRetryAppendChapter: () -> Unit,
    onInteractionChanged: (Boolean) -> Unit,
    onEndReached: () -> Unit,
    onChapterPullReleased: () -> Unit,
    keyboardZoomSteps: SharedFlow<Float>,
) {
    val colors = LocalRavenColors.current
    val surface = rememberReaderSurfacePalette(uiState)
    val colorFilter = rememberReaderColorFilter(uiState.preferences)
    val source = work.chapterComments?.takeIf { work.hasReaderComments && !uiState.offlineOnly }
    val stripEntries = rememberStripEntries(uiState, source != null)
    val appendedChapterMap = remember(uiState.appendedChapters) {
        uiState.appendedChapters.associateBy { it.mediaId }
    }
    val listState = rememberStripListState(uiState, uiState.pageNumbers)

    val motionReduced = LocalMotionReduced.current
    val transform = rememberReaderZoomState(Unit)
    val isZoomed by remember { derivedStateOf { transform.zoom > ReaderGeometry.MIN_ZOOM + 0.01f } }
    val stripAutoScrollEnabled = scrollTouch != null && !motionReduced && !isZoomed && !uiState.isLoading &&
        !uiState.chromeVisible &&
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

    StripScrollNavigation(listState, transform, keyboardZoomSteps, onInteractionChanged)
    StripReadingProgress(uiState, stripEntries, listState, nextChapter, requests, transform, onStripProgressChanged)

    StripEndEffect(uiState, stripEntries, listState, scrollTouch) {
        if (requests.value?.applied != false) onEndReached()
    }

    StripReaderFrame(
        uiState = uiState,
        content = ReaderStripContent(
            transform = transform,
            isZoomed = isZoomed,
            stripEntries = stripEntries,
            appendedChapterMap = appendedChapterMap,
            listState = listState,
            stripAutoScrollEnabled = stripAutoScrollEnabled,
            nextChapter = nextChapter,
            colorFilter = colorFilter,
        ),
        actions = ReaderStripActions(
            onSingleTap = onSingleTap,
            onRetryPage = onRetryPage,
            onRetryAppendChapter = onRetryAppendChapter,
            chapterComments = source,
            onMoreComments = onMoreComments,
        ),
        environment = ReaderStripEnvironment(
            chapterPull = chapterPull,
            colors = colors,
            canvas = surface.canvas,
        ),
    )
}

/**
 * Resolves the persisted reader background palette against the live app chrome. OBSIDIAN keeps
 * following the theme; the fixed paper surfaces ignore it. Recomputed only when the palette id or
 * theme colors change, so per-page canvas reads stay cheap during paging.
 */
@Composable
internal fun rememberReaderSurfacePalette(uiState: ReaderUiState): ReaderSurfacePalette {
    val colors = LocalRavenColors.current
    return remember(uiState.preferences.backgroundPalette, colors) {
        ReaderBackgroundPalette.fromId(uiState.preferences.backgroundPalette).resolvePalette(colors)
    }
}
