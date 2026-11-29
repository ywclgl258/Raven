package com.raven.app.feature.reader

import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderScrubPreviewTest {
    private val detail = sampleGalleryDetail(SiteId.MANGACOPY, mediaId = "comic", pageCount = 100)

    @Test
    fun `rapid scrubbing checks disk immediately and only prefetches the settled page`() = runTest {
        val diskRequests = mutableListOf<Int>()
        val prefetchRequests = mutableListOf<Int>()
        val controller = ReaderScrubPreviewController(
            scope = backgroundScope,
            dispatchers = CustomAppDispatchers(StandardTestDispatcher(testScheduler)),
            pageLoader = FakeReaderPageLoader(
                detailLoader = { _, _, _, _ -> error("Unexpected detail load") },
                cachedThumbnailHandler = { page ->
                    diskRequests += page
                    null
                },
                thumbnailHandler = { page ->
                    prefetchRequests += page
                    null
                },
            ),
            supportsOriginalImages = false,
            state = { readerState() },
        )
        controller.previewPage(4)
        runCurrent()
        assertEquals(listOf(4), diskRequests)
        assertEquals(4, controller.preview.value?.pageNumber)
        advanceTimeBy(100)
        controller.previewPage(68)
        advanceTimeBy(100)
        controller.previewPage(99)
        advanceTimeBy(179)
        assertEquals(listOf(4, 68, 99), diskRequests)
        assertEquals(emptyList<Int>(), prefetchRequests)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(99), prefetchRequests)
    }

    @Test
    fun `release cancels active prefetch and clears the preview`() = runTest {
        val prefetchRequests = mutableListOf<Int>()
        var cancelled = false
        val controller = ReaderScrubPreviewController(
            scope = backgroundScope,
            dispatchers = CustomAppDispatchers(StandardTestDispatcher(testScheduler)),
            pageLoader = FakeReaderPageLoader(
                detailLoader = { _, _, _, _ -> error("Unexpected detail load") },
                thumbnailHandler = { page ->
                    prefetchRequests += page
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled = true
                    }
                },
            ),
            supportsOriginalImages = false,
            state = { readerState() },
        )
        controller.previewPage(50)
        advanceTimeBy(180)
        runCurrent()
        controller.end()
        runCurrent()
        assertEquals(listOf(50), prefetchRequests)
        assertEquals(true, cancelled)
        assertNull(controller.preview.value)
    }

    @Test
    fun `offline misses stay on the cache-only path`() = runTest {
        val diskRequests = mutableListOf<Int>()
        val controller = ReaderScrubPreviewController(
            scope = backgroundScope,
            dispatchers = CustomAppDispatchers(StandardTestDispatcher(testScheduler)),
            pageLoader = FakeReaderPageLoader(
                detailLoader = { _, _, _, _ -> error("Unexpected detail load") },
                cachedThumbnailHandler = { page ->
                    diskRequests += page
                    null
                },
                thumbnailHandler = { throw AssertionError("Offline scrub tried the online path") },
            ),
            supportsOriginalImages = false,
            state = { readerState(offlineOnly = true) },
        )
        controller.previewPage(90)
        advanceTimeBy(1_000)
        assertEquals(listOf(90), diskRequests)
        assertEquals(90, controller.preview.value?.pageNumber)
        assertNull(controller.preview.value?.bitmap)
    }

    private fun readerState(offlineOnly: Boolean = false) = ReaderUiState(
        siteId = detail.item.siteId,
        mediaId = detail.item.id,
        url = detail.item.url,
        offlineOnly = offlineOnly,
        detail = detail,
        pageNumbers = (1..detail.pageCount).toList(),
        totalPages = detail.pageCount,
    )
}
