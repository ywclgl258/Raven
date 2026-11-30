package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owns chapter transitions, series identity and the continuous STRIP viewport. */
internal class ReaderSerialChapterController(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val route: RavenRoute.Reader,
    siteId: SiteId,
    private val mediaId: String,
    private val offlineOnly: Boolean,
    private val isInvalidSiteId: Boolean,
    private val uiState: () -> ReaderUiState,
    private val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
    serialChapterLoader: SerialChapterLoader,
    pageLoader: ReaderPageLoader,
    private val appendedChapters: ReaderAppendedChapterCache,
    private val progressStore: ReaderProgressStore,
    private val handoff: ReaderChapterHandoff,
    private val supportsOriginalImages: () -> Boolean,
    private val onVisiblePagesChanged: (anchorPage: Int, visiblePages: Set<Int>, scrollOffsetPx: Int) -> Unit,
    private val retryPage: (Int) -> Unit,
    private val dismissSheet: () -> Unit,
    private val emitEvent: suspend (ReaderEvent) -> Unit,
    private val tryEmitEvent: (ReaderEvent) -> Unit,
    private val notice: (String) -> Unit,
) {
    private val prefetcher = ReaderChapterPrefetcher(
        scope = scope,
        dispatchers = dispatchers,
        siteId = siteId,
        mediaId = mediaId,
        offlineOnly = offlineOnly,
        isInvalidSiteId = isInvalidSiteId,
        uiState = uiState,
        update = update,
        serialChapterLoader = serialChapterLoader,
        pageLoader = pageLoader,
        chapters = appendedChapters,
        supportsOriginalImages = supportsOriginalImages,
    )

    private var chapterAdvanceJob: Job? = null
    private var chapterTransitionEmitted: Boolean = false
    private var handedOffChapter: PreparedReaderChapter? = null
    @Volatile
    private var activeSeriesMetadata: RavenRoute.ReaderParent? = null

    // ---- Chapter list lifecycle ----

    /** Clears prepared neighbours, pending transitions and series identity for a fresh gallery. */
    fun resetForReload() {
        prefetcher.reset()
        chapterAdvanceJob?.cancel()
        chapterTransitionEmitted = false
        handedOffChapter?.let(handoff::discard)
        handedOffChapter = null
        progressStore.resumeAfterStripHandoff()
        appendedChapters.closeAll()
        activeSeriesMetadata = null
        update {
            it.copy(
                previousChapter = null,
                nextChapter = null,
                chapters = emptyList(),
                isChapterListReady = false,
                isChapterListLoading = false,
                chapterListError = null,
                isChapterTransitionLoading = false,
                appendedChapters = emptyList(),
                activeStripChapterId = null,
                activeStripChapterTitle = null,
                activeStripChapterPage = null,
                activeStripChapterOffsetPx = 0,
                activeStripChapterTotalPages = null,
                isAppendingNextChapter = false,
                appendNextChapterError = null,
                hasReachedFinalSerialChapter = false,
            )
        }
    }

    /** Records the series identity of the freshly loaded primary detail. */
    fun onDetailLoaded(detail: GalleryDetail) {
        activeSeriesMetadata = resolveSeriesMetadata(detail)
    }

    /** The series identity used by the reading-progress pipeline for chapter rows. */
    fun seriesFor(detail: GalleryDetail): RavenRoute.ReaderParent? =
        activeSeriesMetadata ?: resolveSeriesMetadata(detail).also { activeSeriesMetadata = it }

    fun prepare(detail: GalleryDetail, catalog: List<MediaItem>? = null) = prefetcher.prepare(detail, catalog)

    fun refreshChapters() {
        val detail = uiState().detail ?: return
        if (!uiState().isSerialComic || isInvalidSiteId) return
        prefetcher.refresh(detail)
    }

    fun preloadNextSerialChapterIfNeeded(forceRetry: Boolean = false) =
        prefetcher.preloadNextSerialChapterIfNeeded(forceRetry)

    fun warmNextChapter(forceRetry: Boolean = false) {
        val state = uiState()
        if (!state.isLoading && state.isSerialComic && !isInvalidSiteId && !chapterTransitionEmitted) {
            prefetcher.warmNextChapter(forceRetry)
        }
    }

    fun onStripChapterPullReleased() {
        val state = uiState()
        if (!state.isSerialComic || state.preferences.mode != ReaderMode.STRIP || state.isLoading ||
            state.isAppendingNextChapter || chapterTransitionEmitted || chapterAdvanceJob?.isActive == true
        ) return
        val target = state.nextStripChapter ?: return
        val warming = prefetcher.warmNextChapter(forceRetry = true) ?: return

        update { it.copy(isChapterTransitionLoading = true) }
        chapterAdvanceJob = scope.launch(dispatchers.main) {
            try {
                val prepared = warming.await() ?: return@launch
                val current = uiState()
                if (current.nextStripChapter != target || current.preferences.mode != ReaderMode.STRIP) return@launch
                withContext(dispatchers.io) { progressStore.completeStripChapter(current) }
                handedOffChapter = prepared
                handoff.offer(prepared)
                chapterTransitionEmitted = true
                emitEvent(ReaderEvent.OpenChapter(target, seriesFor(requireNotNull(current.detail))))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                handedOffChapter?.let(handoff::discard)
                handedOffChapter = null
                chapterTransitionEmitted = false
                notice(error.message?.takeIf(String::isNotBlank) ?: "下一话加载失败，请重试")
            } finally {
                if (!chapterTransitionEmitted) progressStore.resumeAfterStripHandoff()
                update { it.copy(isChapterTransitionLoading = false) }
            }
        }
    }

    // ---- Chapter navigation ----

    fun openPreviousChapter() {
        requestChapter(SerialChapterDirection.PREVIOUS)
    }

    fun openNextChapter() {
        requestChapter(SerialChapterDirection.NEXT)
    }

    fun requestNextChapterAtBoundary(): Boolean = requestChapter(SerialChapterDirection.NEXT)

    fun openChapter(chapter: MediaItem) {
        val detail = uiState().detail ?: return
        val state = uiState()
        // In continuous STRIP mode the viewport may already be inside an appended chapter, so the
        // current-chapter identity must come from that chapter rather than the primary detail.
        val activeChapter = if (state.preferences.mode == ReaderMode.STRIP) {
            state.appendedChapters.firstOrNull { it.mediaId == state.displayMediaId }
        } else {
            null
        }
        val hints = if (activeChapter != null) {
            listOfNotNull(
                activeChapter.detail.item.id,
                activeChapter.detail.item.extra["chapterId"],
                activeChapter.detail.item.extra["chapterUuid"],
                activeChapter.detail.item.extra["chapterHid"],
            )
        } else {
            listOfNotNull(
                detail.item.id,
                detail.item.extra["chapterId"],
                detail.item.extra["chapterUuid"],
                detail.item.extra["chapterHid"],
            )
        }
        val isCurrent = isMatchingSerialChapter(
            chapter = chapter,
            currentChapterId = activeChapter?.mediaId ?: state.displayMediaId,
            currentChapterUrl = activeChapter?.url ?: detail.item.extra["chapterUrl"].orEmpty(),
            hints = hints,
        )
        dismissSheet()
        if (!isCurrent) requestChapter(direction = null, requestedChapter = chapter)
    }

    private fun requestChapter(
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

    fun onChapterNavigationFailed() {
        chapterTransitionEmitted = false
        handedOffChapter?.let(handoff::discard)
        handedOffChapter = null
        progressStore.resumeAfterStripHandoff()
        update { it.copy(isChapterTransitionLoading = false) }
        notice("无法打开所选章节，请重试")
    }

    fun onScreenStarted() {
        if (chapterAdvanceJob?.isActive != true) {
            chapterTransitionEmitted = false
            progressStore.resumeAfterStripHandoff()
        }
    }

    /** Cancels in-flight chapter work; safe from `onCleared`. */
    fun cancel() {
        prefetcher.cancelAll()
        chapterAdvanceJob?.cancel()
    }

    // ---- Continuous STRIP appended-chapter viewport ----

    fun onStripViewportProgress(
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

    fun retryAppendedChapterPage(chapterMediaId: String, pageNumber: Int) {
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

    fun jumpToAppendedChapter(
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

    private fun attach(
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

    private fun resolveSeriesMetadata(detail: GalleryDetail): RavenRoute.ReaderParent? =
        resolveReaderParent(detail, route.parent)
}
