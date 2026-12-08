package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.media.reader.ReaderBuffer
import com.raven.app.core.media.reader.ReaderBufferState
import com.raven.app.core.model.ImageUpscaleMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns the per-appended-chapter [ReaderBuffer]s used by the continuous STRIP reader: decode windows,
 * bitmap budgets, retry state and the ratio cache shared with the prefetcher.
 */
internal class ReaderAppendedChapterCache(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val pageLoader: ReaderPageLoader,
    private val uiState: () -> ReaderUiState,
    private val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
    private val memoryBudgetBytes: () -> Long,
    private val maxConcurrency: () -> Int,
    private val prefetchAhead: () -> Int,
    private val autoTrim: ReaderAutoTrim,
    private val viewportDecodeBudget: () -> Long = { 0L },
) {
    private val buffers = ConcurrentHashMap<String, ReaderBuffer<LoadedReaderPage>>()
    private val collectJobs = ConcurrentHashMap<String, Job>()
    private val ratios = ConcurrentHashMap<String, MutableMap<Int, Float>>()

    fun bufferFor(chapterId: String): ReaderBuffer<LoadedReaderPage>? = buffers[chapterId]

    /** Decode-window ratio map for a chapter; created on demand and shared with the prefetcher. */
    fun ratiosFor(chapterId: String): MutableMap<Int, Float> =
        ratios.getOrPut(chapterId) { ConcurrentHashMap() }


    fun fromPrepared(prepared: PreparedReaderChapter): SerialStripChapter {
        val (item, snapshot, links, preferOriginal) = prepared
        val detail = snapshot.detail
        val ratioMap = ratiosFor(item.id)
        for (page in detail.pages) {
            val width = page.width ?: continue
            val height = page.height ?: continue
            if (width > 0 && height > 0) ratioMap.putIfAbsent(page.index, width.toFloat() / height)
        }
        return SerialStripChapter(
            mediaId = item.id,
            title = item.title.ifBlank { detail.item.title },
            url = item.url,
            detail = detail,
            sourceRoot = snapshot.sourceRoot,
            pageNumbers = (1..maxOf(detail.pageCount, detail.pages.size)).toList(),
            pageAspectRatios = ratioMap.toMap(),
            preparedPageLinks = links,
            preparedPreferOriginal = preferOriginal,
        )
    }

    /** (Re)creates the buffer for an appended chapter and mirrors its window into the UI state. */
    fun attach(
        chapter: SerialStripChapter,
        preferOriginal: Boolean,
        initialPage: Int? = null,
        initialVisible: Set<Int>? = null,
        upscaleMode: ImageUpscaleMode = uiState().imageUpscaleMode,
    ) {
        val chapterId = chapter.mediaId
        collectJobs.remove(chapterId)?.cancel()
        buffers.remove(chapterId)?.close()
        val ratioMap = ratiosFor(chapterId)
        val perChapterBudget = (memoryBudgetBytes() / 2L).coerceAtLeast(16L * 1024L * 1024L)
        val buffer = ReaderBuffer<LoadedReaderPage>(
            pageNumbers = chapter.pageNumbers,
            scope = scope,
            byteSizeOf = { it.byteSize },
            aspectRatioOf = { it.aspectRatio },
            offscreenBudgetBytes = perChapterBudget,
            maxConcurrency = maxConcurrency(),
            sharedRatios = ratioMap,
            prefetchAhead = prefetchAhead().coerceAtLeast(3),
            loader = { pageNumber, forceReload ->
                pageLoader.loadRenderedPage(
                    detail = chapter.detail,
                    pageIndex = pageNumber,
                    preferOriginal = preferOriginal,
                    forceReload = forceReload,
                    offlineOnly = false,
                    sourceRoot = chapter.sourceRoot,
                    preparedPage = chapter.preparedPageLinks[pageNumber].takeIf { preferOriginal == chapter.preparedPreferOriginal },
                    upscaleMode = upscaleMode,
                    maxDecodePixels = viewportDecodeBudget(),
                    allowAi = false,
                )
                    .also { autoTrim.onDecoded(chapterId, pageNumber, it) }
            },
        )
        buffers[chapterId] = buffer
        val collectJob = scope.launch(dispatchers.main) {
            buffer.state.collectLatest { bufState ->
                update { state ->
                    val idx = state.appendedChapters.indexOfFirst { it.mediaId == chapterId }
                    if (idx < 0) return@update state
                    val updated = state.appendedChapters.toMutableList()
                    val current = updated[idx]
                    updated[idx] = current.copy(
                        bufferState = bufState,
                        pageAspectRatios = if (bufState.ratios.isEmpty()) ratioMap.toMap() else bufState.ratios,
                    )
                    state.copy(appendedChapters = updated)
                }
            }
        }
        collectJobs[chapterId] = collectJob
        val anchor = initialPage?.let { nearestPageIn(chapter.pageNumbers, it) }
            ?: chapter.pageNumbers.firstOrNull()
            ?: 1
        val visible = initialVisible
            ?.filter { it in chapter.pageNumbers }
            ?.toSet()
            ?.ifEmpty { setOf(anchor) }
            ?: setOf(anchor)
        buffer.updateWindow(page = anchor, visible = visible)
    }

    /** Retries a page when the chapter still has a live buffer. Returns false when it must be reattached. */
    fun retry(chapterId: String, pageNumber: Int): Boolean {
        val existing = buffers[chapterId] ?: return false
        existing.retry(pageNumber)
        return true
    }

    fun updateWindow(chapterId: String, page: Int, visible: Set<Int>) {
        buffers[chapterId]?.updateWindow(page = page, visible = visible)
    }

    /** Trims decoded buffers outside [keepRadius] of [activeChapterId] while keeping cached aspect ratios. */
    fun trimAround(
        activeChapterId: String?,
        orderedChapterIds: List<String>,
        keepRadius: Int = 1,
    ) {
        if (orderedChapterIds.isEmpty()) return
        val keepIds = if (activeChapterId == null) {
            orderedChapterIds.take((keepRadius + 1).coerceAtLeast(1)).toSet()
        } else {
            val activeIdx = orderedChapterIds.indexOf(activeChapterId)
            if (activeIdx < 0) {
                orderedChapterIds.take((keepRadius + 1).coerceAtLeast(1)).toSet()
            } else {
                val from = (activeIdx - keepRadius).coerceAtLeast(0)
                val to = (activeIdx + keepRadius).coerceAtMost(orderedChapterIds.lastIndex)
                orderedChapterIds.subList(from, to + 1).toSet()
            }
        }
        val toEvict = buffers.keys.filter { it !in keepIds }
        if (toEvict.isEmpty()) return
        val evictedSet = toEvict.toHashSet()
        for (chapterId in toEvict) {
            collectJobs.remove(chapterId)?.cancel()
            buffers.remove(chapterId)?.close()
        }
        // Clear strong LoadedReaderPage.bitmap references in UI state while preserving cached
        // pageAspectRatios so reverse scrolling never causes placeholder height jumps.
        update { state ->
            if (state.appendedChapters.none { it.mediaId in evictedSet }) return@update state
            state.copy(
                appendedChapters = state.appendedChapters.map { chapter ->
                    if (chapter.mediaId in evictedSet) {
                        val preservedRatios = chapter.pageAspectRatios.ifEmpty { ratios[chapter.mediaId]?.toMap().orEmpty() }
                        chapter.copy(
                            bufferState = ReaderBufferState(),
                            pageAspectRatios = preservedRatios,
                        )
                    } else {
                        chapter
                    }
                },
            )
        }
    }

    /** Reattaches currently live appended chapter buffers (e.g. after budget/prefetch/concurrency changes). */
    fun reattachLiveBuffers(
        chapters: List<SerialStripChapter>,
        preferOriginal: Boolean,
        upscaleMode: ImageUpscaleMode = uiState().imageUpscaleMode,
    ) {
        val byId = chapters.associateBy { it.mediaId }
        val activeIds = buffers.keys.toList()
        for (chapterId in activeIds) {
            val chapter = byId[chapterId] ?: continue
            val existingState = buffers[chapterId]?.state?.value ?: chapter.bufferState
            val anchor = existingState.anchorPage.takeIf { it > 0 }
            val visible = existingState.visiblePages.takeIf { it.isNotEmpty() }
            attach(
                chapter = chapter,
                preferOriginal = preferOriginal,
                initialPage = anchor,
                initialVisible = visible,
                upscaleMode = upscaleMode,
            )
        }
    }

    /** Cancels collectors and closes every buffer; safe to call from `onCleared`. */
    fun closeAll() {
        collectJobs.values.forEach { it.cancel() }
        collectJobs.clear()
        buffers.values.forEach { it.close() }
        buffers.clear()
        ratios.clear()
    }
}
