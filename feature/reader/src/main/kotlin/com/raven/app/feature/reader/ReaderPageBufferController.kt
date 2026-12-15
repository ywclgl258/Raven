package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.media.reader.ReaderBuffer
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.ImageUpscaleMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns the primary page buffer: decode window, memory budget, concurrency, prefetch depth and the
 * state collector that mirrors the buffer window into [ReaderUiState].
 *
 * [ReaderPreferenceController] applies reader settings to the buffer.
 */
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
    private val onRatiosUpdated: () -> Unit = {},
    private val onAlbumPageReady: (Int, Int) -> Unit = { _, _ -> },
) {
    var preferOriginal: Boolean = false
    var upscaleMode: ImageUpscaleMode = ImageUpscaleMode.OFF
    var prefetchAhead: Int = ReaderBuffer.PREFETCH_AHEAD
    var budgetBytes: Long = ReaderBuffer.DEFAULT_OFFSCREEN_BUDGET_BYTES
    var concurrency: Int = ReaderBuffer.MAX_CONCURRENT_LOADS

    private var buffer: ReaderBuffer<LoadedReaderPage>? = null
    private var collectJob: Job? = null
    private var enhanceJob: Job? = null
    private val aiAttemptedPages = mutableSetOf<Int>()

    fun current(): ReaderBuffer<LoadedReaderPage>? = buffer

    /** Aborts in-flight AI work, e.g. when the reader is closing or the gallery switches. */
    fun onUserInteraction() {
        pageLoader.cancelAiEnhancement()
    }

    /** Cancels the collector and releases the buffer (dispose / gallery switch). */
    fun close() {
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
        aiAttemptedPages.clear()
        buffer?.close()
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
                    .also { autoTrim.onDecoded(state.value.mediaId, pageNumber, it) }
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
                    onAlbumPageReady(previous.currentPage, previous.stripScrollOffsetPx)
                }
                if (bufState.ratios.isNotEmpty()) {
                    onRatiosUpdated()
                }
            }
        }

        val current = state.value.currentPage
        val visible = state.value.currentSheetPages.toSet()
        buffer.updateWindow(page = current, visible = visible)

        if (upscaleMode == ImageUpscaleMode.X2) {
            enhanceJob = scope.launch(dispatchers.main) {
                if (!withContext(dispatchers.io) { pageLoader.aiUpscaleReady(upscaleMode) }) return@launch
                buffer.state
                    .map { it.anchorPage }
                    .distinctUntilChanged()
                    .collectLatest { anchor ->
                        enhanceFromAnchor(
                            buffer = buffer,
                            detail = detail,
                            pageNumbers = pageNumbers,
                            anchor = anchor,
                            sourceRoot = sourceRoot,
                            preferOriginal = preferOriginal,
                            preparedPageLinks = preparedPageLinks,
                        )
                    }
            }
        }
    }

    /**
     * Enhances the anchor page first, then keeps working through the next [AI_PREFETCH_PAGES]
     * pages so a flip lands on an already-rendered AI page. Cache hits are instant, and any
     * user interaction cancels the chain via [collectLatest].
     */
    private suspend fun enhanceFromAnchor(
        buffer: ReaderBuffer<LoadedReaderPage>,
        detail: GalleryDetail,
        pageNumbers: List<Int>,
        anchor: Int,
        sourceRoot: String,
        preferOriginal: Boolean,
        preparedPageLinks: Map<Int, GalleryPage>,
    ) {
        val startIndex = pageNumbers.indexOf(anchor)
        if (startIndex < 0) return
        val targets = buildList {
            add(anchor)
            for (offset in 1..AI_PREFETCH_PAGES) {
                pageNumbers.getOrNull(startIndex + offset)?.let(::add)
            }
        }
        try {
            for (page in targets) {
                if (page in aiAttemptedPages) continue
                if (page == anchor) {
                    // The anchor must exist before it can be swapped; later pages render on demand.
                    buffer.state.first { snapshot ->
                        snapshot.anchorPage == anchor &&
                            (snapshot.pages.containsKey(anchor) || snapshot.errors.containsKey(anchor))
                    }
                    if (buffer.currentPages()[anchor]?.bitmap == null) continue
                }
                aiAttemptedPages.add(page)
                val enhanced = pageLoader.loadRenderedPage(
                    detail = detail,
                    pageIndex = page,
                    preferOriginal = preferOriginal,
                    forceReload = false,
                    offlineOnly = offlineOnly,
                    sourceRoot = sourceRoot,
                    preparedPage = preparedPageLinks[page],
                    upscaleMode = ImageUpscaleMode.X2,
                    maxDecodePixels = viewportDecodeBudget(),
                    allowAi = true,
                )
                if (page == anchor && enhanced.aiEnhanced && buffer.state.value.anchorPage == anchor) {
                    buffer.replacePage(anchor, enhanced)
                }
                currentCoroutineContext().ensureActive()
            }
        } catch (cancelled: CancellationException) {
            // The blocking JNI call cannot observe coroutine cancellation; abort it per tile.
            pageLoader.cancelAiEnhancement()
            throw cancelled
        }
    }

    private companion object {
        /** Pages after the anchor kept pre-rendered so a flip shows AI output immediately. */
        const val AI_PREFETCH_PAGES = 10
    }
}
