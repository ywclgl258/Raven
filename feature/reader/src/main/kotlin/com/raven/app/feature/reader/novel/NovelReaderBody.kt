package com.raven.app.feature.reader.novel

import androidx.compose.runtime.Composable
import com.raven.app.core.database.model.NovelReadingDirection
import com.raven.app.core.designsystem.theme.NovelReaderPalette
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.feature.reader.FlingBrakeTapGuard
import com.raven.app.feature.reader.ReaderContentLoading

/** Loading / error / scroll / paged body switch for the novel reader stage. */
@Composable
internal fun NovelReaderBody(
    uiState: NovelReaderUiState,
    actions: NovelReaderActions,
    content: NovelChapterContent?,
    palette: NovelReaderPalette,
    ttsState: NovelTtsState,
    events: NovelReaderEvents,
    onPagedMetrics: (Int, Int) -> Unit,
    onOpenImage: (String) -> Unit,
    onBack: () -> Unit,
    flingGuard: FlingBrakeTapGuard? = null,
) {
    when {
        uiState.isLoading && content == null -> ReaderContentLoading("正在加载章节正文…", palette.inkPrimary, onBack)
        content != null && uiState.typography.readingDirection == NovelReadingDirection.SCROLL -> NovelScrollContentView(
            content = content,
            typography = uiState.typography,
            palette = palette,
            fontFamily = uiState.display.textFontFamily,
            annotationState = NovelAnnotationState(
                annotations = uiState.annotations,
                annotationTarget = uiState.annotationTarget,
                jumpTarget = uiState.jumpTarget,
            ),
            scroll = NovelScrollControl(
                initialBlockIndex = uiState.initialBlockIndex,
                ttsBlockIndex = ttsState.currentBlockIndex,
                highlightBlockIndex = uiState.highlightBlockIndex,
                autoScrollEnabled = uiState.autoScrollEnabled,
                autoScrollSpeedDp = uiState.typography.autoScrollSpeedDp,
                seekPercentEvents = events.seekPercent,
                scrollDeltaEvents = events.scrollDelta,
            ),
            actions = NovelScrollActions(
                onProgressChanged = actions.navigationActions.reportReadingPosition,
                onOpenImage = onOpenImage,
                onPrevChapter = actions.navigationActions.openPreviousChapter,
                onNextChapter = actions.navigationActions.openNextChapter,
                onLongPressParagraph = actions.annotationActions.openAnnotationTarget,
                onConsumeJump = actions.annotationActions.consumeJumpTarget,
            ),
            flingGuard = flingGuard,
        )
        content != null -> NovelPagedContentView(
            content = content,
            typography = uiState.typography,
            palette = palette,
            fontFamily = uiState.display.textFontFamily,
            annotationState = NovelAnnotationState(
                annotations = uiState.annotations,
                annotationTarget = uiState.annotationTarget,
                jumpTarget = uiState.jumpTarget,
            ),
            pager = NovelPagerControl(
                initialBlockIndex = uiState.initialBlockIndex,
                pageStepEvents = events.pageStep,
                pageJumpEvents = events.pageJump,
                pageAnimation = uiState.display.pageAnimation,
            ),
            actions = NovelPagedActions(
                onToggleChrome = actions.navigationActions.toggleChrome,
                onProgressChanged = { blockIdx, pct, page, total -> onPagedMetrics(page, total); actions.navigationActions.reportReadingPosition(blockIdx, pct) },
                onOpenImage = onOpenImage,
                onPrevChapter = actions.navigationActions.openPreviousChapter,
                onNextChapter = actions.navigationActions.openNextChapter,
                onLongPressParagraph = actions.annotationActions.openAnnotationTarget,
                onConsumeJump = actions.annotationActions.consumeJumpTarget,
                onPageSettled = actions.sessionActions.onPageSettled,
            ),
        )
    }
}
