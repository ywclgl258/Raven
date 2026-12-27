package com.raven.app.feature.reader

import com.raven.app.core.media.download.PlaybackQueueStore
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderThumbnailsTest {
    @Test fun downloadedPagesRespectDecodeLimit() = checkLimit(SiteId.NHENTAI, offline = true)

    @Test fun localImportsRespectDecodeLimit() = checkLimit(SiteId.LOCAL, offline = false)

    @Test fun onlinePagesRespectDecodeLimit() = checkLimit(SiteId.NHENTAI, offline = false)

    private fun checkLimit(siteId: SiteId, offline: Boolean) = runTest {
        val detail = sampleGalleryDetail(siteId, pageCount = 12)
        val route = RavenRoute.Reader(siteId.value, detail.item.id, detail.item.url, offlineOnly = offline)
        val session = ReaderSession(route, SiteRegistry(emptyList()), PlaybackQueueStore())
        session.update { it.copy(detail = detail) }
        val pending = CompletableDeferred<Unit>()
        val started = mutableListOf<Int>()
        var active = 0
        var peak = 0
        val loader = FakeReaderPageLoader(
            detailLoader = { _, _, _, _ -> error("Unexpected detail request") },
            thumbnailHandler = { page ->
                started += page
                active++
                peak = maxOf(active, peak)
                try {
                    pending.await()
                    null
                } finally {
                    active--
                }
            },
        )
        val thumbnails = ReaderThumbnails(session, loader)
        val jobs = (1..12).map { page -> launch { thumbnails.loadThumbnailBitmap(page, 320) } }
        runCurrent()
        assertEquals(listOf(1, 2), started)
        jobs[2].cancel()
        jobs.first().cancel()
        runCurrent()
        assertEquals(listOf(1, 2, 4), started)
        pending.complete(Unit)
        advanceUntilIdle()
        assertEquals((1..12).filterNot { it == 3 }, started)
        assertEquals(2, peak)
        assertEquals(0, active)
    }
}
