package com.raven.app.feature.library

import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.database.repository.followSeries
import com.raven.app.core.database.repository.observeSeriesFollows
import com.raven.app.core.database.repository.recordSeriesChapterRead
import com.raven.app.core.database.repository.unfollowSeries
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * S1 follow checks must decide on the row they find inside the write transaction, never on the
 * snapshot captured before the network call, so a chapter read mid-flight cannot be lost.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesFollowSyncRaceTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val site = SiteId.MANGACOPY

    private fun chapter(index: Int) = MediaItem(
        siteId = site,
        id = "series:chapter-$index",
        url = "https://mangacopy.example/comic/series/chapter-$index",
        kind = MediaKind.SERIAL_COMIC,
        title = "第 $index 话",
    )

    @Test
    fun `a chapter read while the request is in flight is never overwritten by the old response`() = runTest {
        val gate = CompletableDeferred<Unit>()
        // The site answers with the same two chapters the follow already knew.
        val plugin = FakeLibrarySitePlugin(
            descriptor = com.raven.app.core.model.SiteDescriptor(
                id = site,
                displayName = "MangaCopy",
                shortName = "MangaCopy",
                primaryKind = MediaKind.SERIAL_COMIC,
                defaultHost = "mangacopy.example",
            ),
            seriesSource = object : SeriesSource {
                override suspend fun loadChapters(seriesId: String): List<MediaItem> {
                    gate.await()
                    return listOf(chapter(1), chapter(2))
                }
            },
        )
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("race-inflight"), plugins = listOf(plugin))
        val repository = harness.subscriptionRepository
        val status = SeriesCatalogStatus()
        repository.followSeries(
            SeriesFollow(siteId = site, seriesId = "series", title = "Series", url = "https://mangacopy.example/comic/series"),
            listOf(chapter(1), chapter(2)),
        )
        val runner = SeriesFollowSyncRunner(
            subscriptionRepository = repository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
            catalogStatus = status,
        )
        val before = repository.observeSeriesFollows().first().single()

        // Start the check, then read chapter 3 while the response is still in flight.
        val pending = async { runner.syncFollow(repository.observeSeriesFollows().first().single(), forceRefresh = true) }
        runCurrent()
        assertTrue(repository.recordSeriesChapterRead(site, "series", "series:chapter-3"))
        harness.nowMs += 60_000L
        gate.complete(Unit)
        val outcome = pending.await()

        val after = repository.observeSeriesFollows().first().single()
        // The stale A,B answer must not re-base the follow that now knows A,B,C.
        assertEquals(before.lastCheckedAt, after.lastCheckedAt)
        assertEquals(listOf("series:chapter-1", "series:chapter-2", "series:chapter-3"), after.seenChapterIds)
        assertEquals(before.nextCheckAfterMs, after.nextCheckAfterMs)
        assertTrue("a shrunk answer is an incomplete catalogue", outcome.incompleteCatalog)
        assertFalse(outcome.failed)
        assertTrue(repository.observeUnreadInbox().first().isEmpty())
        assertTrue(status.entries.value.containsKey(seriesFollowSourceKey(site.value, "series")))
    }

    @Test
    fun `an answer for a cancelled follow never re-bases the follow a user just re-added`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val plugin = FakeLibrarySitePlugin(
            descriptor = com.raven.app.core.model.SiteDescriptor(
                id = site,
                displayName = "MangaCopy",
                shortName = "MangaCopy",
                primaryKind = MediaKind.SERIAL_COMIC,
                defaultHost = "mangacopy.example",
            ),
            seriesSource = object : SeriesSource {
                override suspend fun loadChapters(seriesId: String): List<MediaItem> {
                    gate.await()
                    return listOf(chapter(1), chapter(2), chapter(3))
                }
            },
        )
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("race-refollow"), plugins = listOf(plugin))
        val repository = harness.subscriptionRepository
        val status = SeriesCatalogStatus()
        repository.followSeries(
            SeriesFollow(siteId = site, seriesId = "series", title = "Series", url = "https://mangacopy.example/comic/series"),
            listOf(chapter(1), chapter(2)),
        )
        val runner = SeriesFollowSyncRunner(
            subscriptionRepository = repository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
            catalogStatus = status,
        )
        val stale = repository.observeSeriesFollows().first().single()
        val pending = async { runner.syncFollow(stale, forceRefresh = true) }
        runCurrent()

        // Unfollow and follow again while the old request is still running.
        repository.unfollowSeries(site, "series")
        harness.nowMs += 1_000L
        repository.followSeries(
            SeriesFollow(siteId = site, seriesId = "series", title = "Series", url = "https://mangacopy.example/comic/series"),
            listOf(chapter(1), chapter(2)),
        )
        val fresh = repository.observeSeriesFollows().first().single()
        gate.complete(Unit)
        pending.await()

        val after = repository.observeSeriesFollows().first().single()
        // The stale answer must not touch the new follow generation.
        assertEquals(fresh.createdAt, after.createdAt)
        assertEquals(fresh.lastCheckedAt, after.lastCheckedAt)
        assertEquals(fresh.seenChapterIds, after.seenChapterIds)
        assertEquals(fresh.nextCheckAfterMs, after.nextCheckAfterMs)
        assertTrue(repository.observeUnreadInbox().first().isEmpty())
        assertFalse(status.entries.value.containsKey(seriesFollowSourceKey(site.value, "series")))
    }

    @Test
    fun `a site that reports an incomplete catalogue is not counted as a plain failure`() = runTest {
        val plugin = FakeLibrarySitePlugin(
            descriptor = com.raven.app.core.model.SiteDescriptor(
                id = site,
                displayName = "MangaCopy",
                shortName = "MangaCopy",
                primaryKind = MediaKind.SERIAL_COMIC,
                defaultHost = "mangacopy.example",
            ),
            seriesSource = object : SeriesSource {
                override suspend fun loadChapters(seriesId: String): List<MediaItem> =
                    throw SiteException.TruncatedCatalog("章节目录未能完整加载", siteId = site)
            },
        )
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("typed-truncation"), plugins = listOf(plugin))
        val repository = harness.subscriptionRepository
        val status = SeriesCatalogStatus()
        repository.followSeries(
            SeriesFollow(siteId = site, seriesId = "series", title = "Series", url = "https://mangacopy.example/comic/series"),
            listOf(chapter(1), chapter(2)),
        )
        val runner = SeriesFollowSyncRunner(
            subscriptionRepository = repository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
            catalogStatus = status,
        )
        val before = repository.observeSeriesFollows().first().single()

        val outcome = runner.syncFollow(repository.observeSeriesFollows().first().single(), forceRefresh = true)

        assertTrue("typed truncation must surface as an incomplete catalogue", outcome.incompleteCatalog)
        assertFalse(outcome.failed)
        assertEquals(before.lastCheckedAt, repository.observeSeriesFollows().first().single().lastCheckedAt)
        assertTrue(status.entries.value.containsKey(seriesFollowSourceKey(site.value, "series")))
    }

    @Test
    fun `an ordinary network failure stays a failure and claims nothing about the catalogue`() = runTest {
        val plugin = FakeLibrarySitePlugin(
            descriptor = com.raven.app.core.model.SiteDescriptor(
                id = site,
                displayName = "MangaCopy",
                shortName = "MangaCopy",
                primaryKind = MediaKind.SERIAL_COMIC,
                defaultHost = "mangacopy.example",
            ),
            seriesSource = object : SeriesSource {
                override suspend fun loadChapters(seriesId: String): List<MediaItem> =
                    throw SiteException.Network("timeout", siteId = site)
            },
        )
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("network-failure"), plugins = listOf(plugin))
        val repository = harness.subscriptionRepository
        val status = SeriesCatalogStatus()
        repository.followSeries(
            SeriesFollow(siteId = site, seriesId = "series", title = "Series", url = "https://mangacopy.example/comic/series"),
            listOf(chapter(1), chapter(2)),
        )
        val runner = SeriesFollowSyncRunner(
            subscriptionRepository = repository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
            catalogStatus = status,
        )

        val outcome = runner.syncFollow(repository.observeSeriesFollows().first().single(), forceRefresh = true)

        assertTrue(outcome.failed)
        assertFalse(outcome.incompleteCatalog)
        assertFalse(status.entries.value.containsKey(seriesFollowSourceKey(site.value, "series")))
    }
}
