package com.raven.app.shared.reader

import com.raven.app.shared.reader.model.ReaderChapterItem
import com.raven.app.shared.reader.model.ReaderColorFilter
import com.raven.app.shared.reader.model.ReaderKeyAction
import com.raven.app.shared.reader.model.ReaderMode
import com.raven.app.shared.reader.model.ReaderPageItem
import com.raven.app.shared.reader.model.ReaderPreferencesState
import com.raven.app.shared.reader.model.ReaderSpreadEngine
import com.raven.app.shared.reader.model.ReaderSpreadSlot
import com.raven.app.shared.reader.model.ReaderWorkDetail
import com.raven.app.shared.reader.model.buildReaderColorFilter
import com.raven.app.shared.reader.model.buildReaderColorMatrixValues
import com.raven.app.shared.reader.state.ReaderGateway
import com.raven.app.shared.reader.state.ReaderStateHolder
import com.raven.app.shared.reader.state.ReaderUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderFeatureTest {

    private val portraitPages = (0 until 5).map { idx ->
        ReaderPageItem(index = idx, url = "https://cdn.example.invalid/$idx.jpg", width = 800, height = 1200)
    }

    @Test
    fun allNonSpreadModesEmitSingleSlots() {
        for (mode in listOf(ReaderMode.STRIP, ReaderMode.LTR, ReaderMode.RTL)) {
            val slots = ReaderSpreadEngine.buildSlots(portraitPages, ReaderPreferencesState(mode = mode))
            assertEquals(portraitPages.size, slots.size)
            assertTrue(slots.all { it is ReaderSpreadSlot.Single })
        }
    }

    @Test
    fun spreadEngineHandlesCombineCoverWidePagesAndOffset() {
        val combined = ReaderSpreadEngine.buildSlots(
            portraitPages,
            ReaderPreferencesState(mode = ReaderMode.SPREAD, combineCover = true, spreadPageOffset = 0),
        )
        assertEquals(listOf(listOf(0, 1), listOf(2, 3), listOf(4)), combined.map { s -> s.pages.map { it.index } })

        val soloCover = ReaderSpreadEngine.buildSlots(
            portraitPages,
            ReaderPreferencesState(mode = ReaderMode.SPREAD, combineCover = false, spreadPageOffset = 0),
        )
        assertEquals(listOf(listOf(0), listOf(1, 2), listOf(3, 4)), soloCover.map { s -> s.pages.map { it.index } })

        val offsetTwo = ReaderSpreadEngine.buildSlots(
            portraitPages,
            ReaderPreferencesState(mode = ReaderMode.SPREAD, combineCover = true, spreadPageOffset = 2),
        )
        assertEquals(listOf(listOf(0), listOf(1), listOf(2, 3), listOf(4)), offsetTwo.map { s -> s.pages.map { it.index } })

        val withWide = listOf(
            ReaderPageItem(0, "u0", width = 800, height = 1200),
            ReaderPageItem(1, "u1", width = 800, height = 1200),
            ReaderPageItem(2, "u2", width = 1600, height = 1000),
            ReaderPageItem(3, "u3", width = 800, height = 1200),
            ReaderPageItem(4, "u4", width = 800, height = 1200),
        )
        val wideSolo = ReaderSpreadEngine.buildSlots(
            withWide,
            ReaderPreferencesState(mode = ReaderMode.SPREAD, combineCover = true, spreadSoloWidePages = true),
        )
        assertEquals(listOf(listOf(0, 1), listOf(2), listOf(3, 4)), wideSolo.map { s -> s.pages.map { it.index } })

        val withWideAfterCover = listOf(
            ReaderPageItem(0, "u0", width = 800, height = 1200),
            ReaderPageItem(1, "u1", width = 1600, height = 1000),
            ReaderPageItem(2, "u2", width = 800, height = 1200),
            ReaderPageItem(3, "u3", width = 800, height = 1200),
        )
        val preventPairBeforeWide = ReaderSpreadEngine.buildSlots(
            withWideAfterCover,
            ReaderPreferencesState(mode = ReaderMode.SPREAD, combineCover = true, spreadSoloWidePages = true),
        )
        assertEquals(listOf(listOf(0), listOf(1), listOf(2, 3)), preventPairBeforeWide.map { s -> s.pages.map { it.index } })
    }

    @Test
    fun keyboardNavigationRespectsLtrVsRtl() = runTest {
        val holder = ReaderStateHolder(
            gateway = FakeReaderGateway(portraitPages),
            scope = this,
            initialPreferences = ReaderPreferencesState(mode = ReaderMode.LTR),
        )
        holder.loadWork("alpha", "work-1")
        advanceUntilIdle()

        holder.handleReaderKey(ReaderKeyAction.NEXT_OR_RIGHT)
        assertEquals(1, holder.uiState.value.currentSlotIndex)
        holder.handleReaderKey(ReaderKeyAction.PREV_OR_LEFT)
        assertEquals(0, holder.uiState.value.currentSlotIndex)

        holder.updatePreferences { it.copy(mode = ReaderMode.RTL) }
        holder.handleReaderKey(ReaderKeyAction.PREV_OR_LEFT)
        assertEquals(1, holder.uiState.value.currentSlotIndex)
        holder.handleReaderKey(ReaderKeyAction.NEXT_OR_RIGHT)
        assertEquals(0, holder.uiState.value.currentSlotIndex)
    }

    @Test
    fun zoomClampsAndPanResetsOnPageChange() = runTest {
        val holder = ReaderStateHolder(
            gateway = FakeReaderGateway(portraitPages),
            scope = this,
            initialPreferences = ReaderPreferencesState(mode = ReaderMode.LTR),
        )
        holder.loadWork("alpha", "work-1")
        advanceUntilIdle()

        holder.setZoom(10f)
        assertEquals(ReaderUiState.MAX_ZOOM, holder.uiState.value.zoomScale)
        holder.panBy(120f, -45f)
        assertEquals(120f, holder.uiState.value.panX)

        holder.nextSlot()
        assertEquals(0f, holder.uiState.value.panX)
        assertEquals(0f, holder.uiState.value.panY)

        holder.setZoom(0.2f)
        assertEquals(ReaderUiState.MIN_ZOOM, holder.uiState.value.zoomScale)
    }

    @Test
    fun colorFilterMatrixHandlesZeroAndFullIntensity() {
        assertNull(buildReaderColorMatrixValues(ReaderColorFilter.NONE, 100))
        assertNull(buildReaderColorMatrixValues(ReaderColorFilter.INVERT, 0))
        assertNull(buildReaderColorFilter(ReaderColorFilter.GRAYSCALE, 0))

        val invertFull = buildReaderColorMatrixValues(ReaderColorFilter.INVERT, 100)
        assertNotNull(invertFull)
        assertEquals(-1f, invertFull[0])
        assertEquals(255f, invertFull[4])
        assertEquals(-1f, invertFull[12])
        assertEquals(255f, invertFull[14])

        val grayFull = buildReaderColorMatrixValues(ReaderColorFilter.GRAYSCALE, 100)
        assertNotNull(grayFull)
        assertTrue(abs(grayFull[0] - 0.2126f) < 0.0001f)
        assertTrue(abs(grayFull[1] - 0.7152f) < 0.0001f)
        assertTrue(abs(grayFull[2] - 0.0722f) < 0.0001f)

        val warmMid = buildReaderColorMatrixValues(ReaderColorFilter.WARM_EYE_CARE, 50)
        val warmFull = buildReaderColorMatrixValues(ReaderColorFilter.WARM_EYE_CARE, 100)
        assertNotNull(warmMid)
        assertNotNull(warmFull)
        assertTrue(warmFull[12] < warmMid[12] && warmMid[12] < 1f)
        assertTrue(warmFull[4] > warmMid[4] && warmMid[4] > 0f)
        assertNull(buildReaderColorFilter(ReaderColorFilter.WARM_EYE_CARE, 0))
    }

    @Test
    fun chapterSwitchingReplacesPagesAndResetsViewport() = runTest {
        val gateway = FakeReaderGateway(portraitPages)
        val holder = ReaderStateHolder(
            gateway = gateway,
            scope = this,
            initialPreferences = ReaderPreferencesState(mode = ReaderMode.LTR),
        )
        holder.loadWork("alpha", "work-1")
        advanceUntilIdle()
        holder.goToSlot(2)
        holder.setZoom(2.5f)
        holder.panBy(50f, 50f)

        holder.selectChapter("ch-2")
        advanceUntilIdle()

        assertEquals("ch-2", holder.uiState.value.work?.activeChapterId)
        assertEquals(2, holder.uiState.value.totalPages)
        assertEquals(0, holder.uiState.value.currentSlotIndex)
        assertEquals(ReaderUiState.MIN_ZOOM, holder.uiState.value.zoomScale)
        assertEquals(0f, holder.uiState.value.panX)
    }

    private class FakeReaderGateway(
        private val ch1Pages: List<ReaderPageItem>,
    ) : ReaderGateway {
        val savedProgress = mutableListOf<Pair<String, Int>>()

        override suspend fun loadWork(siteId: String, workId: String, chapterId: String?): ReaderWorkDetail =
            ReaderWorkDetail(
                siteId = siteId,
                workId = workId,
                title = "Sample Work",
                chapters = listOf(
                    ReaderChapterItem(id = "ch-1", title = "Chapter 1", order = 1, pageCount = ch1Pages.size),
                    ReaderChapterItem(id = "ch-2", title = "Chapter 2", order = 2, pageCount = 2),
                ),
                activeChapterId = chapterId ?: "ch-1",
                pages = if (chapterId == "ch-2") ch2Pages() else ch1Pages,
            )

        override suspend fun loadChapterPages(
            siteId: String,
            workId: String,
            chapterId: String,
        ): List<ReaderPageItem> = if (chapterId == "ch-2") ch2Pages() else ch1Pages

        override suspend fun saveProgress(siteId: String, workId: String, chapterId: String, pageIndex: Int) {
            savedProgress.add(chapterId to pageIndex)
        }

        private fun ch2Pages() = listOf(
            ReaderPageItem(index = 0, url = "https://cdn.example.invalid/ch2-0.jpg", width = 800, height = 1200),
            ReaderPageItem(index = 1, url = "https://cdn.example.invalid/ch2-1.jpg", width = 800, height = 1200),
        )
    }
}
