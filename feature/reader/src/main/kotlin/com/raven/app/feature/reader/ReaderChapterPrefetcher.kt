package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class PreparedReaderChapter(
    val item: MediaItem,
    val snapshot: OfflineGallerySnapshot,
    val pageLinks: Map<Int, GalleryPage>,
    val preferOriginal: Boolean,
    val catalog: List<MediaItem>,
)

/** Holds the prepared chapter between two consecutive Reader destinations. */
internal class ReaderChapterHandoff {
    private val pending = AtomicReference<PreparedReaderChapter?>()

    fun offer(chapter: PreparedReaderChapter) {
        pending.set(chapter)
    }

    fun take(route: RavenRoute.Reader): PreparedReaderChapter? = pending.getAndSet(null)?.takeIf {
        !route.offlineOnly && route.siteId == it.item.siteId.value &&
            route.mediaId == it.item.id && route.url == it.item.url
    }

    fun discard(chapter: PreparedReaderChapter) {
        pending.compareAndSet(chapter, null)
    }
}

/**
 * Streams completed offline downloads for the active site into the reader UI state so the
 * chapter sheet can show per-chapter download badges and the 已下载 filter without a query per
 * chapter. Mirrors [ReaderChapterReadState]; absent when the download gateway is not wired.
 */
internal class ReaderChapterDownloads(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val siteId: SiteId,
    private val isInvalidSiteId: Boolean,
    private val gateway: GalleryDownloadGateway?,
    private val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
) {
    fun observe() {
        val gateway = gateway ?: return
        if (isInvalidSiteId) return
        observeCompletedChapterDownloads(scope, dispatchers, gateway, siteId) { completed ->
            update { it.copy(downloadedChapterIds = completed) }
        }
    }
}

/** Direction of a serial-chapter step; `null` means an explicit chapter was requested. */
internal enum class SerialChapterDirection {
    PREVIOUS,
    NEXT,
}

