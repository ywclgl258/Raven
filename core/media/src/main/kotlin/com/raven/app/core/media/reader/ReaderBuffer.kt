package com.raven.app.core.media.reader

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Owns the visible pages and bounded prefetch window for a reader session. */
class ReaderBuffer<T : Any>(
    private val pageNumbers: List<Int>,
    private val scope: CoroutineScope,
    private val byteSizeOf: (T) -> Long,
    private val aspectRatioOf: (T) -> Float? = { null },
    private val offscreenBudgetBytes: Long = DEFAULT_OFFSCREEN_BUDGET_BYTES,
    maxConcurrency: Int = MAX_CONCURRENT_LOADS,
    private val sharedRatios: MutableMap<Int, Float> = LinkedHashMap(),
    private val prefetchAhead: Int = PREFETCH_AHEAD,
    private val loader: suspend (pageNumber: Int, forceReload: Boolean) -> T,
) {
    private val stateLock = Any()
    private val loadedPages = LinkedHashMap<Int, T>()
    private val pageErrors = LinkedHashMap<Int, String>()
    private val activeJobs = LinkedHashMap<Int, Job>()
    private val evictedInCurrentAnchor = LinkedHashSet<Int>()
    private val permits = Semaphore(maxConcurrency.coerceAtLeast(1))
    private val effectivePrefetchAhead = prefetchAhead.coerceIn(0, MAX_PREFETCH_AHEAD)
    private var anchorPage = pageNumbers.firstOrNull() ?: 0
    private var visiblePages: Set<Int> = emptySet()
    private var lastOffscreenBytes = 0L
    private var disposed = false

    private val _state = MutableStateFlow(ReaderBufferState<T>(anchorPage = anchorPage, ratios = sharedRatios.toMap()))
    val state: StateFlow<ReaderBufferState<T>> = _state.asStateFlow()

    fun currentPages(): Map<Int, T> = synchronized(stateLock) { loadedPages.toMap() }
    fun currentErrors(): Map<Int, String> = synchronized(stateLock) { pageErrors.toMap() }
    fun currentRatios(): Map<Int, Float> = synchronized(stateLock) { sharedRatios.toMap() }

    fun updateWindow(page: Int, visible: Set<Int> = setOf(page)) {
        val toCancel = mutableListOf<Job>()
        val toStart = synchronized(stateLock) {
            if (disposed) return
            val index = pageNumbers.binarySearch(page)
            if (index < 0) return
            if (anchorPage != page) evictedInCurrentAnchor.clear()
            anchorPage = page
            visiblePages = visible.toSet()
            refreshWindowLocked(index, toCancel)
        }
        toCancel.forEach { it.cancel() }
        toStart.forEach { it.start() }
    }

    fun retry(pageNumber: Int) {
        val previousJob: Job?
        val jobToStart = synchronized(stateLock) {
            if (disposed || pageNumbers.binarySearch(pageNumber) < 0) return
            previousJob = activeJobs.remove(pageNumber)
            loadedPages.remove(pageNumber)
            pageErrors.remove(pageNumber)
            evictedInCurrentAnchor.remove(pageNumber)
            scheduleLocked(pageNumber, force = true, prefetch = false).also { emitSnapshotLocked() }
        }
        previousJob?.cancel()
        jobToStart?.start()
    }

    /** Swaps an already-loaded page (for example a classic preview) without a loading gap. */
    fun replacePage(pageNumber: Int, value: T): Boolean = synchronized(stateLock) {
        if (disposed || pageNumbers.binarySearch(pageNumber) < 0) return false
        loadedPages[pageNumber] = value
        pageErrors.remove(pageNumber)
        val anchorIndex = pageNumbers.binarySearch(anchorPage)
        if (anchorIndex >= 0) {
            lastOffscreenBytes = evictOffscreenPages(
                loadedPages = loadedPages,
                pageNumbers = pageNumbers,
                anchorIndex = anchorIndex,
                visiblePages = visiblePages,
                offscreenBudgetBytes = offscreenBudgetBytes,
                evictedPages = evictedInCurrentAnchor,
                byteSizeOf = byteSizeOf,
            )
        }
        emitSnapshotLocked()
        true
    }

    fun close() {
        val toCancel = synchronized(stateLock) {
            if (disposed) return
            disposed = true
            val jobs = activeJobs.values.toList()
            activeJobs.clear()
            loadedPages.clear()
            pageErrors.clear()
            evictedInCurrentAnchor.clear()
            lastOffscreenBytes = 0L
            emitSnapshotLocked()
            jobs
        }
        toCancel.forEach { it.cancel() }
    }

    private fun refreshWindowLocked(anchorIndex: Int, toCancel: MutableList<Job>): List<Job> {
        val start = (anchorIndex - PREFETCH_BEHIND).coerceAtLeast(0)
        val end = minOf(pageNumbers.size, anchorIndex + effectivePrefetchAhead + 1)
        val window = pageNumbers.subList(start, end)
        val keep = visiblePages + window
        activeJobs.entries.removeAll { (page, job) -> (page !in keep).also { if (it) toCancel += job } }
        loadedPages.keys.retainAll(keep)
        pageErrors.keys.retainAll(keep)

        val toStart = buildList {
            scheduleLocked(anchorPage, force = false, prefetch = false)?.let(::add)
            for (page in visiblePages) scheduleLocked(page, force = false, prefetch = false)?.let(::add)
            // Wait until the anchor either loads or reports an error before fetching neighbors.
            if (anchorPage in loadedPages || anchorPage in pageErrors) {
                for (page in window) scheduleLocked(page, force = false, prefetch = true)?.let(::add)
            }
        }
        lastOffscreenBytes = evictOffscreenPages(
            loadedPages, pageNumbers, anchorIndex, visiblePages, offscreenBudgetBytes, evictedInCurrentAnchor, byteSizeOf,
        )
        emitSnapshotLocked()
        return toStart
    }

    private fun scheduleLocked(number: Int, force: Boolean, prefetch: Boolean): Job? {
        if (!scope.isActive || number in activeJobs) return null
        if (!force && (number in loadedPages || number in pageErrors || (prefetch && number in evictedInCurrentAnchor))) {
            return null
        }
        pageErrors.remove(number)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val load = coroutineContext[Job]
            try {
                val result = permits.withPermit { loader(number, force) }
                ensureActive()
                val ratio = aspectRatioOf(result)?.takeIf { it.isFinite() && it > 0f }
                synchronized(stateLock) {
                    if (activeJobs[number] !== load || disposed) return@launch
                    if (ratio != null) sharedRatios[number] = ratio
                    loadedPages[number] = result
                    evictedInCurrentAnchor.remove(number)
                    pageErrors.remove(number)
                }
            } catch (error: Throwable) {
                if (error is CancellationException || (error !is Exception && error !is OutOfMemoryError)) throw error
                synchronized(stateLock) {
                    if (activeJobs[number] === load && !disposed) {
                        pageErrors[number] = error.message?.takeIf(String::isNotBlank) ?: "图页加载失败"
                    }
                }
            } finally {
                finishLoad(number, load)
            }
        }
        activeJobs[number] = job
        return job
    }

    private fun finishLoad(number: Int, load: Job?) {
        val toCancel = mutableListOf<Job>()
        val toStart = synchronized(stateLock) {
            if (activeJobs[number] !== load || disposed) return
            activeJobs.remove(number)
            if (number !in loadedPages && number !in pageErrors) {
                // A cancellation clears loading state without starting the same load again.
                emitSnapshotLocked()
                return
            }
            refreshWindowLocked(pageNumbers.binarySearch(anchorPage), toCancel)
        }
        toCancel.forEach { it.cancel() }
        toStart.forEach { it.start() }
    }

    private fun emitSnapshotLocked() {
        _state.value = ReaderBufferState(
            anchorPage = anchorPage,
            visiblePages = visiblePages,
            pages = loadedPages.toMap(),
            errors = pageErrors.toMap(),
            ratios = sharedRatios.toMap(),
            loadingPages = activeJobs.keys.toSet(),
            offscreenBytes = lastOffscreenBytes,
        )
    }

    companion object {
        const val LOW_RAM_OFFSCREEN_BUDGET_BYTES: Long = 32L * 1024L * 1024L
        const val DEFAULT_OFFSCREEN_BUDGET_BYTES: Long = 48L * 1024L * 1024L
        const val TABLET_OFFSCREEN_BUDGET_BYTES: Long = 64L * 1024L * 1024L
        const val HIGH_DENSITY_TABLET_OFFSCREEN_BUDGET_BYTES: Long = 96L * 1024L * 1024L
        const val PREFETCH_BEHIND: Int = 1
        const val PREFETCH_AHEAD: Int = 3
        const val MAX_PREFETCH_AHEAD: Int = 8
        const val MAX_CONCURRENT_LOADS: Int = 3

        fun recommendedOffscreenBudgetBytes(
            isLowRamDevice: Boolean = false, densityDpi: Int = 0, smallestWidthDp: Int = 0,
        ): Long = readerOffscreenBudget(isLowRamDevice, densityDpi, smallestWidthDp)

        fun recommendedOffscreenBudgetBytes(context: Context?): Long = readerOffscreenBudget(context)

        fun recommendedOffscreenBudgetMb(
            isLowRamDevice: Boolean = false, densityDpi: Int = 0, smallestWidthDp: Int = 0,
        ): Int = (recommendedOffscreenBudgetBytes(isLowRamDevice, densityDpi, smallestWidthDp) / (1024L * 1024L)).toInt()

        fun forRenderedPages(
            pageNumbers: List<Int>,
            scope: CoroutineScope,
            sharedRatios: MutableMap<Int, Float> = LinkedHashMap(),
            offscreenBudgetBytes: Long = DEFAULT_OFFSCREEN_BUDGET_BYTES,
            prefetchAhead: Int = PREFETCH_AHEAD,
            maxConcurrency: Int = MAX_CONCURRENT_LOADS,
            loader: suspend (pageNumber: Int, forceReload: Boolean) -> RenderedGalleryPage,
        ): ReaderBuffer<RenderedGalleryPage> = ReaderBuffer(
            pageNumbers = pageNumbers,
            scope = scope,
            byteSizeOf = { rendered -> maxOf(rendered.bitmap.allocationByteCount, rendered.bitmap.byteCount).toLong() },
            aspectRatioOf = { rendered ->
                val bitmap = rendered.bitmap
                if (bitmap.width > 0 && bitmap.height > 0) bitmap.width.toFloat() / bitmap.height.toFloat() else null
            },
            offscreenBudgetBytes = offscreenBudgetBytes,
            maxConcurrency = maxConcurrency,
            sharedRatios = sharedRatios,
            prefetchAhead = prefetchAhead,
            loader = loader,
        )
    }
}
