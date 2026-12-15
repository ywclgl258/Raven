package com.raven.app.feature.reader

import com.raven.app.core.database.dao.ReadingProgressDao
import com.raven.app.core.database.entity.ReadingProgressEntity
import com.raven.app.core.database.entity.SeriesFollowEntity
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.media.reader.ReaderBufferState
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderProgressStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val site = SiteId.BAOZIMH
    private val chapter = MediaItem(
        siteId = site, id = "work:0_1", url = "https://example.org/work/0_1", title = "第一章",
        kind = MediaKind.SERIAL_COMIC, extra = mapOf("comicId" to "work", "chapterSlot" to "0_1"),
    )
    private val root = chapter.copy(id = "work", url = "https://example.org/work")

    private suspend fun TestScope.saveChapter(
        item: MediaItem,
        catalogue: List<MediaItem>,
        expectedSeen: List<String>,
        offline: Boolean = false,
        save: suspend ReaderProgressStore.(ReaderUiState, (List<MediaItem>) -> Unit) -> Unit = { _, _ -> flushNow() },
    ) {
        val harness = ReaderTestHarness(StandardTestDispatcher(testScheduler), folder.newFolder())
        harness.seriesFollowDao.upsert(
            SeriesFollowEntity(
                siteId = site.value, seriesId = root.id, title = root.title, url = root.url,
                createdAt = 1L, lastCheckedAt = 1L, seenChapterIds = emptyList(),
            ),
        )
        val old = ReadingProgress(
            site, root.id, root.url, root.title, kind = root.kind, currentPage = 7,
            totalPages = 20, updatedAt = 1L, seriesId = root.id,
        )
        if (item == root) harness.historyRepository.saveReadingProgress(old)
        val detail = sampleGalleryDetail(site, item.id, pageCount = 2).copy(item = item)
        var state = ReaderUiState(
            siteId = site, mediaId = item.id, url = item.url, offlineOnly = offline, detail = detail,
            chapters = catalogue, currentPage = 2, totalPages = 2,
        )
        val store = ReaderProgressStore(
            ReaderProgressStoreDependencies(
                site, item.id, item.url, false, harness.historyRepository, harness.subscriptionRepository,
                harness.preferencesRepository, harness.dispatchers, this,
            ),
            ReaderProgressStoreBindings(backgroundScope, harness.clock, { state }, { resolveReaderParent(it) }),
        )
        store.save(state) { state = state.copy(chapters = it) }
        runCurrent()
        val seen = harness.seriesFollowDao.getOne(site.value, root.id)?.seenChapterIds
        assertEquals("Only a uniquely bound completed chapter counts", expectedSeen, seen)
        if (item == root) assertEquals(old, harness.historyRepository.getReadingProgress(site, root.id))
        if (item != root || expectedSeen.isNotEmpty()) {
            val saved = requireNotNull(harness.historyRepository.getReadingProgress(site, chapter.id))
            assertTrue(saved.completed)
            assertEquals(chapter.url, saved.url)
        }
    }

    @Test
    fun sparseAlbumOnlyAdvancesToDecodedPagesAndExposesTheNextBlockState() = runTest {
        val harness = ReaderTestHarness(StandardTestDispatcher(testScheduler), folder.newFolder())
        val album = sampleGalleryDetail(SiteId.BUONDUA, "55", 41, MediaKind.PHOTO)
        val item = album.item.copy(extra = mapOf("albumBlockSize" to "20"))
        fun loaded(number: Int) = LoadedReaderPage(album.pages[number - 1], null, 10, 10, 400, false)
        var state = ReaderUiState(
            item.siteId, item.id, item.url, offlineOnly = false, detail = album.copy(item = item),
            currentPage = 20, totalPages = 41, bufferState = ReaderBufferState(
                pages = mapOf(20 to loaded(20)), loadingPages = setOf(21),
            ),
        )
        val store = ReaderProgressStore(
            ReaderProgressStoreDependencies(
                item.siteId, item.id, item.url, false, harness.historyRepository, null,
                harness.preferencesRepository, harness.dispatchers, this,
            ),
            ReaderProgressStoreBindings(backgroundScope, harness.clock, { state }, { null }),
        )
        suspend fun saved() = harness.historyRepository.getReadingProgress(item.siteId, item.id)
        assertEquals("下一批加载中", state.albumBlockStatus)
        store.schedule(20, 0)
        state = state.copy(bufferState = state.bufferState.copy(loadingPages = emptySet(), errors = mapOf(21 to "需安全验证")))
        assertEquals("下一批加载失败", state.albumBlockStatus)
        state = state.copy(currentPage = 41, bufferState = ReaderBufferState(errors = mapOf(41 to "需安全验证")))
        store.schedule(41, 0)
        store.flushNow()
        assertEquals(20, saved()?.currentPage)
        assertEquals(false, saved()?.completed)
        state = state.copy(bufferState = ReaderBufferState(pages = mapOf(41 to loaded(41))))
        assertEquals("最后一批", state.albumBlockStatus)
        store.flushNow()
        assertTrue(saved()?.completed == true)
    }

    @Test
    fun unboundOrAmbiguousCompletionKeepsHistoryWithoutAdvancingFollows() = runTest {
        val foreign = chapter.copy(id = "other:0_1", extra = chapter.extra + ("comicId" to "other"))
        for (catalogue in listOf(emptyList(), listOf(chapter, chapter), listOf(foreign), listOf(chapter.copy(siteId = SiteId.HIPMH)))) {
            saveChapter(chapter, catalogue, emptyList())
        }
        saveChapter(chapter, listOf(chapter), listOf(chapter.id))
    }

    @Test
    fun offlineAndUnknownRootsNeverOverwriteTheLegacyRow() = runTest {
        saveChapter(root, emptyList(), emptyList(), offline = true) { _, _ -> flush() }
        saveChapter(root, emptyList(), emptyList()) { _, _ -> schedule(2, 0); flushNow() }
    }

    @Test
    fun boundRootRecordsItsRealChapterWhenFinishingOrExiting() = runTest {
        saveChapter(root, listOf(chapter), listOf(chapter.id)) { state, _ -> completeStripChapter(state) }
        saveChapter(root, listOf(chapter), listOf(chapter.id)) { _, _ -> flush() }
        saveChapter(root, listOf(chapter, chapter), emptyList()) { state, _ -> completeStripChapter(state) }
    }

    @Test
    fun lateCatalogueBindsTheOriginalPageOnExitAndAfterDebounce() = runTest {
        saveChapter(root, emptyList(), listOf(chapter.id)) { _, publish ->
            schedule(2, 0)
            publish(listOf(chapter))
            flushNow()
        }
        saveChapter(root, emptyList(), listOf(chapter.id)) { _, publish ->
            schedule(2, 0)
            publish(listOf(chapter))
            advanceTimeBy(ReaderViewModel.PROGRESS_SAVE_DEBOUNCE_MS + 1)
        }
        saveChapter(chapter, emptyList(), listOf(chapter.id)) { _, publish ->
            schedule(2, 0)
            advanceTimeBy(ReaderViewModel.PROGRESS_SAVE_DEBOUNCE_MS + 1)
            publish(listOf(chapter))
            flushNow()
        }
    }

    @Test
    fun `older cancelled and completed writes preserve the newest same chapter anchor`() = runTest {
        val harness = ReaderTestHarness(StandardTestDispatcher(testScheduler), folder.newFolder())
        val site = SiteId.MANGACOPY
        val primary = sampleGalleryDetail(site, mediaId = "first", pageCount = 3)
        val detail = sampleGalleryDetail(site, mediaId = "next", pageCount = 5)
        val chapter = SerialStripChapter(
            mediaId = detail.item.id,
            url = detail.item.url,
            title = detail.item.title,
            detail = detail,
            sourceRoot = "",
            pageNumbers = (1..5).toList(),
        )
        val firstWriteStarted = CompletableDeferred<Unit>()
        val previousFlushStarted = CompletableDeferred<Unit>()
        val finishPreviousFlush = CompletableDeferred<Unit>()
        val readingDao = object : ReadingProgressDao by harness.readingDao {
            override suspend fun upsert(entity: ReadingProgressEntity) {
                if (entity.currentPage == 2) {
                    firstWriteStarted.complete(Unit)
                    awaitCancellation()
                }
                if (entity.currentPage == 3) {
                    previousFlushStarted.complete(Unit)
                    finishPreviousFlush.await()
                }
                harness.readingDao.upsert(entity)
            }
        }
        val history = HistoryRepository(harness.watchDao, readingDao, harness.transactionRunner)
        val vmJob = Job()
        val applicationJob = Job()
        val progress = ReaderProgressStore(
            dependencies = ReaderProgressStoreDependencies(
                siteId = site,
                mediaId = primary.item.id,
                routeUrl = primary.item.url,
                isInvalidSiteId = false,
                historyRepository = history,
                subscriptionRepository = null,
                preferencesRepository = harness.preferencesRepository,
                dispatchers = harness.dispatchers,
                viewModelScope = CoroutineScope(vmJob + harness.dispatchers.main),
            ),
            bindings = ReaderProgressStoreBindings(
                persistenceScope = CoroutineScope(applicationJob + harness.dispatchers.io),
                clock = harness.clock,
                state = {
                    ReaderUiState(siteId = site, mediaId = primary.item.id, url = primary.item.url,
                        offlineOnly = false, detail = primary, activeStripChapterId = chapter.mediaId)
                },
                seriesFor = { null },
            ),
        )
        try {
            progress.scheduleAppended(chapter, page = 2, scrollOffsetPx = 100)
            advanceTimeBy(ReaderViewModel.PROGRESS_SAVE_DEBOUNCE_MS)
            runCurrent()
            assertTrue(firstWriteStarted.isCompleted)

            progress.scheduleAppended(chapter, page = 3, scrollOffsetPx = 300)
            runCurrent()
            progress.flush()
            runCurrent()
            assertTrue(previousFlushStarted.isCompleted)

            progress.scheduleAppended(chapter, page = 4, scrollOffsetPx = 400)
            finishPreviousFlush.complete(Unit)
            runCurrent()
            vmJob.cancel()
            progress.flush()
            assertTrue(applicationJob.children.any())
            runCurrent()

            val saved = history.getReadingProgress(site, chapter.mediaId)
            assertEquals(4, saved?.currentPage)
            assertEquals(400, saved?.scrollOffsetPx)
        } finally {
            vmJob.cancel()
            applicationJob.cancel()
        }
    }
}
