package com.raven.app.feature.reader

import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest

internal typealias StripProgressListener = (
    anchorChapterId: String,
    anchorPage: Int,
    visiblePagesByChapter: Map<String, Set<Int>>,
    scrollOffsetPx: Int,
    remainingItemsToBottom: Int,
    request: StripScrollRequest?,
) -> Unit

@Composable
internal fun StripReadingProgress(
    uiState: ReaderUiState,
    stripEntries: List<StripFeedEntry>,
    listState: LazyListState,
    nextChapter: MediaItem?,
    requests: StateFlow<StripScrollRequest?>,
    transform: ReaderZoomState,
    onStripProgressChanged: StripProgressListener,
) {
    val currentEntries by rememberUpdatedState(stripEntries)
    val currentNextChapterId by rememberUpdatedState(nextChapter?.id)
    val currentOnProgress by rememberUpdatedState(onStripProgressChanged)
    val progress = remember(listState) {
        val index = resolveStripIndex(stripEntries, uiState.displayMediaId, uiState.displayCurrentPage)
        StripProgressAnchor(stripEntries.getOrNull(index)?.key)
    }

    fun report(frame: StripFrame, leaving: Boolean = false) {
        progress.report(frame, currentEntries, leaving, currentOnProgress)
    }

    LaunchedEffect(listState, requests, transform) {
        requests.collectLatest { request ->
            progress.ready = false
            val selectedKey = applyStripScrollRequest(request, listState, transform) { currentEntries }
            progress.start(request, selectedKey)
            snapshotFlow {
                StripFrame(listState.layoutInfo, listState.isScrollInProgress, currentNextChapterId)
            }.collect { report(it) }
        }
    }
    DisposableEffect(listState) {
        onDispose {
            report(StripFrame(listState.layoutInfo, listState.isScrollInProgress, currentNextChapterId), leaving = true)
        }
    }
}

private data class StripFrame(val layout: LazyListLayoutInfo, val scrolling: Boolean, val nextChapterId: String?)

private data class StripProgressKey(
    val first: Any,
    val last: Any,
    val anchor: String,
    val settledOffset: Int?,
    val nextChapterId: String?,
)

private class StripProgressAnchor(private var selectedKey: String?) {
    var ready = false
    private var request: StripScrollRequest? = null
    private var lastPosition: Pair<Any, Int>? = null
    private var wasScrolling = false
    private var lastReport: StripProgressKey? = null

    fun start(request: StripScrollRequest?, selectedKey: String?) {
        this.request = request
        if (selectedKey != null) this.selectedKey = selectedKey
        lastPosition = null
        wasScrolling = false
        lastReport = null
        ready = true
    }

    fun report(frame: StripFrame, entries: List<StripFeedEntry>, leaving: Boolean, listener: StripProgressListener) {
        if (!ready) return
        val visible = frame.layout.visibleItemsInfo
        val first = visible.firstOrNull() ?: return
        val last = visible.last()
        val position = first.key to first.offset
        // A clamped jump can leave an earlier page at the top. Keep the chosen page until the strip moves.
        if ((frame.scrolling || wasScrolling) && lastPosition?.let { it != position } == true) selectedKey = null
        lastPosition = position
        wasScrolling = frame.scrolling

        val preferred = selectedKey?.let { key -> visible.firstOrNull { it.key == key && it.size > 0 } }
        val anchorItem = preferred ?: visible.firstOrNull { entries.pageAt(it.index, it.key) != null } ?: return
        val anchor = entries.pageAt(anchorItem.index, anchorItem.key) ?: return
        // Reading a discussion still belongs to its last page. Never restore comment pixels into an image.
        val offset = if (anchor.key == anchorItem.key) (frame.layout.viewportStartOffset - anchorItem.offset).coerceAtLeast(0) else 0
        val key = StripProgressKey(first.key, last.key, anchor.key, offset.takeUnless { frame.scrolling }, frame.nextChapterId)
        if (!leaving && key == lastReport) return
        lastReport = key

        val byChapter = LinkedHashMap<String, MutableSet<Int>>()
        for (item in visible) {
            val page = entries.pageAt(item.index, item.key) ?: continue
            byChapter.getOrPut(page.chapterId) { LinkedHashSet() }.add(page.pageNumber)
        }
        val remaining = if (leaving) Int.MAX_VALUE else (entries.lastIndex - last.index).coerceAtLeast(0)
        listener(anchor.chapterId, anchor.pageNumber, byChapter, offset, remaining, request)
    }
}

internal fun List<StripFeedEntry>.pageAt(index: Int, key: Any): StripFeedEntry.Page? {
    val entry = getOrNull(index)?.takeIf { it.key == key } ?: return null
    return if (entry is StripFeedEntry.Discussion) entry.lastPage else entry as? StripFeedEntry.Page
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
