package com.raven.app.core.media.reader

import android.content.Context
import com.raven.app.core.common.RustParsers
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
    private val cancelledLoads = LinkedHashSet<Int>()
    private val capacity = maxConcurrency.coerceAtLeast(1)
    // A cancelled decoder can still be unwinding after its page leaves the native window.
    private val permits = Semaphore(capacity)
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
            cancelledLoads.clear()
            anchorPage = page
            visiblePages = visible.filterTo(linkedSetOf()) { pageNumbers.binarySearch(it) >= 0 }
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
            cancelledLoads.remove(pageNumber)
            scheduleLocked(pageNumber, force = true).also { emitSnapshotLocked() }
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
        if (anchorIndex >= 0) planWindowLocked(anchorIndex, slots = 0)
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
            cancelledLoads.clear()
            lastOffscreenBytes = 0L
            emitSnapshotLocked()
            jobs
        }
        toCancel.forEach { it.cancel() }
    }

    private data class Window(
        val keep: Set<Int>,
        val requests: List<Int>,
        val evictions: List<Int>,
        val offscreenBytes: Long,
    )

    /** Send a bounded slice in reading order, never the full book or any bitmap payload. */
    private fun planWindowLocked(anchorIndex: Int, slots: Int): Window {
        val start = (anchorIndex - PREFETCH_BEHIND).coerceAtLeast(0)
        val end = minOf(pageNumbers.size, anchorIndex + maxOf(1, effectivePrefetchAhead) + 1)
        val window = checkNotNull(RustParsers.request(856, {
            int(anchorIndex - start)
            int(PREFETCH_BEHIND)
            int(effectivePrefetchAhead)
            int(slots)
            long(offscreenBudgetBytes)
            fun pages(numbers: Collection<Int>) {
                int(numbers.size)
                numbers.forEach(::int)
            }
            pages(pageNumbers.subList(start, end))
            pages(visiblePages)
            pages(activeJobs.keys)
            pages(cancelledLoads)
            pages(pageErrors.keys)
            pages(evictedInCurrentAnchor)
            int(loadedPages.size)
            loadedPages.forEach { (number, value) ->
                int(number)
                int(pageNumbers.binarySearch(number) - anchorIndex)
                long(if (number == anchorPage || number in visiblePages) 0L else byteSizeOf(value))
            }
        }) {
            val used = long()
            val keep = List(count(4)) { int() }.toSet()
            val evict = List(count(4)) { int() }
            val requests = List(count(4)) { int() }
            require(used >= 0 && requests.size <= slots && requests.all { it in keep })
            Window(keep, requests, evict, used)
        }) { "Reader window planning unavailable" }
        lastOffscreenBytes = window.offscreenBytes
        // Drop references only. RenderThread may still be drawing the bitmap.
        window.evictions.forEach { loadedPages.remove(it) }
        evictedInCurrentAnchor.addAll(window.evictions)
        return window
    }

    private fun refreshWindowLocked(anchorIndex: Int, toCancel: MutableList<Job>): List<Job> {
        val (keep, requests) = planWindowLocked(anchorIndex, capacity)
        activeJobs.entries.removeAll { (page, job) -> (page !in keep).also { if (it) toCancel += job } }
        loadedPages.keys.retainAll(keep)
        pageErrors.keys.retainAll(keep)
        val toStart = requests.mapNotNull { scheduleLocked(it, force = false) }
        emitSnapshotLocked()
        return toStart
    }

    private fun scheduleLocked(number: Int, force: Boolean): Job? {
        if (!scope.isActive || number in activeJobs) return null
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
                cancelledLoads.add(number)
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
