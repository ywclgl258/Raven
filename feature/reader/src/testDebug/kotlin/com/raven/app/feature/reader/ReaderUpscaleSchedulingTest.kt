package com.raven.app.feature.reader

import android.app.Application
import android.graphics.Bitmap
import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.media.reader.ReaderBuffer
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.ImageUpscaleMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReaderUpscaleSchedulingTest {
    @Test
    fun disabledDoesNotStartInference() = runTest {
        val probe = reader(ImageUpscaleMode.OFF)
        advanceTimeBy(2_000)
        assertTrue(probe.starts.isEmpty())
        assertFalse(probe.showsEnhanced(1))
    }

    @Test
    fun immediatelyPreparesTheNextTwoPagesAt2xAndOneAt4x() = runTest {
        for ((mode, last) in listOf(ImageUpscaleMode.X2 to 3, ImageUpscaleMode.X4 to 2)) {
            val probe = reader(mode)
            advanceTimeBy(1)
            assertEquals(listOf(1 to mode), probe.starts)
            advanceTimeBy(800)
            assertEquals((1..last).map { it to mode }, probe.starts)
            assertTrue(probe.showsEnhanced(2))
            probe.buffer.updateWindow(2)
            assertTrue(probe.showsEnhanced(2))
            advanceTimeBy(180)
            assertTrue(probe.showsEnhanced(last + 1))
            probe.controller.close()
        }
    }

    @Test
    fun continuousScrollingDoesNotWaitForIdleOrRestartAPrefetch() = runTest {
        val probe = reader(ImageUpscaleMode.X2)
        advanceTimeBy(170)
        for (page in 2..10) {
            probe.buffer.updateWindow(page)
            advanceTimeBy(160)
            assertTrue("page $page", probe.showsEnhanced(page))
        }
        assertEquals((1..11).toList(), probe.starts.map { it.first })
    }

    @Test
    fun scrollingFasterThanInferenceStillFinishesUpcomingPages() = runTest {
        for (mode in listOf(ImageUpscaleMode.X2, ImageUpscaleMode.X4)) {
            val probe = reader(mode)
            val seen = (1..12).count { page ->
                probe.buffer.updateWindow(page)
                advanceTimeBy(85)
                probe.showsEnhanced(page)
            }
            assertTrue("No pages completed during scrolling at $mode", seen > 0)
            probe.controller.close()
        }
    }

    @Test
    fun reversingDirectionPreparesThePreviousPage() = runTest {
        val probe = reader(ImageUpscaleMode.X4)
        probe.buffer.updateWindow(10)
        advanceTimeBy(500)
        probe.buffer.updateWindow(9)
        advanceTimeBy(500)
        assertTrue(probe.showsEnhanced(8))
        assertEquals(listOf(10, 11, 9, 8), probe.starts.map { it.first })
    }

    @Test
    fun failedPreviewDoesNotBlockSubsequentPagesOrSpin() = runTest {
        val probe = reader(ImageUpscaleMode.X2)
        probe.unavailablePage = 1
        advanceTimeBy(1500)
        assertFalse(probe.showsEnhanced(1))
        assertTrue(probe.showsEnhanced(2))
        assertEquals(listOf(1, 2, 3), probe.starts.map { it.first })
    }

    @Test
    fun obsoleteResultCannotReplaceTheNewPage() = runTest {
        val probe = reader(ImageUpscaleMode.X4, blocking = true)
        advanceTimeBy(40)
        probe.buffer.updateWindow(12)
        advanceTimeBy(150)
        assertFalse(probe.showsEnhanced(1))
        assertFalse(probe.showsEnhanced(12))
        advanceTimeBy(400)
        assertEquals(listOf(1, 12, 13), probe.starts.map { it.first })
        assertTrue(probe.showsEnhanced(12))
    }

    private fun TestScope.reader(mode: ImageUpscaleMode, blocking: Boolean = false): Probe {
        val detail = sampleGalleryDetail(pageCount = 24)
        val item = detail.item
        val dispatcher = StandardTestDispatcher(testScheduler)
        val numbers = detail.pages.map { it.index }
        val state = MutableStateFlow(
            ReaderUiState(item.siteId, item.id, item.url, offlineOnly = true, detail = detail, pageNumbers = numbers),
        )
        val update: ((ReaderUiState) -> ReaderUiState) -> Unit = { state.value = it(state.value) }
        val probe = Probe(blocking)
        probe.controller = ReaderPageBufferController(
            scope = backgroundScope, dispatchers = CustomAppDispatchers(dispatcher),
            pageLoader = probe, state = state, update = update, offlineOnly = true,
            sharedRatios = { mutableMapOf() }, autoTrim = ReaderAutoTrim(state, update),
        )
        probe.controller.rebuild(detail, numbers, sourceRoot = "", preferOriginal = false, upscaleMode = mode)
        return probe
    }

    private class Probe(val blocking: Boolean) : ReaderPageLoader by FakeReaderPageLoader(
        detailLoader = { _, _, _, _ -> error("Preloaded gallery") },
    ) {
        lateinit var controller: ReaderPageBufferController
        val buffer: ReaderBuffer<LoadedReaderPage> get() = checkNotNull(controller.current())
        var unavailablePage: Int? = null
        val starts = mutableListOf<Pair<Int, ImageUpscaleMode>>()
        private val pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

        fun showsEnhanced(page: Int) = buffer.state.value.pages[page]?.aiEnhanced == true

        override suspend fun loadRenderedPage(
            detail: GalleryDetail, pageIndex: Int, preferOriginal: Boolean, forceReload: Boolean,
            offlineOnly: Boolean, sourceRoot: String, preparedPage: GalleryPage?, upscaleMode: ImageUpscaleMode,
            maxDecodePixels: Long?, allowAi: Boolean,
        ): LoadedReaderPage {
            check(!allowAi)
            return LoadedReaderPage(detail.pages[pageIndex - 1], pixel, 1, 1, 4L, fromCache = false)
        }

        override suspend fun enhancePreview(
            detail: GalleryDetail, preview: LoadedReaderPage, preferOriginal: Boolean,
            mode: ImageUpscaleMode, maxDecodePixels: Long,
        ): LoadedReaderPage? {
            starts += preview.page.index to mode
            if (preview.page.index == unavailablePage) return null
            if (blocking) withContext(NonCancellable) { delay(160) } else delay(160)
            return preview.copy(aiEnhanced = true)
        }
    }
}
