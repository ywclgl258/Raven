package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [ReaderProgressStore] 的仓储与运行时依赖。 */
internal data class ReaderProgressStoreDependencies(
    val siteId: SiteId,
    val mediaId: String,
    val routeUrl: String,
    val isInvalidSiteId: Boolean,
    val historyRepository: HistoryRepository,
    val subscriptionRepository: SubscriptionRepository?,
    val preferencesRepository: PreferencesRepository,
    val dispatchers: AppDispatchers,
    val viewModelScope: CoroutineScope,
)

/** [ReaderProgressStore] 读取阅读状态与写入作用域的绑定。 */
internal data class ReaderProgressStoreBindings(
    val persistenceScope: CoroutineScope?,
    val clock: () -> Long,
    val state: () -> ReaderUiState,
    val seriesFor: (GalleryDetail) -> RavenRoute.ReaderParent?,
)

/** Captures viewport anchors and hands final writes to the application scope. */
internal class ReaderProgressStore(
    dependencies: ReaderProgressStoreDependencies,
    bindings: ReaderProgressStoreBindings,
) {
    private val siteId = dependencies.siteId
    private val mediaId = dependencies.mediaId
    private val routeUrl = dependencies.routeUrl
    private val isInvalidSiteId = dependencies.isInvalidSiteId
    private val dispatchers = dependencies.dispatchers
    private val viewModelScope = dependencies.viewModelScope
    private val persistenceScope = bindings.persistenceScope
    private val clock = bindings.clock
    private val state = bindings.state
    private val seriesFor = bindings.seriesFor

    private val writer = ReaderProgressWriter(
        dependencies.historyRepository,
        dependencies.subscriptionRepository,
        dependencies.preferencesRepository,
    )
    private var nextVersion = 0L
    private var primaryJob: Job? = null
    private var appendedJob: Job? = null
    private var pendingPrimary: ReaderProgressWrite? = null
    private var pendingAppended: ReaderProgressWrite? = null
    private var submitted: ReaderProgressWrite? = null
    private var finalJob: Job? = null
    private var stripHandoffInProgress = false

    @Synchronized
    fun schedule(page: Int, scrollOffsetPx: Int) {
        if (stripHandoffInProgress) return
        val viewport = state()
        val detail = viewport.detail ?: return
        val write = primarySnapshot(viewport, page, scrollOffsetPx) ?: return
        pendingPrimary = write
        primaryJob?.cancel()
        primaryJob = viewModelScope.launch(dispatchers.io) {
            delay(ReaderViewModel.PROGRESS_SAVE_DEBOUNCE_MS)
            val current = state()
            if (current.detail !== detail) return@launch
            if (writer.save(write.bindChapter(current, detail.item))) synchronized(this@ReaderProgressStore) {
                if (pendingPrimary === write) pendingPrimary = null
            }
        }
    }

    @Synchronized
    fun scheduleAppended(chapter: SerialStripChapter, page: Int, scrollOffsetPx: Int) {
        if (stripHandoffInProgress) return
        val write = snapshot(chapter.detail, chapter.mediaId, chapter.url, chapter.title,
            chapter.pageNumbers.size, page, scrollOffsetPx)?.bindChapter(state(), chapter.detail.item) ?: return
        pendingAppended = write
        appendedJob?.cancel()
        appendedJob = viewModelScope.launch(dispatchers.io) {
            delay(ReaderViewModel.PROGRESS_SAVE_DEBOUNCE_MS)
            val stillVisible = synchronized(this@ReaderProgressStore) {
                pendingAppended === write && state().activeStripChapterId == chapter.mediaId
            }
            if (stillVisible && writer.save(write)) synchronized(this@ReaderProgressStore) {
                if (pendingAppended === write) pendingAppended = null
            }
        }
    }

    @Synchronized
    fun flush() {
        val write = takeViewportSnapshot() ?: return
        submit(write)
    }

    suspend fun flushNow() {
        val write = synchronized(this) { takeViewportSnapshot() } ?: return
        withContext(dispatchers.io) { writer.save(write) }
    }

    /** The application job captures the write and writer without a reference to the store. */
    private fun submit(write: ReaderProgressWrite) {
        if (submitted === write && finalJob?.isActive == true) return
        if ((writer.lastSaved(write.progress.mediaId)?.version ?: 0L) >= write.version) return
        val progressWriter = writer
        submitted = write
        finalJob = (persistenceScope ?: viewModelScope).launch(dispatchers.io) { progressWriter.save(write) }
    }

    private fun takeViewportSnapshot(): ReaderProgressWrite? {
        if (stripHandoffInProgress) return null
        cancel()
        val viewport = state()
        val activeChapterId = viewport.activeStripChapterId
        if (activeChapterId != null) return pendingAppended?.takeIf { it.progress.mediaId == activeChapterId }
        pendingAppended = null
        return primaryForFlush(viewport)
    }

    private fun primaryForFlush(viewport: ReaderUiState): ReaderProgressWrite? {
        val item = viewport.detail?.item ?: return null
        val page = viewport.currentPage
        if (viewport.albumBlockSize != null && page !in viewport.bufferState.pages) {
            return pendingPrimary?.takeIf { it.progress.mediaId == viewport.mediaId }
        }
        val offset = viewport.stripScrollOffsetPx
        val matches = { write: ReaderProgressWrite ->
            write.progress.currentPage == page && write.progress.scrollOffsetPx == offset
        }
        val anchor = pendingPrimary?.takeIf(matches) ?: primarySnapshot(viewport, page, offset) ?: return null
        val write = anchor.bindChapter(viewport, item)
        val saved = writer.lastSaved(write.progress.mediaId)
        if (saved != null && matches(saved) && saved.completedChapterId == write.completedChapterId) return null
        pendingPrimary = anchor
        return write
    }

    @Synchronized
    fun clearPending() {
        pendingAppended = null
        appendedJob?.cancel()
        appendedJob = null
    }

    @Synchronized
    fun persistPrimaryAnchorBeforeAppended(viewport: ReaderUiState) {
        if (pendingPrimary == null) return
        primaryJob?.cancel()
        primaryJob = null
        primaryForFlush(viewport)?.let(::submit)
    }

    suspend fun completeStripChapter(viewport: ReaderUiState) {
        val tail = viewport.appendedChapters.lastOrNull()
        val detail = tail?.detail ?: viewport.detail ?: return
        val total = tail?.pageNumbers?.size ?: viewport.totalPages
        val offset = if (tail != null) viewport.activeStripChapterOffsetPx else viewport.stripScrollOffsetPx
        val (jobs, write) = synchronized(this) {
            stripHandoffInProgress = true
            pendingAppended = null
            val jobs = listOfNotNull(primaryJob, appendedJob, finalJob)
            cancel()
            val write = snapshot(detail, tail?.mediaId ?: mediaId, tail?.url ?: detail.item.url,
                detail.item.title, total, total, offset, completed = true)?.bindChapter(viewport, detail.item)
            jobs to write
        }
        jobs.forEach { it.join() }
        if (write != null) writer.write(write)
    }

    @Synchronized
    fun resumeAfterStripHandoff() {
        stripHandoffInProgress = false
    }

    /** Cancels viewport-owned jobs. A submitted final snapshot belongs to the persistence scope. */
    @Synchronized
    fun cancel() {
        primaryJob?.cancel()
        primaryJob = null
        appendedJob?.cancel()
        appendedJob = null
    }

    private fun primarySnapshot(viewport: ReaderUiState, page: Int, offset: Int): ReaderProgressWrite? {
        val detail = viewport.detail ?: return null
        if (viewport.albumBlockSize != null && page !in viewport.bufferState.pages) return null
        return snapshot(detail, mediaId, detail.item.url, detail.item.title, viewport.totalPages, page, offset)
    }

    /** The catalogue may arrive after the viewport moves. Bind at persistence time without changing the anchor's timestamp. */
    private fun ReaderProgressWrite.bindChapter(viewport: ReaderUiState, item: MediaItem): ReaderProgressWrite {
        val chapter = viewport.chapters.boundSerialChapter(item, progress.seriesId, progress.mediaId) ?: return this
        val bound = if (progress.mediaId == progress.seriesId) {
            progress.copy(mediaId = chapter.id, url = chapter.url, title = chapter.title)
        } else progress
        return ReaderProgressWrite(version, bound, chapter.id)
    }

    private fun snapshot(
        detail: GalleryDetail,
        id: String,
        url: String,
        title: String,
        totalPages: Int,
        page: Int,
        offset: Int,
        completed: Boolean = false,
    ): ReaderProgressWrite? {
        if (isInvalidSiteId) return null
        val total = totalPages.coerceAtLeast(1)
        val series = seriesFor(detail)
        return ReaderProgressWrite(
            version = ++nextVersion,
            progress = ReadingProgress(
                siteId = siteId, mediaId = id, url = url.ifBlank { routeUrl }, title = title,
                coverUrl = detail.item.coverUrl, kind = detail.item.kind,
                currentPage = page.coerceIn(1, total), totalPages = total, completed = completed,
                updatedAt = clock(), scrollOffsetPx = offset.coerceAtLeast(0), seriesId = series?.seriesId,
                seriesTitle = series?.title?.takeIf(String::isNotBlank),
                seriesUrl = series?.url?.takeIf(String::isNotBlank),
            ),
            completedChapterId = null,
        )
    }

}
