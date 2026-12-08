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
    internal val scope: CoroutineScope,
    internal val dispatchers: AppDispatchers,
    internal val route: RavenRoute.Reader,
    siteId: SiteId,
    internal val mediaId: String,
    internal val offlineOnly: Boolean,
    internal val isInvalidSiteId: Boolean,
    internal val uiState: () -> ReaderUiState,
    internal val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
    serialChapterLoader: SerialChapterLoader,
    pageLoader: ReaderPageLoader,
    internal val appendedChapters: ReaderAppendedChapterCache,
    internal val progressStore: ReaderProgressStore,
    internal val handoff: ReaderChapterHandoff,
    internal val supportsOriginalImages: () -> Boolean,
    internal val onVisiblePagesChanged: (anchorPage: Int, visiblePages: Set<Int>, scrollOffsetPx: Int) -> Unit,
    internal val retryPage: (Int) -> Unit,
    internal val dismissSheet: () -> Unit,
    internal val emitEvent: suspend (ReaderEvent) -> Unit,
    internal val tryEmitEvent: (ReaderEvent) -> Unit,
    internal val notice: (String) -> Unit,
) {
    internal val prefetcher = ReaderChapterPrefetcher(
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

    internal var chapterAdvanceJob: Job? = null
    internal var chapterTransitionEmitted: Boolean = false
    internal var handedOffChapter: PreparedReaderChapter? = null
    @Volatile
    internal var activeSeriesMetadata: RavenRoute.ReaderParent? = null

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

    /** Cancels in-flight chapter work; safe from `onCleared`. */
    fun cancel() {
        prefetcher.cancelAll()
        chapterAdvanceJob?.cancel()
    }

    internal fun resolveSeriesMetadata(detail: GalleryDetail): RavenRoute.ReaderParent? =
        resolveReaderParent(detail, route.parent)
}
