package com.raven.app

import android.database.sqlite.SQLiteConstraintException
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.NativeScheduling
import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.database.NativeSqliteConnection
import com.raven.app.core.database.RavenDatabase
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.repository.BackupDaos
import com.raven.app.core.database.repository.BackupDataRepository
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
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.ReadingSession
import com.raven.app.core.model.ReadingSessionKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.security.BackupCodec
import com.raven.app.core.security.BackupValidator
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

internal class IsolatedTestPreferences : DataStore<Preferences> {
    override val data = MutableStateFlow(emptyPreferences())
    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
        transform(data.value).also { data.value = it }
}

/** Use the host process' actual native library, while keeping all fixture rows off disk. */
@RunWith(AndroidJUnit4::class)
class RustDeviceContractTest {
    private fun isolatedSettings() = SettingsDataStore(IsolatedTestPreferences())

    @Test
    fun encryptedRestoreComparison() = runBlocking {
        RustParsers.loadOrThrow()
        val registry = SiteRegistry(listOf(BrowseFixture()))
        val codec = BackupCodec(validator = BackupValidator(registry), siteRegistry = registry)
        val sessions = (1L..6001L).map {
            ReadingSession(BrowseFixture.SITE_ID, "volume", "COMIC", "合成记录 $it", it, 2000, 1)
        }
        val payload = RavenBackupPayload(exportedAt = 1_730_000_000_000L, readingSessions = sessions)
        val password = java.util.UUID.randomUUID().toString().toCharArray()
        fun allocated() = checkNotNull(Debug.getRuntimeStat("art.gc.bytes-allocated")).toLong()
        try {
            val wire = codec.encode(payload, password)
            try {
                suspend fun measure(native: Boolean): Pair<Long, Long> =
                    NativeSqliteConnection.openInMemory().use { db ->
                        db.bootstrapSchema()
                        val repo = BackupDataRepository(BackupDaos(), isolatedSettings(), RustConnectionTransactionRunner(db))
                        val before = allocated()
                        val start = SystemClock.elapsedRealtimeNanos()
                        codec.prepareImport(wire, password, native).use { preview ->
                            if (native) repo.applyBackup(checkNotNull(preview.source))
                            else repo.applyBackup(preview.payload)
                        }
                        val elapsed = (SystemClock.elapsedRealtimeNanos() - start) / 1000L
                        val bytes = allocated() - before
                        assertEquals(sessions.asReversed(), repo.exportPayload().readingSessions)
                        elapsed to bytes
                    }
                repeat(7) { round ->
                    val first = measure(round % 2 == 1)
                    val second = measure(round % 2 == 0)
                    val (eager, paged) = if (round % 2 == 0) first to second else second to first
                    val line = listOf("backup", round, wire.size, eager.first, paged.first, eager.second, paged.second).joinToString("|")
                    InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("ravenPipeline", line) })
                }
            } finally {
                wire.fill(0)
            }
        } finally {
            password.fill('\u0000')
        }
    }

    @Test
    fun authenticatedBackupMergesMultipleBatchesIntoAnIsolatedLibrary() = runBlocking {
        RustParsers.loadOrThrow()
        val registry = SiteRegistry(listOf(BrowseFixture()))
        val codec = BackupCodec(validator = BackupValidator(registry), siteRegistry = registry)
        val backup = RavenBackupPayload(
            exportedAt = 1_730_000_000_000L,
            appVersion = "test",
            readingSessions = (1L..601L).map {
                ReadingSession(BrowseFixture.SITE_ID, "book", "COMIC", "书", it, 1000, 1)
            },
        )
        val password = java.util.UUID.randomUUID().toString().toCharArray()
        val pageSizes = mutableListOf<Int>()
        val preview = try {
            val encrypted = codec.encode(backup, password)
            try {
                assertEquals(backup, codec.decode(encrypted, password).payload)
                codec.prepareImport(encrypted, password, native = true, onPage = { name, page ->
                    if (name == "readingSessions") pageSizes += page.readingSessions.size
                })
            } finally {
                encrypted.fill(0)
            }
        } finally {
            password.fill('\u0000')
        }
        preview.use {
            assertEquals(listOf(150, 150, 150, 150, 1), pageSizes)
            val source = checkNotNull(it.source)
            assertTrue(source.metadata.readingSessions.isEmpty())
            NativeSqliteConnection.openInMemory().use { connection ->
                connection.bootstrapSchema()
                val settings = isolatedSettings()
                val repo = BackupDataRepository(BackupDaos(), settings, RustConnectionTransactionRunner(connection))
                val before = RustParsers.operationCounts()
                repeat(2) {
                    repo.applyBackup(source)
                    assertFalse(repo.recoverPendingSettings())
                    assertEquals(backup.readingSessions.reversed(), repo.exportPayload().readingSessions)
                }
                if (before != null) {
                    val after = checkNotNull(RustParsers.operationCounts())
                    assertEquals(before[777], after[777])
                    assertEquals(2, after.getValue(778).first - before.getValue(778).first)
                }
            }
        }
    }

    @Test
    fun nativeFileRunPublishesVerifiedPrefixAndRejectsLateCompletion() = runBlocking {
        RustParsers.loadOrThrow()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val folder = File(context.cacheDir, "file-run-" + java.util.UUID.randomUUID())
        assertTrue(folder.mkdir())
        val part = File(folder, "chapter")
        try {
            NativeSqliteConnection.openInMemory().use { connection ->
                connection.bootstrapSchema()
                val downloads = DownloadStateRepository(transactionRunner = RustConnectionTransactionRunner(connection))
                val id = "fixture"
                val item = DownloadItem(
                    id, SiteId.LINOVELIB, "volume", "", "Novel",
                    kind = DownloadKind.NOVEL, status = DownloadStatus.QUEUED, createdAt = 1L,
                )
                downloads.upsert(item)
                fun start() = NativeScheduling.startFile(id, "NOVEL", 1L, folder.absolutePath, "PRIVATE", 1, 4L)
                val units = listOf(NativeScheduling.FileUnit(part.name, 4L))
                val run = start()
                try {
                    assertEquals(0, NativeScheduling.probeFile(run, true, units).done)
                    assertTrue(downloads.saveFileStep(run, 2L))
                    assertEquals(DownloadStatus.DOWNLOADING, downloads.getById(id)?.status)
                    part.writeText("test")
                    assertEquals(1, NativeScheduling.probeFile(run, true, emptyList()).done)
                    downloads.updateStatus(id, DownloadStatus.PAUSED)
                    assertFalse(downloads.saveFileStep(run, 3L))
                    assertNull(downloads.getById(id)?.localPath)
                } finally {
                    assertTrue(NativeScheduling.closeFile(run))
                }
                downloads.updateStatus(id, DownloadStatus.QUEUED)
                val replay = start()
                try {
                    assertEquals(1, NativeScheduling.probeFile(replay, true, units).done)
                    assertTrue(downloads.saveFileStep(replay, 4L))
                    val row = checkNotNull(downloads.getById(id))
                    assertEquals(DownloadStatus.COMPLETED, row.status)
                    assertEquals(4L, row.downloadedBytes)
                    assertEquals(folder.absolutePath, row.localPath)
                } finally {
                    assertTrue(NativeScheduling.closeFile(replay))
                }
            }
        } finally {
            if (part.exists()) assertTrue(part.delete())
            assertTrue(folder.delete())
        }
    }

    @Test
    fun verifiedFileCompletionIsConditionalAndAtomicOnNativeSqlite() = runBlocking {
        RustParsers.loadOrThrow()
        NativeSqliteConnection.openInMemory().use { connection ->
            connection.bootstrapSchema()
            val runner = RustConnectionTransactionRunner(connection)
            val downloads = DownloadStateRepository(transactionRunner = runner)
            val id = "fixture"
            downloads.upsert(DownloadItem(
                id, SiteId.LINOVELIB, "book", "", "Book",
                kind = DownloadKind.NOVEL, status = DownloadStatus.PAUSED, pinnedKeep = true,
            ))
            suspend fun finish() = downloads.completeFile(id, StorageLocation.PRIVATE, "/offline", 3, 900, null)
            assertFalse(finish())
            assertNull(downloads.getById(id)?.localPath)
            downloads.updateStatus(id, DownloadStatus.DOWNLOADING)
            assertTrue(finish())
            assertFalse(finish())
            val completed = checkNotNull(downloads.getById(id))
            assertEquals(DownloadStatus.COMPLETED, completed.status)
            assertEquals(3, completed.completedUnits)
            assertEquals(900L, completed.downloadedBytes)
            assertNull(completed.totalBytes)
            assertTrue(completed.pinnedKeep)
            assertEquals("/offline", completed.localPath)
        }
    }

    @Test
    fun generatedSchedulingRejectsExpiredRoutesAndReleasesTickets() {
        RustParsers.loadOrThrow()
        val epochs = NativeScheduling.Epochs(1L, 2L, 3L)
        val window = NativeScheduling.begin(epochs, 0, null, 1)
        try {
            assertEquals(1, window.requested)
            assertTrue(NativeScheduling.cursorProgress(window.handle, epochs, 1, "a", "b", false))
            val next = NativeScheduling.advance(window.handle, epochs, 1, 7, more = true, filtered = true)
            assertEquals(NativeScheduling.Decision.Continue(7), next)
            assertFalse(NativeScheduling.cursorProgress(window.handle, epochs, 7, "b", "a", false))
            val result = NativeScheduling.advance(window.handle, epochs.copy(route = 4L), 7, null, false, false)
            assertEquals(NativeScheduling.Decision.Stale, result)
        } finally {
            assertTrue(NativeScheduling.close(window.handle))
        }
        val feed = NativeScheduling.begin(epochs, 0, null, 2)
        try {
            val next = NativeScheduling.acceptPage(feed.handle, epochs, 1, 7, true, true, "a", "b", false)
            assertEquals(NativeScheduling.PageResult(true, true, true, 7), next)
            val duplicate = NativeScheduling.acceptPage(feed.handle, epochs, 1, 9, true, true, "b", "a", false)
            assertFalse(duplicate.accepted)
            val cycle = NativeScheduling.acceptPage(feed.handle, epochs, 7, 9, true, true, "b", "a", false)
            assertEquals(NativeScheduling.PageResult(true, false, false, 7), cycle)
        } finally {
            assertTrue(NativeScheduling.close(feed.handle))
        }
        val scoped = NativeScheduling.beginScoped(epochs, 0, 1, 3, "起点")
        try {
            val step = NativeScheduling.acceptScoped(scoped.handle, epochs, 1, scoped.ticket, 1, true, true, "下页", false)
            assertTrue(step.continuing)
            assertEquals("下页", step.cursor)
            assertFalse(NativeScheduling.acceptScoped(
                scoped.handle, epochs, 1, scoped.ticket, 1, true, true, "重复", false,
            ).accepted)
            assertFalse(NativeScheduling.acceptScoped(
                scoped.handle, epochs.copy(route = epochs.route + 1), 1, step.ticket, 2, true, true, "过时", true,
            ).accepted)
        } finally {
            assertTrue(NativeScheduling.close(scoped.handle))
        }
        val file = NativeScheduling.acquireFile(version = 1)
        try {
            assertTrue(file.admitted)
            assertTrue(NativeScheduling.fileReady(file.ticket))
        } finally {
            assertTrue(NativeScheduling.releaseFile(file.ticket))
        }
        val link = "https://example.org/path"
        val shared = ("测".repeat(524_278) + " $link ").repeat(2)
        assertEquals(listOf(link), UrlSanitizer.extractUrlsFromText(shared, shared.length))
    }

    private fun inMemory(block: suspend (RavenDatabase, TestRoomTransactionRunner) -> Unit) = runBlocking {
        if (BuildConfig.RUST_PLUGINS) {
            withTimeout(15_000) { while (!RustParsers.available) delay(50) }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val room = Room.inMemoryDatabaseBuilder(context, RavenDatabase::class.java).build()
        try {
            withTimeout(20_000) { block(room, TestRoomTransactionRunner(room)) }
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
