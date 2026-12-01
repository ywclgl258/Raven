package com.raven.app.feature.reader

import com.raven.app.core.model.ReaderMode

internal fun ReaderUiState.handleStripEnd(
    stopScrolling: () -> Unit,
    notice: (String) -> Unit,
    appendNext: () -> Unit,
    reportLastPage: (Int, Set<Int>, Int) -> Unit,
    openQueueNext: () -> Boolean,
    requestNextChapter: () -> Boolean,
) {
    val finalChapter = hasReachedFinalSerialChapter && nextStripChapter == null && !isAppendingNextChapter
    if (isSerialComic && preferences.mode == ReaderMode.STRIP && !finalChapter) {
        if (isAppendingNextChapter) return
        if (appendNextChapterError == null) {
            appendNext()
        } else if (smoothStripScroll) {
            stopScrolling()
            notice("下一话加载失败，连续滚动已暂停")
        }
        return
    }
    if (smoothStripScroll && (!isSerialComic || finalChapter)) {
        stopScrolling()
        if (isSerialComic) notice("已滚动至最新一话")
    }
    val lastPage = pageNumbers.lastOrNull() ?: return
    if (activeStripChapterId == null) reportLastPage(lastPage, setOf(lastPage), stripScrollOffsetPx)
    if (!openQueueNext() && !isSerialComic) requestNextChapter()
}
