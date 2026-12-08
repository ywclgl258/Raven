package com.raven.app.feature.reader

import com.raven.app.core.model.ReaderMode

// ---- Continuous STRIP appended-chapter viewport (split from chapter navigation) ----

internal fun ReaderSerialChapterController.onStripViewportProgress(
    anchorChapterId: String,
    anchorPage: Int,
    visiblePagesByChapter: Map<String, Set<Int>>,
    scrollOffsetPx: Int,
    remainingItemsToBottom: Int,
) {
    val state = uiState()
    if (chapterTransitionEmitted) return
    if (anchorChapterId == mediaId) {
        progressStore.clearPending()
        if (state.activeStripChapterId != null) {
            update {
                it.copy(
                    activeStripChapterId = null,
                    activeStripChapterTitle = null,
                    activeStripChapterPage = null,
                    activeStripChapterOffsetPx = 0,
                    activeStripChapterTotalPages = null,
                )
            }
        }
        onVisiblePagesChanged(
            anchorPage,
            visiblePagesByChapter[mediaId].orEmpty().ifEmpty { setOf(anchorPage) },
            scrollOffsetPx,
        )
    } else {
        val chapter = state.appendedChapters.firstOrNull { it.mediaId == anchorChapterId }
        if (chapter != null) {
            if (state.activeStripChapterId == null) {
                progressStore.persistPrimaryAnchorBeforeAppended(state)
            }
            val safePage = nearestPageIn(chapter.pageNumbers, anchorPage)
            update {
                it.copy(
                    activeStripChapterId = chapter.mediaId,
                    activeStripChapterTitle = chapter.title,
                    activeStripChapterPage = safePage,
                    activeStripChapterOffsetPx = scrollOffsetPx.coerceAtLeast(0),
                    activeStripChapterTotalPages = chapter.pageNumbers.size,
                )
            }
            progressStore.scheduleAppended(
                chapter = chapter,
                page = safePage,
                scrollOffsetPx = scrollOffsetPx,
            )
        }
    }

    // Update decode window for every visible appended chapter (and reattach if trimmed earlier).
    visiblePagesByChapter.forEach { (chapId, pages) ->
        if (chapId != mediaId && pages.isNotEmpty()) {
            val chapter = state.appendedChapters.firstOrNull { it.mediaId == chapId }
            val existingBuffer = appendedChapters.bufferFor(chapId)
            if (existingBuffer != null) {
                existingBuffer.updateWindow(page = pages.min(), visible = pages)
            } else if (chapter != null) {
                attach(
                    chapter = chapter,
                    preferOriginal = supportsOriginalImages() && state.preferences.preferOriginalImages,
                    initialPage = pages.min(),
                    initialVisible = pages,
                )
            }
        }
    }
    appendedChapters.trimAround(
        activeChapterId = if (anchorChapterId == mediaId) null else anchorChapterId,
        orderedChapterIds = state.appendedChapters.map { it.mediaId },
    )

    if (remainingItemsToBottom <= 2) warmNextChapter()
}

internal fun ReaderSerialChapterController.retryAppendedChapterPage(chapterMediaId: String, pageNumber: Int) {
    if (chapterMediaId == mediaId) {
        retryPage(pageNumber)
        return
    }
    if (appendedChapters.retry(chapterMediaId, pageNumber)) return
    val chapter = uiState().appendedChapters.firstOrNull { it.mediaId == chapterMediaId } ?: return
    attach(
        chapter = chapter,
        preferOriginal = supportsOriginalImages() && uiState().preferences.preferOriginalImages,
    )
}

internal fun ReaderSerialChapterController.jumpToAppendedChapter(
    chapterId: String,
    page: Int,
    scrollOffsetPx: Int,
    closeOverlays: Boolean,
) {
    val state = uiState()
    if (state.preferences.mode != ReaderMode.STRIP) return
    val activeChapter = state.appendedChapters.firstOrNull { it.mediaId == chapterId } ?: return
    val safeOffset = scrollOffsetPx.coerceAtLeast(0)
    val target = nearestPageIn(activeChapter.pageNumbers, page)
    if (state.activeStripChapterId == null) {
        progressStore.persistPrimaryAnchorBeforeAppended(state)
    }
    update {
        it.copy(
            activeStripChapterId = activeChapter.mediaId,
            activeStripChapterTitle = activeChapter.title,
            activeStripChapterPage = target,
            activeStripChapterOffsetPx = safeOffset,
            activeStripChapterTotalPages = activeChapter.pageNumbers.size,
            activeSheet = if (closeOverlays) ReaderSheet.NONE else it.activeSheet,
            activeQuickPanel = if (closeOverlays) ReaderQuickPanel.NONE else it.activeQuickPanel,
        )
    }
    val buffer = appendedChapters.bufferFor(activeChapter.mediaId)
    if (buffer != null) {
        buffer.updateWindow(page = target, visible = setOf(target))
    } else {
        attach(
            chapter = activeChapter,
            preferOriginal = supportsOriginalImages() && state.preferences.preferOriginalImages,
            initialPage = target,
            initialVisible = setOf(target),
        )
    }
    tryEmitEvent(
        ReaderEvent.ScrollToPage(
            page = target,
            scrollOffsetPx = safeOffset,
            chapterId = activeChapter.mediaId,
        ),
    )
    progressStore.scheduleAppended(
        chapter = activeChapter,
        page = target,
        scrollOffsetPx = safeOffset,
    )
}

internal fun ReaderSerialChapterController.attach(
    chapter: SerialStripChapter,
    preferOriginal: Boolean,
    initialPage: Int? = null,
    initialVisible: Set<Int>? = null,
) = appendedChapters.attach(
    chapter = chapter,
    preferOriginal = preferOriginal,
    initialPage = initialPage,
    initialVisible = initialVisible,
)
