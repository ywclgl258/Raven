package com.raven.app.feature.reader

import com.raven.app.core.database.dao.ReadingProgressDao
import com.raven.app.core.database.entity.ReadingProgressEntity
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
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
