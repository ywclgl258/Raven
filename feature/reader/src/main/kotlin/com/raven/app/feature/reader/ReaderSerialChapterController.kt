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

/** [ReaderSerialChapterController] 的仓储与运行时依赖。 */
internal data class ReaderSerialChapterControllerDependencies(
    val scope: CoroutineScope,
    val dispatchers: AppDispatchers,
    val route: RavenRoute.Reader,
    val siteId: SiteId,
    val mediaId: String,
    val offlineOnly: Boolean,
    val isInvalidSiteId: Boolean,
    val serialChapterLoader: SerialChapterLoader,
    val pageLoader: ReaderPageLoader,
    val appendedChapters: ReaderAppendedChapterCache,
    val progressStore: ReaderProgressStore,
)

/** [ReaderSerialChapterController] 与阅读会话之间的状态与回调绑定。 */
internal data class ReaderSerialChapterControllerBindings(
    val uiState: () -> ReaderUiState,
    val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
    val handoff: ReaderChapterHandoff,
    val supportsOriginalImages: () -> Boolean,
    val onVisiblePagesChanged: (anchorPage: Int, visiblePages: Set<Int>, scrollOffsetPx: Int) -> Unit,
    val retryPage: (Int) -> Unit,
    val dismissSheet: () -> Unit,
    val emitEvent: suspend (ReaderEvent) -> Unit,
    val tryEmitEvent: (ReaderEvent) -> Unit,
    val notice: (String) -> Unit,
)

/** Owns chapter transitions, series identity and the continuous STRIP viewport. */
internal class ReaderSerialChapterController(
    dependencies: ReaderSerialChapterControllerDependencies,
    bindings: ReaderSerialChapterControllerBindings,
) {
    internal val scope = dependencies.scope
    internal val dispatchers = dependencies.dispatchers
    internal val route = dependencies.route
    internal val mediaId = dependencies.mediaId
    internal val offlineOnly = dependencies.offlineOnly
    internal val isInvalidSiteId = dependencies.isInvalidSiteId
    internal val appendedChapters = dependencies.appendedChapters
    internal val progressStore = dependencies.progressStore
    internal val uiState = bindings.uiState
    internal val update = bindings.update
    internal val handoff = bindings.handoff
    internal val supportsOriginalImages = bindings.supportsOriginalImages
    internal val onVisiblePagesChanged = bindings.onVisiblePagesChanged
    internal val retryPage = bindings.retryPage
    internal val dismissSheet = bindings.dismissSheet
    internal val emitEvent = bindings.emitEvent
    internal val tryEmitEvent = bindings.tryEmitEvent
    internal val notice = bindings.notice

    internal val prefetcher = ReaderChapterPrefetcher(
        scope = scope,
        dispatchers = dispatchers,
        siteId = dependencies.siteId,
        mediaId = mediaId,
        offlineOnly = offlineOnly,
        isInvalidSiteId = isInvalidSiteId,
        uiState = uiState,
        update = update,
        serialChapterLoader = dependencies.serialChapterLoader,
        pageLoader = dependencies.pageLoader,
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
