package com.raven.app.feature.library

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SeriesCatalogIntegrity
import com.raven.app.core.model.classifySeriesCatalog
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SeriesSource
import com.raven.app.core.database.repository.followSeries
import com.raven.app.core.database.repository.observeSeriesFollows
import com.raven.app.core.model.SeriesFollow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * S1: a serial catalogue that arrives empty or truncated must never be read as "no updates".
 * These cases drive the real [SeriesFollowSyncRunner] against in-memory repositories.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesCatalogSyncIntegrityTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val site = SiteId.MANGACOPY

    private fun chapter(index: Int, title: String = "第 $index 话") = MediaItem(
        siteId = site,
        id = "series:chapter-$index",
        url = "https://mangacopy.example/comic/series/chapter-$index",
        kind = MediaKind.SERIAL_COMIC,
        title = title,
    )

    private fun harnessWith(chapters: suspend () -> List<MediaItem>, block: suspend (SeriesHarness) -> Unit) = runTest {
        val source = object : SeriesSource {
            override suspend fun loadChapters(seriesId: String): List<MediaItem> = chapters()
        }
        val plugin = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(
                id = site,
                displayName = "MangaCopy",
                shortName = "MangaCopy",
                primaryKind = MediaKind.SERIAL_COMIC,
                defaultHost = "mangacopy.example",
            ),
            seriesSource = source,
        )
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder(), plugins = listOf(plugin))
        block(SeriesHarness(harness))
    }

    private class SeriesHarness(val harness: LibraryTestHarness) {
        val repository get() = harness.subscriptionRepository
        val status = SeriesCatalogStatus()
        val runner = SeriesFollowSyncRunner(
            subscriptionRepository = harness.subscriptionRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
            catalogStatus = status,
        )
        suspend fun follow(known: List<MediaItem>) = repository.followSeries(
            SeriesFollow(siteId = SiteId.MANGACOPY, seriesId = "series", title = "Series", url = "https://mangacopy.example/comic/series"),
            known,
        )
        suspend fun current() = repository.observeSeriesFollows().first().single()
        suspend fun unread() = repository.observeUnreadInbox().first().filter { it.sourceKind == com.raven.app.core.model.InboxSourceKind.SERIES_FOLLOW }
    }

    @Test
    fun `an empty catalogue keeps the baseline and creates no inbox entry`() = harnessWith({ emptyList() }) { h ->
        val known = (1..3).map(::chapter)
        h.follow(known)
        val before = h.current()
        h.harness.nowMs += 3_600_000L

        val outcome = h.runner.syncFollow(h.current(), forceRefresh = true)

        assertTrue(outcome.incompleteCatalog)
        assertFalse(outcome.failed)
        val after = h.current()
        assertEquals(before.lastCheckedAt, after.lastCheckedAt)
        assertEquals(before.seenChapterIds, after.seenChapterIds)
        assertTrue(h.unread().isEmpty())
        assertTrue(seriesFollowSourceKey(SiteId.MANGACOPY.value, "series") in h.status.incompleteSourceKeys.value)
    }

    @Test
    fun `a truncated catalogue is rejected instead of clearing seen chapters`() = harnessWith({ listOf(chapter(1)) }) { h ->
        val known = (1..6).map(::chapter)
        h.follow(known)
        val before = h.current()

        val outcome = h.runner.syncFollow(h.current(), forceRefresh = true)

        assertTrue(outcome.incompleteCatalog)
        val after = h.current()
        assertEquals(before.seenChapterIds, after.seenChapterIds)
        assertEquals(before.lastCheckedAt, after.lastCheckedAt)
        assertTrue(h.unread().isEmpty())
    }

    @Test
    fun `a recovered catalogue reports only the one new chapter and keeps unfinished progress`() = runTest {
        var chapters = listOf<MediaItem>()
        val source = object : SeriesSource {
            override suspend fun loadChapters(seriesId: String): List<MediaItem> = chapters
        }
        val plugin = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(
                id = site,
                displayName = "MangaCopy",
                shortName = "MangaCopy",
                primaryKind = MediaKind.SERIAL_COMIC,
                defaultHost = "mangacopy.example",
            ),
            seriesSource = source,
        )
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder(), plugins = listOf(plugin))
        val repository = harness.subscriptionRepository
        val known = (1..5).map(::chapter)
        repository.followSeries(
            SeriesFollow(siteId = site, seriesId = "series", title = "Series", url = "https://mangacopy.example/comic/series"),
            known,
        )
        val runner = SeriesFollowSyncRunner(
            subscriptionRepository = repository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
            catalogStatus = SeriesCatalogStatus(),
        )
        // The user is halfway through chapter 3 and has not finished it.
        harness.historyRepository.saveReadingProgress(
            com.raven.app.core.model.ReadingProgress(
                siteId = site,
                mediaId = "series:chapter-3",
                url = "https://mangacopy.example/comic/series/chapter-3",
                title = "第 3 话",
                kind = MediaKind.SERIAL_COMIC,
                currentPage = 12,
                totalPages = 40,
                updatedAt = harness.nowMs,
                completed = false,
            ),
        )

        // Interrupted catalogues must not advance anything.
        chapters = emptyList()
        assertTrue(runner.syncFollow(repository.observeSeriesFollows().first().single(), forceRefresh = true).incompleteCatalog)
        chapters = listOf(chapter(1), chapter(2))
        assertTrue(runner.syncFollow(repository.observeSeriesFollows().first().single(), forceRefresh = true).incompleteCatalog)

        // The catalogue comes back with exactly one new chapter.
        chapters = (1..6).map(::chapter)
        val recovered = runner.syncFollow(repository.observeSeriesFollows().first().single(), forceRefresh = true)

        assertFalse(recovered.incompleteCatalog)
        assertEquals(1, recovered.newlyDiscovered)
        val unread = repository.observeUnreadInbox().first().filter { it.sourceKind == com.raven.app.core.model.InboxSourceKind.SERIES_FOLLOW }
        assertEquals(1, unread.size)
        assertEquals("series:chapter-6", unread.single().item.id)
        // The unfinished chapter 3 keeps its exact page position.
        val progress = harness.historyRepository.getReadingProgress(site, "series:chapter-3")
        assertEquals(12, progress?.currentPage)
        assertFalse(progress?.completed == true)
    }

    @Test
    fun `reordered reversed and duplicated catalogues never report false new chapters`() = runTest {
        var chapters = (1..6).map(::chapter)
        val source = object : SeriesSource {
            override suspend fun loadChapters(seriesId: String): List<MediaItem> = chapters
        }
        val plugin = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(
                id = site,
                displayName = "MangaCopy",
                shortName = "MangaCopy",
                primaryKind = MediaKind.SERIAL_COMIC,
                defaultHost = "mangacopy.example",
            ),
            seriesSource = source,
        )
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder(), plugins = listOf(plugin))
        val repository = harness.subscriptionRepository
        repository.followSeries(
            SeriesFollow(siteId = site, seriesId = "series", title = "Series", url = "https://mangacopy.example/comic/series"),
            (1..6).map(::chapter),
        )
        val runner = SeriesFollowSyncRunner(
            subscriptionRepository = repository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
        )

        chapters = (1..6).map(::chapter).reversed()
        assertEquals(0, runner.syncFollow(repository.observeSeriesFollows().first().single(), forceRefresh = true).newlyDiscovered)
        chapters = (1..6).map(::chapter) + listOf(chapter(3), chapter(4))
        assertEquals(0, runner.syncFollow(repository.observeSeriesFollows().first().single(), forceRefresh = true).newlyDiscovered)
        // A renamed chapter with the same stable ID is still the same chapter.
        chapters = (1..6).map { chapter(it, title = "改名后的第 $it 话") }
        assertEquals(0, runner.syncFollow(repository.observeSeriesFollows().first().single(), forceRefresh = true).newlyDiscovered)
        assertTrue(repository.observeUnreadInbox().first().isEmpty())
    }

    @Test
    fun `a short follow still rejects a catalogue that loses half its chapters`() = runTest {
        var chapters = (1..3).map(::chapter)
        val source = object : SeriesSource {
            override suspend fun loadChapters(seriesId: String): List<MediaItem> = chapters
        }
        val plugin = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(
                id = site,
                displayName = "MangaCopy",
                shortName = "MangaCopy",
                primaryKind = MediaKind.SERIAL_COMIC,
                defaultHost = "mangacopy.example",
            ),
            seriesSource = source,
        )
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder(), plugins = listOf(plugin))
        val repository = harness.subscriptionRepository
        val status = SeriesCatalogStatus()
        repository.followSeries(
            SeriesFollow(siteId = site, seriesId = "series", title = "Series", url = "https://mangacopy.example/comic/series"),
            (1..3).map(::chapter),
        )
        val runner = SeriesFollowSyncRunner(
            subscriptionRepository = repository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
            catalogStatus = status,
        )
        val before = repository.observeSeriesFollows().first().single()

        // Three known chapters, only one returned: two thirds missing must not advance anything.
        chapters = listOf(chapter(1))
        val truncated = runner.syncFollow(repository.observeSeriesFollows().first().single(), forceRefresh = true)

        assertTrue(truncated.incompleteCatalog)
        val after = repository.observeSeriesFollows().first().single()
        assertEquals(before.lastCheckedAt, after.lastCheckedAt)
        assertEquals(before.seenChapterIds, after.seenChapterIds)
        assertEquals(before.nextCheckAfterMs, after.nextCheckAfterMs)
        assertTrue(repository.observeUnreadInbox().first().isEmpty())
        assertTrue(seriesFollowSourceKey(site.value, "series") in status.incompleteSourceKeys.value)

        // Recovery with the original three plus one genuinely new chapter reports exactly one.
        chapters = (1..4).map(::chapter)
        val recovered = runner.syncFollow(repository.observeSeriesFollows().first().single(), forceRefresh = true)

        assertFalse(recovered.incompleteCatalog)
        assertEquals(1, recovered.newlyDiscovered)
        val unread = repository.observeUnreadInbox().first()
            .filter { it.sourceKind == com.raven.app.core.model.InboxSourceKind.SERIES_FOLLOW }
        assertEquals(listOf("series:chapter-4"), unread.map { it.item.id })
        assertFalse(seriesFollowSourceKey(site.value, "series") in status.incompleteSourceKeys.value)
    }

    @Test
    fun `the classifier separates empty truncated and complete catalogues`() {
        val known = (1..6).map { "series:chapter-$it" }
        assertEquals(SeriesCatalogIntegrity.EMPTY, com.raven.app.core.model.classifySeriesCatalog(known, emptyList()))
        assertEquals(
            SeriesCatalogIntegrity.TRUNCATED,
            com.raven.app.core.model.classifySeriesCatalog(known, listOf(chapter(1), chapter(2))),
        )
        assertEquals(
            SeriesCatalogIntegrity.COMPLETE,
            com.raven.app.core.model.classifySeriesCatalog(known, (1..6).map(::chapter).reversed()),
        )
        assertEquals(
            SeriesCatalogIntegrity.COMPLETE,
            com.raven.app.core.model.classifySeriesCatalog(known, (1..7).map(::chapter)),
        )
        // A brand-new follow has no history to judge against.
        assertEquals(
            SeriesCatalogIntegrity.COMPLETE,
            com.raven.app.core.model.classifySeriesCatalog(emptyList(), listOf(chapter(1))),
        )
    }

    @Test
    fun `the classifier thresholds match the short-follow boundaries`() {
        // Known 2, one returned: exactly half missing is enough to distrust the catalogue.
        assertEquals(
            SeriesCatalogIntegrity.TRUNCATED,
            classifySeriesCatalog(listOf("series:chapter-1", "series:chapter-2"), listOf(chapter(1))),
        )
        // Known 3, one returned: two thirds missing.
        assertEquals(
            SeriesCatalogIntegrity.TRUNCATED,
            classifySeriesCatalog((1..3).map { "series:chapter-$it" }, listOf(chapter(1))),
        )
        // Known 3, two returned: one third missing stays within ordinary churn.
        assertEquals(
            SeriesCatalogIntegrity.COMPLETE,
            classifySeriesCatalog((1..3).map { "series:chapter-$it" }, listOf(chapter(1), chapter(2))),
        )
        // Known 1, empty catalogue is empty regardless of history.
        assertEquals(
            SeriesCatalogIntegrity.EMPTY,
            classifySeriesCatalog(listOf("series:chapter-1"), emptyList()),
        )
        // Known 1, a different chapter: a reissued ID must not pin the follow forever.
        assertEquals(
            SeriesCatalogIntegrity.COMPLETE,
            classifySeriesCatalog(listOf("series:chapter-1"), listOf(chapter(2))),
        )
    }
}
