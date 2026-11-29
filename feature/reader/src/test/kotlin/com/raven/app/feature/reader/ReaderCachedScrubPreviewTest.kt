package com.raven.app.feature.reader

import android.graphics.Bitmap
import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.media.reader.ReaderBufferState
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderCachedScrubPreviewTest {
    @Test
    fun `buffer and disk hits show immediately and revisits reuse their thumbnail`() = runTest {
        val detail = sampleGalleryDetail(SiteId.MANGACOPY, mediaId = "comic", pageCount = 10)
        val buffered = Bitmap.createBitmap(8, 12, Bitmap.Config.ARGB_8888)
        val cached = Bitmap.createBitmap(6, 8, Bitmap.Config.ARGB_8888)
        val diskRequests = mutableListOf<Int>()
        val state = ReaderUiState(
            siteId = detail.item.siteId,
            mediaId = detail.item.id,
            url = detail.item.url,
            offlineOnly = false,
            detail = detail,
            pageNumbers = (1..10).toList(),
            totalPages = 10,
            bufferState = ReaderBufferState(
                pages = mapOf(1 to LoadedReaderPage(detail.pages.first(), buffered, 8, 12, 384L, fromCache = true)),
            ),
        )
        val controller = ReaderScrubPreviewController(
            scope = backgroundScope,
            dispatchers = CustomAppDispatchers(StandardTestDispatcher(testScheduler)),
            pageLoader = FakeReaderPageLoader(
                detailLoader = { _, _, _, _ -> throw AssertionError("Preview should use loaded detail") },
                cachedThumbnailHandler = { page ->
                    diskRequests += page
                    cached
                },
                thumbnailHandler = { throw AssertionError("Cached previews should never request online thumbnails") },
            ),
            supportsOriginalImages = false,
            state = { state },
        )
        controller.previewPage(1)
        assertSame(buffered, controller.preview.value?.bitmap)
        assertEquals(emptyList<Int>(), diskRequests)
        controller.previewPage(8)
        runCurrent()
        assertSame(cached, controller.preview.value?.bitmap)
        controller.end()
        controller.previewPage(8)
        assertSame(cached, controller.preview.value?.bitmap)
        advanceTimeBy(200)
        assertEquals(listOf(8), diskRequests)
    }
}
