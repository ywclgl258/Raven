package com.raven.app.core.database

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.raven.app.core.common.NativeBackupPreview
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.domain.BackupMerger
import com.raven.app.core.database.repository.BackupDaos
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.database.repository.BackupPartialRestoreException
import com.raven.app.core.database.repository.BackupPayloadWriter
import com.raven.app.core.database.repository.BackupRestoreJournalStore
import com.raven.app.core.database.repository.BackupSnapshotReader
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.database.repository.filterForExport
import com.raven.app.core.model.BlockedTerm
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.PlaybackPreferences
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.ReadingSession
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagTranslationEntry
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class NativeBackupRoundTripTest {
    @Test
    fun mergedDictionaryLargerThanOneFrameDoesNotStrandTheRestoreJournal() = runBlocking {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            connection.bootstrapSchema()
            val runner = RustConnectionTransactionRunner(connection)
            val dictionary = TagDictionaryRepository(transactionRunner = runner, runtimeDictionary = TagDictionary(emptyMap()))
            val repository = BackupDataRepository(
                BackupDaos(), SettingsDataStore(InMemoryPreferencesDataStore()), runner, tagDictionaryRepository = dictionary,
            )
            val intro = "x".repeat(1800)
            for (ns in listOf("a", "b")) {
                val entries = List(5_000) { TagTranslationEntry(ns, "tag$it", "词$it", intro) }
                repository.applyBackup(RavenBackupPayload(exportedAt = 1, customTagTranslations = entries))
                assertFalse(repository.recoverPendingSettings())
            }
            val entries = dictionary.observeCustomEntries().first()
            assertEquals(10_000, entries.size)
            assertEquals(10_000, entries.distinctBy { it.namespace to it.rawSlug }.size)
            assertEquals(entries, repository.exportPayload().customTagTranslations)
        }
    }

    @Test
    fun blankSeriesCannotExposeChaptersFromHiddenShelves() = runBlocking {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            connection.bootstrapSchema()
            val runner = RustConnectionTransactionRunner(connection)
            val observers = SupervisorJob()
            try {
                val settings = SettingsDataStore(InMemoryPreferencesDataStore())
                val access = PrivateLibraryAccess(settings, scope = CoroutineScope(coroutineContext + observers), transactionRunner = runner)
                val repository = BackupDataRepository(BackupDaos(), settings, runner, privateLibrary = access)
                val site = SiteId.NHENTAI
                val chapter = ReadingProgress(
                    site, "work:1", "url", "chapter", kind = MediaKind.SERIAL_COMIC, currentPage = 1,
                    totalPages = 5, updatedAt = 1L, seriesId = " \t\u3000",
                )
                val backup = RavenBackupPayload(
                    exportedAt = 1,
                    shelves = listOf(Shelf("private", "hidden", isHidden = true)),
                    shelfItems = listOf(ShelfItem("private", site, "work", "url", MediaKind.SERIAL_COMIC, "book")),
                    readingProgress = listOf(chapter),
                )
                val parentOnly = PrivateLibraryVisibility(emptySet(), setOf("private"), mapOf(site to setOf("work")))
                assertTrue(backup.filterForExport(parentOnly).readingProgress.isEmpty())
                repository.applyBackup(backup)
                assertEquals("work", connection.query("SELECT series_id FROM reading_progress").single().single())
                assertTrue(repository.exportPayload().readingProgress.isEmpty())
                connection.execute("UPDATE reading_progress SET series_id=?", listOf(chapter.seriesId))
                assertFalse(access.readPersistedPolicy().allowsMedia(site, chapter.mediaId))
                assertTrue(repository.exportPayload().readingProgress.isEmpty())
            } finally {
                observers.cancelAndJoin()
            }
        }
    }

    @Test
    fun replayOfCollidingPortableIdsKeepsTheLocalAndAssignedIds() = runBlocking {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            connection.bootstrapSchema()
            val runner = RustConnectionTransactionRunner(connection)
            val repository = BackupDataRepository(BackupDaos(), SettingsDataStore(InMemoryPreferencesDataStore()), runner)
            val site = SiteId.NHENTAI
            fun payload(media: String, stamp: Long) = RavenBackupPayload(
                exportedAt = 1,
                pageBookmarks = listOf(PageBookmark("x", site, media, "url", "book", page = 1, createdAt = stamp)),
                updateInbox = listOf(
                    UpdateInboxItem(
                        "x", InboxSourceKind.TAG_SUBSCRIPTION, "tag", "tag",
                        MediaItem(site, media, "url", MediaKind.COMIC, media), stamp,
                    ),
                ),
            )
            val local = payload("one", 10)
            val incoming = payload("two", 3)
            fun assertStable(first: RavenBackupPayload, replay: RavenBackupPayload) {
                assertEquals(2, first.pageBookmarks.size)
                assertEquals(2, first.updateInbox.size)
                assertEquals("x", first.pageBookmarks.first().id)
                assertEquals("x", first.updateInbox.first().id)
                assertEquals(first.pageBookmarks, replay.pageBookmarks)
                assertEquals(first.updateInbox, replay.updateInbox)
            }
            val expected = BackupMerger.merge(local, incoming, 1)
            assertStable(expected, BackupMerger.merge(expected, incoming, 1))
            repository.applyBackup(local)
            repository.applyBackup(incoming)
            val first = repository.exportPayload()
            repository.applyBackup(incoming)
            assertStable(first, repository.exportPayload())
        }
    }

    // These synthetic rows intentionally bypass dynamic URL policy. Compare the SQL
    // binding contract against the reference mapper with both sparse and complete JSON.
    private fun prepared(payload: RavenBackupPayload, defaults: Boolean): NativeBackupPreview {
        val json = Json { encodeDefaults = defaults }
        val wire = checkNotNull(RustParsers.cryptoRequest(761, {
            text("RVNBK01\u0000")
            bytes(ByteArray(16))
            bytes(ByteArray(12))
            int(10)
            text("fixture")
            text(json.encodeToString(RavenBackupPayload.serializer(), payload))
        }) { check(flag()); bytes() })
        return NativeBackupPreview.open({
            int(0)
            int(0)
            bytes(wire)
            int(10)
            text("fixture")
        }, { error("Invalid encrypted fixture $it") }) { _, _, pages ->
            val fields = json.encodeToJsonElement(RavenBackupPayload.serializer(), payload)
            (fields as kotlinx.serialization.json.JsonObject).filterValues { it is kotlinx.serialization.json.JsonArray }
                .keys.forEach { pages(it).count() }
        }.first
    }

    @Test
    fun encryptedPreviewMergesEveryPortableCollectionDirectly() = runBlocking {
        compareRestorePaths(true)
    }

    @Test
    fun sparsePreferencesKeepUnrelatedKeysAndLastValueAcrossPages() = runBlocking {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            connection.bootstrapSchema()
            val runner = RustConnectionTransactionRunner(connection)
            val daos = BackupDaos()
            val repository = BackupDataRepository(daos, SettingsDataStore(InMemoryPreferencesDataStore()), runner)
            val snapshots = BackupSnapshotReader(daos, runner)
            suspend fun snapshot() = runner { snapshots.readLocalSnapshot("test", 44L, emptyMap(), emptyMap()) }
            val keep = ReaderPreferences(SiteId.NHENTAI, "book")
            val before = snapshot().copy(readerPreferences = listOf(keep))
            repository.applyBackup(before)
            val last = ReaderPreferences(null, null, cropPercent = 15)
            val playback = PlaybackPreferences(null, seekStepSeconds = 30)
            val incoming = before.copy(
                readerPreferences = List(10_000) { ReaderPreferences(null, null) } + last,
                playbackPreferences = List(151) { PlaybackPreferences(null) } + playback,
            )
            prepared(incoming, defaults = false).use { repository.applyBackup(it) }
            val actual = snapshot()
            assertEquals(setOf(keep, last), actual.readerPreferences.toSet())
            assertEquals(listOf(playback), actual.playbackPreferences)
        }
    }

    @Test
    fun streamingMergeMatchesFullSnapshotAndReplaysWithoutDuplicatingRows() = runBlocking {
        compareRestorePaths(false)
    }

    private suspend fun compareRestorePaths(encrypted: Boolean) {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            connection.bootstrapSchema()
            val runner = RustConnectionTransactionRunner(connection)
            val daos = BackupDaos()
            val repository = BackupDataRepository(daos, SettingsDataStore(InMemoryPreferencesDataStore()), runner, clock = { 44L })
            val snapshots = BackupSnapshotReader(daos, runner)
            suspend fun snapshot() = runner { snapshots.readLocalSnapshot("test", 44L, emptyMap(), emptyMap()) }
            val site = SiteId.NHENTAI
            val item = MediaItem(site, "book", "url", MediaKind.COMIC, "书")
            val sample = snapshot().copy(
                watchProgress = listOf(WatchProgress(site, "video", "url", "片", positionMs = 100, durationMs = 200, updatedAt = 3)),
                readingProgress = listOf(ReadingProgress(site, "book", "url", "书", currentPage = 1, totalPages = 4, updatedAt = 2, seriesId = "series")),
                favorites = listOf(FavoriteItem(site, "book", FavoriteKind.COMIC, "书", "url", addedAt = 4)),
                shelves = listOf(Shelf("s", "片单", coverCompositeKey = item.compositeKey, modifiedAt = 1)),
                shelfItems = listOf(ShelfItem("s", site, "book", "url", MediaKind.COMIC, "书", coverUrl = "cover", pageCount = 4)),
                smartShelves = listOf(SmartShelf("auto", "智能", SmartShelfRule.UNFINISHED)),
                pageBookmarks = listOf(PageBookmark("page", site, "book", "url", "书", page = 2, note = "备注")),
                timeBookmarks = listOf(TimeBookmark("time", site, "video", "url", "片", positionMs = 100, label = "点")),
                imageFavorites = listOf(ImageFavorite("image", site, "book", "书", "page", "local", 1, 3)),
                tagSubscriptions = listOf(TagSubscription(site, "tag", "标签", "url", lastCheckedAt = 3)),
                seriesFollows = listOf(SeriesFollow(site, "series", "系列", "url", seenChapterIds = listOf("a"))),
                savedSearches = listOf(SavedSearch("search", "搜索", "q", siteIds = listOf(site))),
                updateInbox = listOf(UpdateInboxItem("entry", InboxSourceKind.SAVED_SEARCH, "search", "搜索", item, 1, true)),
                blockedTerms = listOf(BlockedTerm(site, "書  名", 4)),
                searchHistory = listOf(SearchHistoryEntry(site, " 词 ", searchedAt = 1)),
                playbackPreferences = listOf(PlaybackPreferences(site)),
                readerPreferences = listOf(ReaderPreferences(site, "book")),
                customTagTranslations = listOf(TagTranslationEntry(rawSlug = "tag", chineseName = "标签")),
                novelAnnotations = listOf(NovelAnnotation(id = 3, siteId = site, mediaId = "book", chapterId = "ch", note = "注释", createdAt = 2)),
                readingSessions = (1L..151L).map { ReadingSession(site, "book", "NOVEL", "书", it, 5000, 2) },
            )
            val incoming = sample.copy(
                watchProgress = listOf(sample.watchProgress.single().copy(positionMs = 200)),
                readingProgress = listOf(sample.readingProgress.single().copy(currentPage = 4, seriesId = null)),
                favorites = listOf(sample.favorites.single().copy(title = "新标题")),
                shelves = listOf(sample.shelves.single().copy(modifiedAt = 2)),
                shelfItems = listOf(sample.shelfItems.single().copy(completed = true, coverUrl = "", pageCount = null)),
                pageBookmarks = listOf(sample.pageBookmarks.single().copy(note = "", createdAt = 5)),
                timeBookmarks = listOf(sample.timeBookmarks.single().copy(groupName = "组", createdAt = 6)),
                tagSubscriptions = listOf(sample.tagSubscriptions.single().copy(lastCheckedAt = 7)),
                seriesFollows = listOf(sample.seriesFollows.single().copy(seenChapterIds = listOf("b"))),
                updateInbox = listOf(sample.updateInbox.single().copy(isRead = false, discoveredAt = 9)),
                customTagTranslations = listOf(TagTranslationEntry(rawSlug = "TAG", chineseName = "新标签", updatedAt = 12)),
                novelAnnotations = listOf(sample.novelAnnotations.single().copy(id = 8, note = "新注释", updatedAt = 10)),
                readingSessions = sample.readingSessions + ReadingSession(site, "book", "NOVEL", "书", 152, 5000, 2),
            )
            for ((index, payload) in listOf(sample, incoming, incoming).withIndex()) {
                val expected = BackupMerger.merge(snapshot(), payload, 44L)
                val summary = if (encrypted) {
                    prepared(payload, defaults = index == 1).use { repository.applyBackup(it, "test") }
                } else repository.applyBackup(payload, "test")
                assertEquals(BackupMerger.summarize(expected), summary)
                val actual = snapshot()
                assertEquals("watchProgress", expected.watchProgress, actual.watchProgress)
                assertEquals("readingProgress", expected.readingProgress, actual.readingProgress)
                assertEquals("favorites", expected.favorites, actual.favorites)
                assertEquals("shelves", expected.shelves, actual.shelves)
                assertEquals("shelfItems", expected.shelfItems, actual.shelfItems)
                assertEquals("smartShelves", expected.smartShelves, actual.smartShelves)
                assertEquals("pageBookmarks", expected.pageBookmarks, actual.pageBookmarks)
                assertEquals("timeBookmarks", expected.timeBookmarks, actual.timeBookmarks)
                assertEquals("imageFavorites", expected.imageFavorites, actual.imageFavorites)
                assertEquals("tagSubscriptions", expected.tagSubscriptions, actual.tagSubscriptions)
                assertEquals("seriesFollows", expected.seriesFollows, actual.seriesFollows)
                assertEquals("savedSearches", expected.savedSearches, actual.savedSearches)
                assertEquals("updateInbox", expected.updateInbox, actual.updateInbox)
                assertEquals("blockedTerms", expected.blockedTerms, actual.blockedTerms)
                assertEquals("searchHistory", expected.searchHistory, actual.searchHistory)
                assertEquals("customTagTranslations", expected.customTagTranslations, actual.customTagTranslations)
                assertEquals("novelAnnotations", expected.novelAnnotations, actual.novelAnnotations)
                assertEquals("readingSessions", expected.readingSessions, actual.readingSessions)
                assertEquals("playbackPreferences", expected.playbackPreferences, actual.playbackPreferences)
                assertEquals("readerPreferences", expected.readerPreferences, actual.readerPreferences)
            }
        }
    }

    @Test
    fun incompleteAndRejectedCollectionsCannotEscapeRollback() = runBlocking {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            connection.bootstrapSchema()
            val runner = RustConnectionTransactionRunner(connection)
            val row = arrayOf<Any?>("nhentai", "book", "title", "NOVEL", 30L, 40L, 2)
            fun write(total: Int, offset: Int) =
                connection.mergeBackupRows(Change.SaveSession, total, offset, listOf(row), 0, 0)
            assertTrue(runCatching { write(1, 0) }.isFailure)
            val failure = runCatching {
                runner.runWithoutFtsTriggers {
                    assertEquals(1, write(1, 0))
                    assertEquals(-1, write(2, 0))
                    write(2, 0)
                }
            }
            assertTrue(failure.exceptionOrNull() is IllegalStateException)
            assertEquals(0L, connection.query("SELECT COUNT(*) FROM reading_sessions").single().single())
            try {
                runner.runWithoutFtsTriggers {
                    assertEquals(-1, write(2, 0))
                    throw kotlinx.coroutines.CancellationException("cancelled restore")
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                assertEquals("cancelled restore", cancelled.message)
            }
            runner { assertEquals(1, write(1, 0)) }
        }
    }

    @Test
    fun failedNativeRestoreLocksPrivateRowsUntilSettingsReplayAndSurvivesRestart() = runBlocking {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            connection.bootstrapSchema()
            val runner = RustConnectionTransactionRunner(connection)
            val journal = BackupRestoreJournalStore(null, runner)
            val preferences = InMemoryPreferencesDataStore()
            var writable = false
            val settings = SettingsDataStore(object : DataStore<Preferences> by preferences {
                override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                    if (!writable) throw IOException("simulated settings failure")
                    return preferences.updateData(transform)
                }
            })
            val observers = SupervisorJob()
            val scope = CoroutineScope(coroutineContext + observers)
            fun access() = PrivateLibraryAccess(settings, scope = scope, transactionRunner = runner)
            fun repository(access: PrivateLibraryAccess) =
                BackupDataRepository(BackupDaos(), settings, runner, privateLibrary = access)
            try {
                val live = access()
                assertTrue(live.current().allowsSite(SiteId.NHENTAI))
                val incoming = RavenBackupPayload(
                    exportedAt = 2L,
                    settings = mapOf(SettingsDataStore.KEY_HIDDEN_SITE_IDS to """["nhentai"]"""),
                )
                try {
                    repository(live).applyBackup(incoming)
                    error("Expected the settings commit to fail")
                } catch (failure: BackupPartialRestoreException) {
                    assertTrue(failure.dataRestored)
                    assertFalse(failure.settingsCommitted)
                }
                val pending = checkNotNull(journal.pending())
                journal.clear("unrelated-id")
                assertEquals(pending, journal.pending())
                assertTrue(live.current().restoring)
                val cold = access()
                cold.unlock()
                assertTrue(cold.current().restoring)
                assertTrue(cold.readPersistedPolicy().restoring)
                assertFalse(cold.session.value.unlocked)
                writable = true
                val restarted = repository(cold)
                assertTrue(restarted.recoverPendingSettings())
                assertNull(journal.pending())
                assertFalse(restarted.recoverPendingSettings())
                for (access in listOf(live, cold)) {
                    val policy = withTimeout(5000) { access.observe().first { !it.restoring } }
                    assertFalse(policy.allowsSite(SiteId.NHENTAI))
                    assertTrue(policy.allowsSite(SiteId.IWARA))
                }
            } finally {
                observers.cancelAndJoin()
            }
        }
    }

    @Test
    fun nativeSnapshotsAndRestoresIncludeAllOptionalTablesWithoutDaos() = runBlocking {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { connection ->
            connection.bootstrapSchema()
            val runner = RustConnectionTransactionRunner(connection)
            val daos = BackupDaos()
            val writer = BackupPayloadWriter(daos, runner)
            val reader = BackupSnapshotReader(daos, runner)
            suspend fun snapshot() = runner { reader.readLocalSnapshot("test", 1L, emptyMap(), emptyMap()) }
            val site = SiteId.NHENTAI
            val empty = snapshot()
            val populated = empty.copy(
                seriesFollows = listOf(SeriesFollow(site, "series", "系列", "series", seenChapterIds = listOf("ch"))),
                customTagTranslations = listOf(TagTranslationEntry(rawSlug = "tag", chineseName = "标签")),
                novelAnnotations = listOf(NovelAnnotation(id = 3L, siteId = site, mediaId = "book", chapterId = "ch", note = "注释")),
                readingSessions = (1L..151L).map { ReadingSession(site, "book", "NOVEL", "书", it, 5000L, 2) },
            )
            suspend fun replace(payload: RavenBackupPayload) = runner {
                writer.writePayloadToDatabase(payload, emptyList())
            }
            replace(populated)
            val restored = snapshot()
            assertEquals(populated, restored.copy(readingSessions = restored.readingSessions.sortedBy { it.startedAt }))
            replace(empty)
            assertEquals(empty, snapshot())
        }
    }
}
