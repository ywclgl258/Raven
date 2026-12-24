package com.raven.app

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.RavenDatabase
import com.raven.app.core.database.RoomTransactionRunner
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.ReadingSessionRepository
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.ReadingSession
import com.raven.app.core.model.ReadingSessionKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WatchProgress
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Use the host process' actual native library, while keeping all fixture rows off disk. */
@RunWith(AndroidJUnit4::class)
class RustDeviceContractTest {
    private fun inMemory(block: suspend (RavenDatabase, RoomTransactionRunner) -> Unit) = runBlocking {
        if (BuildConfig.RUST_PLUGINS) {
            withTimeout(15_000) { while (!RustParsers.available) delay(50) }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val room = Room.inMemoryDatabaseBuilder(context, RavenDatabase::class.java).build()
        try {
            withTimeout(20_000) { block(room, RoomTransactionRunner(room)) }
            assertEquals(BuildConfig.RUST_PLUGINS, RustParsers.available)
        } finally {
            room.close()
        }
    }

    @Test
    fun indexRebuildAndIncrementalChangesUseTheSameConnection() = inMemory { db, tx ->
        if (BuildConfig.RUST_PLUGINS) verifyRustRuleEngineOnDevice()
        val metrics = NativeDeviceMetrics()
        val history = HistoryRepository(db.watchProgressDao(), db.readingProgressDao(), tx)
        val search = db.libraryFtsDao()
        val sample = WatchProgress(
            SiteId.R34V, "a", "", "Orbit", positionMs = 2_000, durationMs = 120_000, updatedAt = 1,
        )
        tx.runWithoutFtsTriggers { history.saveWatchProgress(sample) }
        history.saveWatchProgress(sample.copy(mediaId = "b", title = "Suborbit", updatedAt = 2))
        assertEquals(listOf("a", "b"), search.search("orbi").map { it.mediaId })
        assertTrue(search.search("orbi", hiddenSites = listOf(sample.siteId.value)).isEmpty())
        history.saveWatchProgress(sample.copy(positionMs = 35_000, updatedAt = 3))
        assertEquals(35_000L, search.search("orbit", limit = 1).single().positionMs)
        history.removeWatchProgress(sample.siteId, "a")
        assertEquals("b", search.search("orbi").single().mediaId)
        metrics.report(550, 551)
    }

    private fun verifyRustRuleEngineOnDevice() {
        assertTrue(RustParsers.available)
        assertEquals(2, RustContract.version())

        data class Rule(
            val host: String, val name: String, val searchable: Boolean,
            val item: String, val link: String, val thumb: String,
            val container: String, val image: String, val pager: String,
        )

        fun validate(item: String): Rule? {
            val json = """{"engine":"wordpress-photo-v1","host":"www.4khd.com","name":"Gallery",
                "item":"$item","link":"a.album","thumb":"img.cover",
                "container":"div.gallery","image":"img.page","pager":"a.next"}"""
            return RustParsers.request(262, { bytes(json.encodeToByteArray()) }) {
                Rule(text(), text(), flag(), text(), text(), text(), text(), text(), text())
            }
        }

        val rule = requireNotNull(validate("article.post"))
        assertEquals(
            Rule("www.4khd.com", "Gallery", false, "article.post", "a.album", "img.cover",
                "div.gallery", "img.page", "a.next"),
            rule,
        )
        val origin = "https://${rule.host}"
        val feed = """<article class="post"><a class="album" href="/42.html">Night &amp; Day</a>
            <img class="cover" data-src="/cover.jpg"></article>
            <article class="post"><a class="album" href="https://evil.example/43.html">Foreign</a></article>
            <a class="next" href="/page/2/">Next</a>"""
        val (cards, pages) = requireNotNull(RustParsers.request(264, {
            int(0)
            text("$origin/")
            text(feed)
            text(rule.item)
            text(rule.link)
            text(rule.thumb)
            text(rule.pager)
        }) {
            List(count(12)) { Triple(text(), text(), text()) } to List(count(4)) { text() }
        })
        assertEquals(listOf(Triple("$origin/42.html", "Night & Day", "$origin/cover.jpg")), cards)
        assertEquals(listOf("$origin/page/2/"), pages)

        val detail = """<div class="gallery">
            <a href="/full.jpg"><img class="page" src="/small.jpg"></a>
            <img class="page" data-src="/second.webp">
            <img class="page" src="https://evil.example/other.jpg"></div>"""
        val images = requireNotNull(RustParsers.request(264, {
            int(1)
            text(cards.single().first)
            text(detail)
            text(rule.container)
            text(rule.image)
            text(rule.host)
        }) {
            List(count(4)) { text() }
        })
        assertEquals(listOf("$origin/full.jpg", "$origin/second.webp"), images)
        assertNull(validate("[unclosed"))
    }

    @Test
    fun repositoryWritesShareTheRoomTransactionAndRollback() = inMemory { db, tx ->
        val metrics = NativeDeviceMetrics()
        val site = SiteId.NHENTAI
        val favorites = FavoriteRepository(db.favoriteDao(), tx)
        val searches = SearchHistoryRepository(db.searchHistoryDao(), tx, maxEntriesPerSite = 2)
        val favorite = FavoriteItem(site, "a", FavoriteKind.COMIC, "Orbit", "", addedAt = 1, extra = mapOf("a" to "b"))
        class Rollback : RuntimeException()
        try {
            tx {
                favorites.add(favorite)
                assertTrue(favorites.isFavorite(site, favorite.kind, "a"))
                assertTrue(searches.recordSearch(site, "discard"))
                throw Rollback()
            }
        } catch (_: Rollback) {
            assertFalse(favorites.isFavorite(site, favorite.kind, "a"))
            assertTrue(searches.observeBySite(site).first().isEmpty())
        }
        assertTrue(favorites.toggle(favorite))
        assertEquals(favorite, favorites.observeBySiteAndKind(site, favorite.kind).first().single())
        assertFalse(favorites.toggle(favorite))
        assertTrue(favorites.observeAll().first().isEmpty())
        assertTrue(searches.recordSearch(site, "  keep  "))
        assertEquals("keep", searches.observeAll().first().single().query)
        searches.clearSite(site)
        assertTrue(searches.observeAll().first().isEmpty())
        metrics.report(561, 572)
    }

    @Test
    fun progressAndDownloadsPreserveUserMetadata() = inMemory { db, tx ->
        val metrics = NativeDeviceMetrics()
        val site = SiteId.NHENTAI
        val history = HistoryRepository(db.watchProgressDao(), db.readingProgressDao(), tx)
        val row = ReadingProgress(
            site, "book", "", "Book", currentPage = 2, totalPages = 50, updatedAt = 10,
            seriesId = "series", seriesTitle = "Series",
        )
        history.saveReadingProgress(row)
        val next = history.saveReadingProgress(row.copy(currentPage = 5, seriesId = null, seriesTitle = null, updatedAt = 12))
        assertEquals("series", next.seriesId)
        assertEquals("Series", next.seriesTitle)
        assertEquals(next, history.saveReadingProgress(row.copy(updatedAt = 11)))
        assertEquals(next, history.observeReadingProgress(site, "book").first())
        val downloads = DownloadStateRepository(db.downloadItemDao(), transactionRunner = tx)
        val job = DownloadItem(
            "key", site, "book", "", "Book", kind = DownloadKind.COMIC, status = DownloadStatus.QUEUED,
            groupName = "group", selectedPages = listOf(1, 3), createdAt = 10,
        )
        downloads.upsert(job)
        downloads.setPinnedKeep(job.id, true)
        downloads.upsertAll(listOf(job.copy(status = DownloadStatus.DOWNLOADING, groupName = "")))
        val saved = downloads.observeById(job.id).first()
        assertEquals(job.copy(status = DownloadStatus.DOWNLOADING, pinnedKeep = true), saved)
        metrics.report(554, 577, 580)
    }

    @Test
    fun lastBatchFailureRollsBackAllReadingSessionsAndAllowsRetry() = inMemory { db, tx ->
        val metrics = NativeDeviceMetrics()
        val sessions = ReadingSessionRepository(db.readingSessionDao(), transactionRunner = tx)
        val rows = List(259) { index ->
            ReadingSession(SiteId.NHENTAI, "book-$index", ReadingSessionKind.COMIC, "试读 $index", 100L + index, 10L, 1)
        }
        val sqlite = db.openHelper.writableDatabase
        sqlite.execSQL(
            """CREATE TRIGGER fail_last BEFORE INSERT ON reading_sessions
               WHEN NEW.media_id = 'book-258' BEGIN SELECT RAISE(ABORT, 'last batch rejected'); END""",
        )
        try {
            sessions.replaceAllRows(rows)
            throw AssertionError("Expected a constraint violation on the last row")
        } catch (expected: SQLiteConstraintException) {
            assertTrue(expected.message.orEmpty().contains("last batch rejected"))
        } finally {
            sqlite.execSQL("DROP TRIGGER fail_last")
        }
        assertTrue(sessions.getAllRows().isEmpty())
        sessions.replaceAllRows(rows)
        assertEquals(rows, sessions.getAllRows().sortedBy { it.startedAt })
        assertEquals(2590L, sessions.totalDurationMs().first())
        metrics.report(650)
    }

    @Test
    fun readingStatsAndTagCachePreserveMetadataAndIsolation() = inMemory { db, tx ->
        val metrics = NativeDeviceMetrics()
        val site = SiteId.NHENTAI
        val sessions = ReadingSessionRepository(db.readingSessionDao(), transactionRunner = tx)
        sessions.record(site, "book", "Visible", ReadingSessionKind.COMIC, 100, 10, 2)
        sessions.record(site, "book", "", ReadingSessionKind.COMIC, 110, 20, 1)
        sessions.record(site, "book", "Other", ReadingSessionKind.NOVEL, 120, 40)
        assertEquals(30L, sessions.totalDurationMs(ReadingSessionKind.COMIC).first())
        assertEquals("Visible", sessions.topBooks(ReadingSessionKind.COMIC, since = 100).first().single().mediaTitle)
        assertEquals(3, sessions.dailyReading(0).first().sumOf { it.pagesRead })
        val cache = MediaTagCacheRepository(db.mediaTagCacheDao(), tx, isIncognito = { it == SiteId.HITOMI })
        val original = TagRef("two-words", "Original", "tag")
        cache.upsertBatch(mapOf((site to "book") to listOf(original), (SiteId.HITOMI to "book") to listOf(original)))
        cache.upsertTags(site, "book", listOf(TagRef("two_words", "Later", "TAG")))
        assertEquals(listOf(original), cache.observeAllTags().first().values.single())
        val before = RustParsers.operationCounts()
        val supplementary = TagRef("𠀀: two words", "补充平面", "tag")
        cache.upsertTags(site, "book", listOf(
            TagRef("作者２: two\u3000words", "中文前缀", "TAG"),
            TagRef("", "分组: two\u00a0words", "tag"),
            supplementary,
        ))
        assertEquals(listOf(original, supplementary), cache.getTags(site, "book"))
        if (before != null) {
            val after = requireNotNull(RustParsers.operationCounts()).getValue(74)
            assertTrue(after.first > (before[74]?.first ?: 0))
            assertEquals(before[74]?.second ?: 0, after.second)
            assertEquals(0, RustParsers.rejectedFrames()[74] ?: 0)
        }
        metrics.report(650)
    }
}
