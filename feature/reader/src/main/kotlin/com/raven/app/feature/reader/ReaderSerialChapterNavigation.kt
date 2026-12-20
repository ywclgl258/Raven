package com.raven.app.feature.reader

import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// ---- Chapter navigation ----

internal fun ReaderSerialChapterController.openPreviousChapter() {
    requestChapter(SerialChapterDirection.PREVIOUS)
}

internal fun ReaderSerialChapterController.openNextChapter() {
    requestChapter(SerialChapterDirection.NEXT)
}

internal fun ReaderSerialChapterController.requestNextChapterAtBoundary(): Boolean =
    requestChapter(SerialChapterDirection.NEXT)

internal fun ReaderSerialChapterController.openChapter(chapter: MediaItem) {
    val current = uiState().chapterTarget() ?: return
    dismissSheet()
    if (!current.matches(chapter)) requestChapter(direction = null, requestedChapter = chapter)
}

private fun ReaderSerialChapterController.requestChapter(
    direction: SerialChapterDirection?,
    requestedChapter: MediaItem? = null,
): Boolean {
    val detail = uiState().detail ?: return false
    if (!uiState().isSerialComic || isInvalidSiteId) return false
    if (chapterTransitionEmitted || chapterAdvanceJob?.isActive == true) return true

    chapterAdvanceJob = scope.launch(dispatchers.io) {
        update { it.copy(isChapterTransitionLoading = true) }
        try {
            prefetcher.awaitList()
            prefetcher.ensurePrepared(detail)
            val target = requestedChapter ?: when (direction) {
                SerialChapterDirection.PREVIOUS -> uiState().effectivePreviousChapter ?: prefetcher.prepared(direction)
                SerialChapterDirection.NEXT -> uiState().effectiveNextChapter ?: prefetcher.prepared(direction)
                null -> null
            }
            if (target == null) {
                notice(
                    when (direction) {
                        SerialChapterDirection.PREVIOUS -> "已经是第一话"
                        SerialChapterDirection.NEXT -> "已经是最后一话"
                        null -> "所选章节不可用"
                    },
                )
                return@launch
            }

            target.chapterRestriction?.takeUnless { uiState().offlineOnly }?.let {
                notice(it)
                return@launch
            }
            chapterTransitionEmitted = true
            progressStore.flush()
            emitEvent(
                ReaderEvent.OpenChapter(
                    nextItem = target,
                    parent = route.parent?.takeIf { it.seriesId.isNotBlank() } ?: activeSeriesMetadata,
                ),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            val message = error.message?.takeIf(String::isNotBlank) ?: "章节加载失败，请重试"
            update {
                it.copy(isChapterListLoading = false, chapterListError = message)
            }
            notice(message)
        } finally {
            update { it.copy(isChapterTransitionLoading = false) }
        }
    }
    return true
}

internal fun ReaderSerialChapterController.onChapterNavigationFailed() {
    chapterTransitionEmitted = false
    handedOffChapter?.let(handoff::discard)
    handedOffChapter = null
    progressStore.resumeAfterStripHandoff()
    update { it.copy(isChapterTransitionLoading = false) }
    notice("无法打开所选章节，请重试")
}

internal fun ReaderSerialChapterController.onScreenStarted() {
    if (chapterAdvanceJob?.isActive != true) {
        chapterTransitionEmitted = false
        progressStore.resumeAfterStripHandoff()
    }
}