/** Owns the chapter list, warmed next chapter, and append job for continuous STRIP reading. */
internal class ReaderChapterPrefetcher(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val siteId: SiteId,
    private val mediaId: String,
    private val offlineOnly: Boolean,
    private val isInvalidSiteId: Boolean,
    private val uiState: () -> ReaderUiState,
    private val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
    private val serialChapterLoader: SerialChapterLoader,
    private val pageLoader: ReaderPageLoader,
    private val chapters: ReaderAppendedChapterCache,
    private val supportsOriginalImages: () -> Boolean,
) {
    private var chapterJob: Job? = null
    private var appendJob: Job? = null
    private var warmJob: Deferred<PreparedReaderChapter?>? = null
    private var warmTarget: MediaItem? = null
    private var preparedNext: MediaItem? = null
    private var preparedPrevious: MediaItem? = null
    private var prepared = false

    /** Drops prepared neighbours and cancels the chapter list (new gallery loaded). */
    fun reset() {
        cancelAll()
        chapterJob = null
        appendJob = null
        warmJob = null
        warmTarget = null
        prepared = false
        preparedNext = null
        preparedPrevious = null
    }

    /** Cancels in-flight chapter work; safe from `onCleared`. */
    fun cancelAll() {
        chapterJob?.cancel()
        appendJob?.cancel()
        warmJob?.cancel()
    }

    fun prepared(direction: SerialChapterDirection?): MediaItem? = when (direction) {
        SerialChapterDirection.PREVIOUS -> preparedPrevious
        SerialChapterDirection.NEXT -> preparedNext
        null -> null
    }

    /** Joins an in-flight chapter list load before reading the prepared neighbours. */
    suspend fun awaitList() {
        chapterJob?.join()
    }

    /** Loads the chapter list when it is not prepared yet (used right before a chapter step). */
    suspend fun ensurePrepared(detail: GalleryDetail) {
        if (prepared) return
        update { it.copy(isChapterListLoading = true, chapterListError = null) }
        cacheAdjacentChapters(serialChapterLoader.loadChapters(siteId, detail), detail)
    }

    /** Rebuilds the chapter list from scratch. */
    fun refresh(detail: GalleryDetail) {
        chapterJob?.cancel()
        warmJob?.cancel()
        warmJob = null
        warmTarget = null
        prepared = false
        prepare(detail)
    }

    fun prepare(detail: GalleryDetail, catalog: List<MediaItem>? = null) {
        if (!uiState().isSerialComic) return
        if (catalog != null) {
            cacheAdjacentChapters(catalog, detail)
            return
        }
        chapterJob = scope.launch(dispatchers.io) {
            update {
                it.copy(isChapterListLoading = true, chapterListError = null)
            }
            try {
                cacheAdjacentChapters(serialChapterLoader.loadChapters(siteId, detail), detail)
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                update {
                    it.copy(
                        isChapterListLoading = false,
                        chapterListError = error.message?.takeIf(String::isNotBlank) ?: "章节加载失败，请重试",
                    )
                }
            }
        }
    }

    private fun cacheAdjacentChapters(
        chapters: List<MediaItem>,
        detail: GalleryDetail,
    ) {
        val hints = listOfNotNull(
            detail.item.extra["chapterId"],
            detail.item.extra["chapterUuid"],
            detail.item.extra["chapterHid"],
        )
        val chapterUrlHint = detail.item.extra["chapterUrl"]?.trim().orEmpty()
        val currentIndex = chapters.indexOfFirst { chapter ->
            chapter.id == mediaId ||
                chapter.id == detail.item.id ||
                (chapterUrlHint.isNotEmpty() && chapter.url == chapterUrlHint) ||
                hints.any { hint ->
                    hint.isNotBlank() && (chapter.id == hint || chapter.id.endsWith(":$hint"))
                }
        }
        val previous = chapters.getOrNull(currentIndex - 1)?.takeIf { currentIndex > 0 && it.url.isNotBlank() }
        val next = chapters.getOrNull(currentIndex + 1)?.takeIf { currentIndex >= 0 && it.url.isNotBlank() }
        preparedPrevious = previous
        preparedNext = next
        prepared = true
        update {
            it.copy(
                previousChapter = previous,
                nextChapter = next,
                chapters = chapters,
                isChapterListReady = true,
                isChapterListLoading = false,
                chapterListError = null,
                hasReachedFinalSerialChapter = next == null && chapters.isNotEmpty() && currentIndex >= 0,
            )
        }
    }

    fun warmNextChapter(forceRetry: Boolean = false): Deferred<PreparedReaderChapter?>? {
        val state = uiState()
        return state.nextStripChapter?.let { warmChapter(it, forceRetry) }
    }

    private fun warmChapter(target: MediaItem, forceRetry: Boolean = false): Deferred<PreparedReaderChapter?> {
        val current = warmJob
        if (warmTarget == target && current != null && !current.isCancelled &&
            (!forceRetry || current.isActive || uiState().appendNextChapterError == null)
        ) {
            return current
        }
        current?.cancel()
        warmTarget = target
        val catalog = uiState().chapters
        return scope.async(dispatchers.io) {
            update { it.copy(appendNextChapterError = null) }
            try {
                target.chapterRestriction?.let { throw SiteException.Forbidden(message = it, siteId = siteId) }
                val snapshot = pageLoader.loadDetail(siteId, target.id, target.url, offlineOnly = false)
                val detail = snapshot.detail
                detail.item.chapterRestriction?.let { throw SiteException.Forbidden(message = it, siteId = siteId) }
                val total = maxOf(detail.pageCount, detail.pages.size)
                check(total > 0) { "下一话暂无可加载图片" }
                val preferOriginal = supportsOriginalImages() && uiState().preferences.preferOriginalImages
                val pageLinks = LinkedHashMap<Int, GalleryPage>(3)
                for (page in 1..minOf(3, total)) {
                    try {
                        pageLoader.resolvePageLink(detail, page, preferOriginal)?.let { pageLinks[page] = it }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: SiteException.RateLimited) {
                        break
                    } catch (error: Exception) {
                        RavenLog.d("ReaderPrefetch", "Page link deferred to reader buffer (${error.javaClass.simpleName})")
                    }
                }
                coroutineContext.ensureActive()
                PreparedReaderChapter(target, snapshot, pageLinks, preferOriginal, catalog)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                coroutineContext.ensureActive()
                update {
                    it.copy(appendNextChapterError = error.message?.takeIf(String::isNotBlank) ?: "下一话加载失败")
                }
                null
            }
        }.also { warmJob = it }
    }

    /** Appends the next chapter without reloading the active viewport. */
    fun preloadNextSerialChapterIfNeeded(forceRetry: Boolean = false) {
        val state = uiState()
        if (offlineOnly || !state.isSerialComic || state.preferences.mode != ReaderMode.STRIP || isInvalidSiteId) return
        if (appendJob?.isActive == true || state.isChapterTransitionLoading || state.hasReachedFinalSerialChapter) return
        if (!forceRetry && state.appendNextChapterError != null) return

        appendJob = scope.launch(dispatchers.main) {
            update { it.copy(isAppendingNextChapter = true) }
            try {
                awaitList()
                val current = uiState()
                val baseDetail = current.detail ?: return@launch
                withContext(dispatchers.io) { ensurePrepared(baseDetail) }
                val tail = uiState()
                val target = tail.nextStripChapter ?: return@launch
                if (target.id == mediaId || tail.appendedChapters.any { it.mediaId == target.id }) return@launch
                val preparedChapter = checkNotNull(warmChapter(target, forceRetry).await()) {
                    uiState().appendNextChapterError ?: "下一话加载失败"
                }
                val latest = uiState()
                if (latest.nextStripChapter != target || latest.isChapterTransitionLoading || latest.preferences.mode != ReaderMode.STRIP) return@launch
                val newChapter = chapters.fromPrepared(preparedChapter)
                update {
                    val hasAnotherAfter = it.chapters.getOrNull(tail.stripTailChapterIndex + 2)?.url?.isNotBlank() == true
                    it.copy(appendedChapters = it.appendedChapters + newChapter, hasReachedFinalSerialChapter = !hasAnotherAfter)
                }
                chapters.attach(newChapter, supportsOriginalImages() && uiState().preferences.preferOriginalImages)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                update {
                    it.copy(
                        appendNextChapterError = error.message?.takeIf(String::isNotBlank) ?: "下一话加载失败",
                        smoothStripScroll = false,
                        snackbarMessage = if (it.smoothStripScroll) "下一话加载失败，连续滚动已暂停" else it.snackbarMessage,
                        snackbarEventId = if (it.smoothStripScroll) it.snackbarEventId + 1L else it.snackbarEventId,
                    )
                }
            } finally {
                update { it.copy(isAppendingNextChapter = false) }
            }
        }
    }
}
