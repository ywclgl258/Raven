package com.raven.app.feature.library

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SeriesCatalogIntegrity
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.classifySeriesCatalog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** S1: a serial catalogue that arrives empty, truncated or reordered never becomes a false update. */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesCatalogSyncIntegrityTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun harness(folder: String) = SeriesFollowTestHarness(mainRule.dispatcher, tempFolder.newFolder(folder))

    private fun chapters(h: SeriesFollowTestHarness, vararg indices: Int) = indices.map { h.chapter(it) }

    @Test
    fun `an empty catalogue keeps the baseline and creates no inbox entry`() = runTest {
        val h = harness("empty")
        h.follow(1, 2, 3)
        val before = h.current()
        h.harness.nowMs += 3_600_000L
        h.chapters = emptyList()

        val outcome = h.sync()

        assertTrue(outcome.incompleteCatalog)
        assertFalse(outcome.failed)
        assertEquals(before.lastCheckedAt, h.current().lastCheckedAt)
        assertEquals(before.seenChapterIds, h.current().seenChapterIds)
        assertTrue(h.unread().isEmpty())
        assertTrue(h.status.entries.value.containsKey(seriesFollowSourceKey(h.site.value, h.seriesId)))
    }

    @Test
    fun `a truncated catalogue is rejected instead of clearing seen chapters`() = runTest {
        val h = harness("truncated")
        h.follow(1, 2, 3, 4, 5, 6)
        val before = h.current()
        h.chapters = listOf(h.chapter(1))

        val outcome = h.sync()

        assertTrue(outcome.incompleteCatalog)
        assertEquals(before.seenChapterIds, h.current().seenChapterIds)
        assertEquals(before.lastCheckedAt, h.current().lastCheckedAt)
        assertTrue(h.unread().isEmpty())
    }

    @Test
    fun `a recovered catalogue reports only the one new chapter and keeps unfinished progress`() = runTest {
        val h = harness("recovered")
        h.follow(1, 2, 3, 4, 5)
        h.saveProgress(chapterIndex = 3, page = 12)

        h.chapters = emptyList()
        assertTrue(h.sync().incompleteCatalog)
        h.chapters = chapters(h, 1, 2)
        assertTrue(h.sync().incompleteCatalog)

        h.chapters = chapters(h, 1, 2, 3, 4, 5, 6)
        val recovered = h.sync()

        assertFalse(recovered.incompleteCatalog)
        assertEquals(1, recovered.newlyDiscovered)
        assertEquals(listOf("series:chapter-6"), h.unread().map { it.item.id })
        val progress = h.harness.historyRepository.getReadingProgress(h.site, "series:chapter-3")
        assertEquals(12, progress?.currentPage)
        assertFalse(progress?.completed == true)
    }

    @Test
    fun `reordered reversed and duplicated catalogues never report false new chapters`() = runTest {
        val h = harness("reordered")
        h.follow(1, 2, 3, 4, 5, 6)

        h.chapters = chapters(h, 6, 5, 4, 3, 2, 1)
        assertEquals(0, h.sync().newlyDiscovered)
        h.chapters = chapters(h, 1, 2, 3, 4, 5, 6, 3, 4)
        assertEquals(0, h.sync().newlyDiscovered)
        h.chapters = (1..6).map { h.chapter(it, title = "改名后的第 $it 话") }
        assertEquals(0, h.sync().newlyDiscovered)
        assertTrue(h.unread().isEmpty())
    }

    @Test
    fun `a pure reorder advances nothing and a genuine new chapter still arrives`() = runTest {
        val h = harness("reorder-baseline")
        h.follow(1, 2, 3, 4)
        h.chapters = chapters(h, 1, 2, 3, 4)
        assertEquals(0, h.sync().newlyDiscovered)
        val checkedAt = h.current().lastCheckedAt
        val seen = h.current().seenChapterIds
        val nextAfter = h.current().nextCheckAfterMs

        h.harness.nowMs += 3_600_000L
        h.chapters = chapters(h, 4, 3, 2, 1)
        val reordered = h.sync()
        assertFalse(reordered.incompleteCatalog)
        assertEquals(0, reordered.newlyDiscovered)
        assertEquals(checkedAt, h.current().lastCheckedAt)
        assertEquals(seen, h.current().seenChapterIds)
        assertEquals(nextAfter, h.current().nextCheckAfterMs)
        assertTrue(h.unread().isEmpty())

        h.chapters = chapters(h, 5, 4, 3, 2, 1)
        val added = h.sync()
        assertEquals(1, added.newlyDiscovered)
        assertEquals(listOf("series:chapter-5"), h.unread().map { it.item.id })
        val advanced = requireNotNull(h.current().lastCheckedAt)
        val before = requireNotNull(checkedAt)
        assertTrue("lastCheckedAt must advance on a real new chapter", advanced > before)
    }

    @Test
    fun `a short follow rejects a catalogue that loses half its chapters`() = runTest {
        val h = harness("short-truncated")
        h.follow(1, 2, 3)
        val before = h.current()
        h.chapters = listOf(h.chapter(1))

        assertTrue(h.sync().incompleteCatalog)
        assertEquals(before.lastCheckedAt, h.current().lastCheckedAt)
        assertEquals(before.seenChapterIds, h.current().seenChapterIds)
        assertTrue(h.unread().isEmpty())
    }

    @Test
    fun `a multi-chapter update, its repeat and a second check report each new chapter once`() = runTest {
        val h = harness("multi")
        h.follow(1, 2)

        h.chapters = chapters(h, 1, 2, 3, 4)
        assertEquals(2, h.sync().newlyDiscovered)
        assertEquals(setOf("series:chapter-3", "series:chapter-4"), h.unread().map { it.item.id }.toSet())

        assertEquals(0, h.sync().newlyDiscovered)
        assertEquals(0, h.sync().newlyDiscovered)
        assertEquals(2, h.unread().size)
    }

    @Test
    fun `growing through consecutive new chapters never re-reports an earlier one`() = runTest {
        val h = harness("growing")
        h.follow(1)
        h.chapters = chapters(h, 2)
        assertEquals(1, h.sync().newlyDiscovered)
        assertEquals(listOf("series:chapter-2"), h.unread().map { it.item.id })

        assertEquals(0, h.sync().newlyDiscovered)
        h.chapters = chapters(h, 2, 3)
        assertEquals(1, h.sync().newlyDiscovered)
        assertEquals("series:chapter-3", h.unread().last().item.id)
        h.chapters = chapters(h, 2, 3, 4)
        assertEquals(1, h.sync().newlyDiscovered)
        assertEquals("series:chapter-4", h.unread().last().item.id)

        h.chapters = chapters(h, 1, 2, 3, 4)
        assertEquals(0, h.sync().newlyDiscovered)
        assertEquals(setOf("series:chapter-2", "series:chapter-3", "series:chapter-4"), h.unread().map { it.item.id }.toSet())
        assertTrue(h.current().seenChapterIds.containsAll(listOf("series:chapter-1", "series:chapter-2", "series:chapter-3", "series:chapter-4")))
    }

    @Test
    fun `a complete id replacement does not flood the inbox`() = runTest {
        val h = harness("replacement")
        h.follow(1, 2, 3, 4, 5, 6)
        h.chapters = (10..15).map { h.chapter(it) }

        assertTrue(h.sync().incompleteCatalog)
        assertTrue(h.unread().isEmpty())
    }

    @Test
    fun `an incomplete catalogue is never summarised as having no new content`() {
        val onlyIncomplete = SubscriptionSyncSummary(totalSources = 1, incompleteSourceCount = 1)
        assertEquals("1 个追更目录不完整，稍后自动重试", onlyIncomplete.toStatusMessage())
        assertTrue(!onlyIncomplete.toStatusMessage().contains("暂无新内容"))

        // A real update keeps the new-content framing and mentions the incomplete source once.
        val mixed = SubscriptionSyncSummary(totalSources = 2, newlyDiscoveredCount = 2, incompleteSourceCount = 1)
        assertEquals("发现 2 条新内容（1 个追更目录不完整，已保留进度）", mixed.toStatusMessage())

        // An ordinary clean pass is unchanged.
        assertEquals("检查完成，暂无新内容", SubscriptionSyncSummary(totalSources = 1).toStatusMessage())
    }

    @Test
    fun `the classifier compares distinct ids by set and order`() {
        val known = (1..6).map { "series:chapter-$it" }
        fun media(index: Int) = MediaItem(
            siteId = SiteId.MANGACOPY,
            id = "series:chapter-$index",
            url = "https://mangacopy.example/comic/series/chapter-$index",
            kind = MediaKind.SERIAL_COMIC,
            title = "第 $index 话",
        )
        assertEquals(SeriesCatalogIntegrity.EMPTY, classifySeriesCatalog(known, emptyList()))
        assertEquals(SeriesCatalogIntegrity.TRUNCATED, classifySeriesCatalog(known, (1..5).map(::media)))
        assertEquals(SeriesCatalogIntegrity.TRUNCATED, classifySeriesCatalog(known, listOf(media(1), media(2))))
        // 3 -> 2 and 2 -> 1: a catalogue that only shrinks is never accepted.
        assertEquals(
            SeriesCatalogIntegrity.TRUNCATED,
            classifySeriesCatalog((1..3).map { "series:chapter-$it" }, listOf(media(1), media(2))),
        )
        assertEquals(
            SeriesCatalogIntegrity.TRUNCATED,
            classifySeriesCatalog((1..2).map { "series:chapter-$it" }, listOf(media(1))),
        )
        assertEquals(SeriesCatalogIntegrity.REORDERED, classifySeriesCatalog(known, (1..6).map(::media).reversed()))
        assertEquals(SeriesCatalogIntegrity.COMPLETE, classifySeriesCatalog(known, (1..6).map(::media)))
        assertEquals(SeriesCatalogIntegrity.COMPLETE, classifySeriesCatalog(known, (1..6).map(::media) + media(3)))
        assertEquals(SeriesCatalogIntegrity.COMPLETE, classifySeriesCatalog(known, (1..8).map(::media)))
        assertEquals(SeriesCatalogIntegrity.COMPLETE, classifySeriesCatalog(emptyList(), listOf(media(1))))
        assertEquals(SeriesCatalogIntegrity.COMPLETE, classifySeriesCatalog(listOf("series:chapter-1"), listOf(media(2))))
        assertEquals(SeriesCatalogIntegrity.EMPTY, classifySeriesCatalog(listOf("series:chapter-1"), emptyList()))
    }
}
