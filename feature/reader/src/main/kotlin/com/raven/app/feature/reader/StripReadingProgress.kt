package com.raven.app.feature.reader

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.key.key
import com.raven.app.core.model.MediaItem

@Composable
internal fun StripReadingProgress(
    stripEntries: List<StripFeedEntry>,
    listState: LazyListState,
    nextChapter: MediaItem?,
    onStripProgressChanged: (
        anchorChapterId: String,
        anchorPage: Int,
        visiblePagesByChapter: Map<String, Set<Int>>,
        scrollOffsetPx: Int,
        remainingItemsToBottom: Int,
    ) -> Unit,
) {
    val currentEntries by rememberUpdatedState(stripEntries)
    val currentOnStripProgress by rememberUpdatedState(onStripProgressChanged)

    // Pixel movement within the same visible range does not change the decode window.
    // Report an exact pixel offset when the scroll settles, including a touch or lifecycle pause.
    fun reportStripProgress(leaving: Boolean = false) {
        val entries = currentEntries
        val visible = listState.layoutInfo.visibleItemsInfo
        val byChapter = LinkedHashMap<String, MutableSet<Int>>()
        var anchorOffset = 0
        for (item in visible) {
            val page = entries.getOrNull(item.index) as? StripFeedEntry.Page ?: continue
            if (byChapter.isEmpty()) {
                anchorOffset = (listState.layoutInfo.viewportStartOffset - item.offset).coerceAtLeast(0)
            }
            byChapter.getOrPut(page.chapterId) { LinkedHashSet() }.add(page.pageNumber)
        }
        val anchor = byChapter.entries.firstOrNull() ?: return
        val lastIndex = visible.lastOrNull()?.index ?: return
        val remaining = if (leaving) Int.MAX_VALUE else (entries.lastIndex - lastIndex).coerceAtLeast(0)
        currentOnStripProgress(anchor.key, anchor.value.first(), byChapter, anchorOffset, remaining)
    }

    LaunchedEffect(listState, stripEntries, nextChapter?.id) {
        snapshotFlow {
            val visible = listState.layoutInfo.visibleItemsInfo
            visible.firstOrNull()?.index to visible.lastOrNull()?.index
        }.collect { reportStripProgress() }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) reportStripProgress()
        }
    }
    DisposableEffect(listState) {
        onDispose { reportStripProgress(leaving = true) }
    }
}

@Composable
internal fun StripEndEffect(
    uiState: ReaderUiState,
    stripEntries: List<StripFeedEntry>,
    listState: LazyListState,
    scrollTouch: StripScrollTouch?,
    onEndReached: () -> Unit,
) {
    val currentOnEndReached by rememberUpdatedState(onEndReached)
    // The catalog and append status can change while the viewport is stationary at the footer.
    val shouldHandleSerialEnd =
        uiState.hasReachedFinalSerialChapter || (scrollTouch != null &&
            (uiState.nextStripChapter != null || uiState.appendNextChapterError != null || uiState.chapterListError != null))
    val canHandleEnd by rememberUpdatedState(
        !uiState.isSerialComic || (!uiState.isAppendingNextChapter && shouldHandleSerialEnd),
    )

    LaunchedEffect(listState, stripEntries, scrollTouch) {
        snapshotFlow {
            val totalCount = listState.layoutInfo.totalItemsCount
            canHandleEnd && totalCount > 0 &&
                (listState.isScrollInProgress || scrollTouch != null) &&
                !listState.canScrollForward &&
                (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) >= totalCount - 1
        }.collect { atEnd ->
            if (atEnd) currentOnEndReached()
        }
    }
}
