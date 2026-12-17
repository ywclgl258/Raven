package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.reader.ReaderBuffer
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.ImageUpscaleMode
import java.lang.ref.WeakReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch

/**
 * Owns the primary page buffer: decode window, memory budget, concurrency, prefetch depth and the
 * state collector that mirrors the buffer window into [ReaderUiState].
 *
 * [ReaderPreferenceController] applies reader settings to the buffer.
 */
internal data class ReaderPageBufferCallbacks(
    val onRatiosUpdated: () -> Unit = {},
    val onAlbumPageReady: (Int, Int) -> Unit = { _, _ -> },
    val onOriginalFallback: () -> Unit = {},
)

internal class ReaderPageBufferController(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val pageLoader: ReaderPageLoader,
    private val state: StateFlow<ReaderUiState>,
    private val update: ((ReaderUiState) -> ReaderUiState) -> Unit,
    private val offlineOnly: Boolean,
    private val sharedRatios: () -> MutableMap<Int, Float>,
    private val autoTrim: ReaderAutoTrim,
    private val viewportDecodeBudget: () -> Long = { 0L },
    private val appendedBuffer: (String) -> ReaderBuffer<LoadedReaderPage>? = { null },
    private val callbacks: ReaderPageBufferCallbacks = ReaderPageBufferCallbacks(),
) {
    var preferOriginal: Boolean = false
    var upscaleMode: ImageUpscaleMode = ImageUpscaleMode.OFF
    var prefetchAhead: Int = ReaderBuffer.PREFETCH_AHEAD
    var budgetBytes: Long = ReaderBuffer.DEFAULT_OFFSCREEN_BUDGET_BYTES
    var concurrency: Int = ReaderBuffer.MAX_CONCURRENT_LOADS

    private var buffer: ReaderBuffer<LoadedReaderPage>? = null
    private var collectJob: Job? = null
    private var enhanceJob: Job? = null
    @Volatile
    private var notifiedOriginalFallback = false

    fun current(): ReaderBuffer<LoadedReaderPage>? = buffer

    /** Cancels the collector and releases the buffer (dispose / gallery switch). */
    fun close() {
        notifiedOriginalFallback = false
        collectJob?.cancel()
        collectJob = null
        enhanceJob?.cancel()
        enhanceJob = null
        buffer?.close()
        buffer = null
    }

    fun rebuild(
        detail: GalleryDetail,
        pageNumbers: List<Int>,
        sourceRoot: String,
        preferOriginal: Boolean,
        prefetchAhead: Int = this.prefetchAhead,
        offscreenBudgetBytes: Long = this.budgetBytes,
        maxConcurrency: Int = this.concurrency,
        preparedPageLinks: Map<Int, GalleryPage> = emptyMap(),
        upscaleMode: ImageUpscaleMode = this.upscaleMode,
    ) {
        collectJob?.cancel()
        enhanceJob?.cancel()
        buffer?.close()
        notifiedOriginalFallback = false
        this.preferOriginal = preferOriginal
        this.upscaleMode = upscaleMode
        this.prefetchAhead = prefetchAhead
        this.budgetBytes = offscreenBudgetBytes
        this.concurrency = maxConcurrency.coerceIn(1, ReaderBuffer.MAX_CONCURRENT_LOADS)

        val buffer = ReaderBuffer<LoadedReaderPage>(
            pageNumbers = pageNumbers,
            scope = scope,
            byteSizeOf = { it.byteSize },
            aspectRatioOf = { it.aspectRatio },
            offscreenBudgetBytes = offscreenBudgetBytes,
            maxConcurrency = concurrency,
            sharedRatios = sharedRatios(),
            prefetchAhead = prefetchAhead,
            loader = { pageNumber, forceReload ->
                pageLoader.loadRenderedPage(
                    detail = detail,
                    pageIndex = pageNumber,
                    preferOriginal = preferOriginal,
                    forceReload = forceReload,
                    offlineOnly = offlineOnly,
                    sourceRoot = sourceRoot,
                    preparedPage = preparedPageLinks[pageNumber],
                    upscaleMode = upscaleMode,
                    maxDecodePixels = viewportDecodeBudget(),
                    allowAi = false,
                )
                    .also { loaded ->
                        if (loaded.fellBackFromOriginal && !offlineOnly && !notifiedOriginalFallback) {
                            notifiedOriginalFallback = true
                            callbacks.onOriginalFallback()
                        }
                        autoTrim.onDecoded(state.value.mediaId, pageNumber, loaded)
                    }
            },
        )
        this.buffer = buffer

        collectJob = scope.launch(dispatchers.main) {
            buffer.state.collectLatest { bufState ->
                val previous = state.value
                update { state ->
                    state.copy(
                        bufferState = bufState,
                        pageAspectRatios = if (bufState.ratios.isEmpty()) {
                            sharedRatios().toMap()
                        } else {
                            bufState.ratios
                        },
                    )
                }
                if (previous.albumBlockSize != null && previous.currentPage !in previous.bufferState.pages &&
                    previous.currentPage in bufState.pages
                ) {
                    callbacks.onAlbumPageReady(previous.currentPage, previous.stripScrollOffsetPx)
                }
                if (bufState.ratios.isNotEmpty()) {
                    callbacks.onRatiosUpdated()
                }
            }
        }

        val current = state.value.currentPage
        val visible = state.value.currentSheetPages.toSet()
        buffer.updateWindow(page = current, visible = visible)

        if (upscaleMode.isEnabled) {
            enhanceJob = scope.launch(dispatchers.main) {
                observeEnhancementWindow(buffer, detail, preferOriginal, upscaleMode)
            }
        }
    }

    private data class Target(
        val buffer: ReaderBuffer<LoadedReaderPage>,
        val detail: GalleryDetail,
        val page: Int,
        val preview: LoadedReaderPage,
    )

    private suspend fun observeEnhancementWindow(
        primary: ReaderBuffer<LoadedReaderPage>,
        detail: GalleryDetail,
        preferOriginal: Boolean,
        mode: ImageUpscaleMode,
    ) {
        val failed = MutableStateFlow<Map<Int, WeakReference<LoadedReaderPage>>>(emptyMap())
        var previous = primary
        var anchor = primary.state.value.anchorPage
        var direction = 1
        val chapter = state.map { it.activeStripChapter }.distinctUntilChanged()
        combine(primary.state, chapter, failed) { main, tail, skipped ->
            val active = if (tail == null) primary else appendedBuffer(tail.mediaId) ?: return@combine emptyList()
            val snapshot = tail?.bufferState ?: main
            if (active !== previous) direction = 1
            else if (anchor != snapshot.anchorPage) direction = snapshot.anchorPage.compareTo(anchor)
            previous = active
            anchor = snapshot.anchorPage
            val visible = snapshot.visiblePages + anchor
            val ahead = snapshot.pages.keys.asSequence()
                .filter { it !in visible && it.compareTo(anchor) == direction }
                .sortedBy { it * direction }
                .take(if (mode == ImageUpscaleMode.X4) 1 else 2)
            val order = listOf(anchor) + (visible - anchor) + ahead
            order.mapNotNull { page ->
                val preview = snapshot.pages[page] ?: return@mapNotNull null
                if (preview.bitmap == null || preview.aiEnhanced || skipped[page]?.get() === preview) return@mapNotNull null
                Target(active, tail?.detail ?: detail, page, preview)
            }
        }.runningFold(null, ::nextTarget).distinctUntilChanged().collectLatest { target ->
            if (target == null) return@collectLatest
            val enhanced = try {
                pageLoader.enhancePreview(target.detail, target.preview, preferOriginal, mode, viewportDecodeBudget())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                RavenLog.w("ReaderBuffer", "Unable to enhance page ${target.page}", error)
                null
            }
            currentCoroutineContext().ensureActive()
            val latest = target.buffer.state.value
            if (latest.pages[target.page] !== target.preview) return@collectLatest
            if (enhanced?.aiEnhanced == true) {
                target.buffer.replacePage(target.page, enhanced)
            } else {
                failed.value = failed.value.filterKeys { it in latest.pages } +
                    (target.page to WeakReference(target.preview))
            }
        }
    }

    private fun nextTarget(running: Target?, candidates: List<Target>): Target? {
        val first = candidates.firstOrNull() ?: return null
        if (running == null || running.buffer !== first.buffer) return first
        if (running in candidates) return running
        val latest = first.buffer.state.value
        // If scrolling overtook an unfinished page, aim ahead instead of chasing every passing anchor.
        val passed = running.page !in latest.visiblePages && latest.pages[running.page] === running.preview
        return if (passed && first.page == latest.anchorPage) candidates.last() else first
    }
}
