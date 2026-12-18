package com.raven.app.feature.library

import com.raven.app.core.model.ReadingSessionKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StatsReadingTimeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `formats durations across minute and hour boundaries`() {
        assertEquals("不足 1 分钟", formatReadingDuration(0L))
        assertEquals("不足 1 分钟", formatReadingDuration(59_000L))
        assertEquals("1 分钟", formatReadingDuration(60_000L))
        assertEquals("1 小时 30 分钟", formatReadingDuration(90L * 60_000L))
    }

    @Test
    fun `comic and novel sessions merge into total and ranked top books`() = runTest {
        val harness = LibraryTestHarness(MainDispatcherRule().dispatcher, tempFolder.newFolder("reading_time"))
        val repo = harness.readingSessionRepository
        val site = SiteId.MANGACOPY
        repo.record(site, "comic-1", "Comic One", ReadingSessionKind.COMIC, startedAt = 1_000L, durationMs = 120_000L, pagesRead = 10)
        repo.record(site, "comic-1", "Comic One", ReadingSessionKind.COMIC, startedAt = 2_000L, durationMs = 60_000L, pagesRead = 5)
        repo.record(site, "novel-1", "Novel One", ReadingSessionKind.NOVEL, startedAt = 3_000L, durationMs = 999_000L, pagesRead = 0)
        // SERIAL_COMIC must be ignored by both totals and the ranked list.
        repo.record(site, "serial-1", "Serial One", ReadingSessionKind.SERIAL_COMIC, startedAt = 4_000L, durationMs = 500_000L, pagesRead = 0)

        val snapshot = readingTimeFlow(repo).first()
        assertEquals(1_179_000L, snapshot.totalDurationMs)
        assertEquals(2, snapshot.topBooks.size)
        assertEquals("Novel One", snapshot.topBooks[0].stat.mediaTitle)
        assertEquals(ReadingTimeKind.NOVEL, snapshot.topBooks[0].kind)
        assertEquals("Comic One", snapshot.topBooks[1].stat.mediaTitle)
        assertEquals(ReadingTimeKind.COMIC, snapshot.topBooks[1].kind)
    }

    @Test
    fun timeWindowAndVisibilityApplyBeforeRankingAndTotals() = runTest {
        val repo = LibraryTestHarness(MainDispatcherRule().dispatcher, tempFolder.newFolder()).readingSessionRepository
        repeat(10) { repo.record(SiteId.MANGACOPY, "hidden$it", "", "COMIC", 100, 200) }
        repo.record(SiteId.MANGACOPY, "old", "", "COMIC", 99, 500)
        repo.record(SiteId.MANGACOPY, "visible", "", "COMIC", 100, 50)
        val snapshot = readingTimeFlow(repo, since = 100).first()
        val visible = snapshot.visibleTo { !it.mediaId.startsWith("hidden") }
        assertEquals(50L, visible.totalDurationMs)
        assertEquals("visible", visible.topBooks.single().stat.mediaId)
        assertEquals(0L, snapshot.visibleTo { false }.totalDurationMs)
    }

    @Test
    fun `daily reading rows group by work day and keep only comic and novel`() = runTest {
        val repo = LibraryTestHarness(MainDispatcherRule().dispatcher, tempFolder.newFolder("reading_daily")).readingSessionRepository
        val day = 86_400_000L
        val base = 10L * day
        repo.record(SiteId.MANGACOPY, "c1", "Comic", ReadingSessionKind.COMIC, startedAt = base + 1_000L, durationMs = 60_000L, pagesRead = 3)
        repo.record(SiteId.MANGACOPY, "c1", "Comic", ReadingSessionKind.COMIC, startedAt = base + 2_000L, durationMs = 30_000L, pagesRead = 2)
        repo.record(SiteId.MANGACOPY, "c2", "Comic 2", ReadingSessionKind.COMIC, startedAt = base + 5_000L, durationMs = 15_000L, pagesRead = 1)
        repo.record(SiteId.MANGACOPY, "n1", "Novel", ReadingSessionKind.NOVEL, startedAt = base + day, durationMs = 120_000L, pagesRead = 0)
        repo.record(SiteId.MANGACOPY, "s1", "Serial", ReadingSessionKind.SERIAL_COMIC, startedAt = base, durationMs = 500_000L, pagesRead = 0)

        val all = repo.dailyReading(since = 0L, dayMillis = day).first()
        assertEquals(listOf(base, base, base + day), all.map { it.dayStartMs })
        assertEquals(listOf("c1", "c2", "n1"), all.map { it.mediaId })
        assertEquals(90_000L, all[0].durationMs)
        assertEquals(5, all[0].pagesRead)
        assertEquals(ReadingSessionKind.NOVEL, all[2].mediaKind)
        val novels = repo.dailyReading(since = base + day, dayMillis = day).first()
        assertEquals(listOf("n1"), novels.map { it.mediaId })
        assertEquals(120_000L, novels.single().durationMs)
    }

    @Test
    fun `null repository yields an empty snapshot`() = runTest {
        val snapshot = readingTimeFlow(null).first()
        assertEquals(0L, snapshot.totalDurationMs)
        assertEquals(emptyList<ReadingBookEntry>(), snapshot.topBooks)
    }
}
