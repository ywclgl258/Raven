package com.raven.app.core.database

import com.raven.app.core.database.domain.readingHistoryByWork
import com.raven.app.core.database.domain.seriesCatalogDelta
import com.raven.app.core.database.domain.seriesSchedule
import com.raven.app.core.database.domain.uniqueChapterIds
import com.raven.app.core.database.mapper.annotationRows
import com.raven.app.core.database.mapper.sessionRows
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.ReadingSession
import com.raven.app.core.model.SeriesCatalogIntegrity
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.classifySeriesCatalog
import com.raven.app.core.model.computeSmartUpdateSchedule
import com.raven.app.core.model.latestReadingByWork
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingMigrationTest {
    @Test
    fun `catalog classification and the first occurrence of each new chapter match the domain contract`() {
        val stored = listOf("a", "b", "", "a", "c")
        for (ids in listOf(
            emptyList(), listOf("a"), listOf("b", "a", "c"), listOf("a", "d"),
            listOf("c", "a", "d", "d", "e"), listOf("a", "b", "c"),
        )) {
            val chapters = ids.mapIndexed { index, id ->
                MediaItem(SiteId.HIPMH, id, "url-$index", MediaKind.SERIAL_COMIC, "chapter-$index")
            }
            val expected = classifySeriesCatalog(stored, chapters)
            val delta = seriesCatalogDelta(stored, chapters)
            assertEquals(expected, delta.integrity)
            if (expected == SeriesCatalogIntegrity.COMPLETE) {
                assertEquals(chapters.filter { it.id !in stored }.distinctBy { it.id }, delta.added)
                assertEquals((stored + ids).distinct(), delta.baseline)
            } else {
                assertEquals(emptyList<MediaItem>(), delta.added)
                assertEquals(stored, delta.baseline)
            }
        }
        val large = List(3_000) { "book:${it % 1_201}" }
        assertEquals(large.distinct(), uniqueChapterIds(large))
    }

    @Test
    fun `follow cadence handles missing and restored timestamps`() {
        val values = listOf(null, -1L, 0L, 27_000_000L, 1_000_000_000L, Long.MAX_VALUE)
        for (last in values) for (average in values) for (count in 0..1) {
            val expected = computeSmartUpdateSchedule(last, average, count, 123_456_789L)
            assertEquals(expected, seriesSchedule(last, average, count, 123_456_789L))
        }
    }

    @Test
    fun `history keeps the latest address but carries metadata from the same site and work only`() {
        val random = Random(725)
        val rows = List(350) { index ->
            val site = if (index % 2 == 0) SiteId.HIPMH else SiteId.MANGACOPY
            val work = "work-${index % 11}"
            val suffix = listOf("a", "b", "😀", "\uE000").random(random)
            val id = if (index % 9 == 0) work else "$work:$suffix"
            ReadingProgress(
                siteId = site,
                mediaId = id,
                url = "url-$index",
                title = if (index % 3 == 0) work else "name-$index · part",
                coverUrl = if (index % 5 == 0) "cover-$index" else "",
                kind = MediaKind.SERIAL_COMIC,
                currentPage = index + 1,
                totalPages = 400,
                updatedAt = random.nextLong(5),
                seriesId = work.takeIf { index % 4 == 0 },
                seriesTitle = "title-$index".takeIf { index % 6 == 0 },
                seriesUrl = "series-url-$index".takeIf { index % 7 == 0 },
            )
        }
        for (batch in listOf(rows, rows.asReversed(), rows.take(1), rows.take(25), rows.drop(348))) {
            assertEquals(batch.latestReadingByWork(), batch.readingHistoryByWork())
        }
    }

    @Test
    fun `writes preserve blank handling and UTF16 truncation without changing site or chapter identifiers`() {
        val longText = "  " + "字".repeat(499) + "😀" + "尾".repeat(1_001) + "   "
        val rows = listOf(
            NovelAnnotation(-2, SiteId.COPYNOVEL, "book", " ch ", longText, -2, 1, -3, 5, longText, "  ", null, -1, 3),
            NovelAnnotation(2, SiteId.COPYNOVEL, "book", "ch2", "  ", 1, 2, 3, 8, null, longText, " red ", 1, 2),
        )
        assertEquals(rows.map { it.toEntity() }, rows.annotationRows())
        val sessions = listOf(
            ReadingSession(SiteId.HIPMH, "book", "  comic ", longText, -1, -2, -1),
            ReadingSession(SiteId.HIPMH, "book2", "novel", " title ", 90, 3, 1),
        )
        assertEquals(sessions.map { it.toEntity() }, sessions.sessionRows())
    }
}
