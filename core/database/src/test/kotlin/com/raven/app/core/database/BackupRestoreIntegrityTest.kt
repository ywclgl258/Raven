package com.raven.app.core.database

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.dao.PrivateLibraryDao
import com.raven.app.core.database.dao.PrivateLibraryIdentity
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.entity.BackupRestoreJournalEntity
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.repository.BackupDaos
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.database.repository.BackupPartialRestoreException
import com.raven.app.core.database.repository.filterForExport
import com.raven.app.core.database.repository.kotlinLockedExportRows
import com.raven.app.core.database.repository.nativeLockedExportRows
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.TagTranslationEntry
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.TagTranslationSource
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression suite for the backup-consistency findings:
 * - #2 local file covers must not leak into the portable export,
 * - #3 a restore that carries no image favorites must not clear local preview URIs,
 * - #4 a failed settings commit must be resumable instead of leaving restored data + old settings,
 * - #7 merged payloads stay inside the export caps,
 * - #10 restoring custom tag translations refreshes the in-memory dictionary.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BackupRestoreIntegrityTest {

    @Test
    fun lockedExportMatchesFallbackAcrossShelvesSearchesAndInbox() {
        val site = SiteId.of("visible")
        val hidden = SiteId.of("hidden")
        val policy = PrivateLibraryVisibility(
            hiddenSiteIds = setOf(hidden),
            hiddenShelfIds = setOf("protected"),
            hiddenMediaIds = mapOf(site to setOf("private", "secret-series")),
        )
        val book = ShelfItem("first", site, "book", "", MediaKind.COMIC, "Title")
        val first = Shelf("first", "A", coverCompositeKey = book.compositeKey)
        val smart = SmartShelf("smart", "Smart", SmartShelfRule.RECENT)
        val search = SavedSearch(
            "public", "Public", query = "x".repeat(2048), siteIds = listOf(site),
            baselinedSiteIds = listOf(site, hidden),
        )
        val long = search.copy(id = "long", query = search.query + "x")
        fun inbox(id: String, kind: InboxSourceKind, source: String, media: String = "book") =
            UpdateInboxItem(id, kind, source, "", MediaItem(site, media, "", MediaKind.COMIC, "Title"), 1L)

        val payload = RavenBackupPayload(
            exportedAt = 42L,
            settings = mapOf(
                "legacy_subscription_order_HIDDEN" to "TITLE",
                "legacy_subscription_order_visible" to "INTERLEAVED",
            ),
            shelves = listOf(
                first, first.copy(id = "second"), first.copy(id = "protected"),
                first.copy(id = "marked", isHidden = true), first.copy(id = "blank", coverCompositeKey = " "),
            ),
            shelfItems = listOf(
                book, book.copy(mediaId = "private"), book.copy(shelfId = "protected"),
                book.copy(shelfId = "marked"), book.copy(shelfId = "missing"),
            ),
            smartShelves = listOf(
                smart, smart.copy(id = "single", siteIdFilter = hidden),
                smart.copy(id = "multiple", filterSpec = SmartShelfFilterSpec(siteIds = listOf("visible", "hidden"))),
            ),
            savedSearches = listOf(
                search, long, long.copy(id = "blocked", siteIds = listOf(hidden)), search.copy(id = "blocked"),
            ),
            updateInbox = listOf(
                inbox("a", InboxSourceKind.SAVED_SEARCH, "public"),
                inbox("b", InboxSourceKind.SAVED_SEARCH, "blocked"),
                inbox("c", InboxSourceKind.SAVED_SEARCH, "long"),
                inbox("d", InboxSourceKind.TAG_SUBSCRIPTION, "hidden:tag"),
                inbox("e", InboxSourceKind.SERIES_FOLLOW, "visible:secret-series"),
                inbox("f", InboxSourceKind.TAG_SUBSCRIPTION, "visible:tag", "private"),
                inbox("g", InboxSourceKind.TAG_SUBSCRIPTION, "legacy"),
            ),
        )
        val fallback = payload.kotlinLockedExportRows(policy)
        assertEquals(fallback.takeIf { RustParsers.available }, payload.nativeLockedExportRows(policy))
        val exported = payload.filterForExport(policy)
        assertEquals(mapOf("legacy_subscription_order_visible" to "INTERLEAVED"), exported.settings)
        assertEquals(payload.settings, payload.filterForExport(null).settings)
        assertEquals(listOf(first, first.copy(id = "second", coverCompositeKey = null), payload.shelves.last()), exported.shelves)
        assertEquals(listOf(book), exported.shelfItems)
        assertEquals(listOf(smart), exported.smartShelves)
        assertEquals(listOf(search.copy(baselinedSiteIds = listOf(site))), exported.savedSearches)
        assertEquals(listOf("a", "c", "g"), exported.updateInbox.map { it.id })
        assertEquals(listOf(search, search.copy(id = "blocked")), payload.filterForExport(null).savedSearches)
    }

    private fun repo(
        db: FakeRavenDb,
        settingsStore: SettingsDataStore = SettingsDataStore(InMemoryPreferencesDataStore()),
        tagDictionaryRepository: com.raven.app.core.database.repository.TagDictionaryRepository? = null,
        transactionRunner: DatabaseTransactionRunner = db.transactionRunner,
        clock: () -> Long = { 42_000L },
        privateLibrary: PrivateLibraryAccess? = null,
    ): BackupDataRepository = BackupDataRepository(
        daos = BackupDaos(
            watchProgressDao = db.watchProgress,
            readingProgressDao = db.readingProgress,
            favoriteDao = db.favorites,
            shelfDao = db.shelves,
            shelfItemDao = db.shelfItems,
            smartShelfDao = db.smartShelves,
            pageBookmarkDao = db.pageBookmarks,
            timeBookmarkDao = db.timeBookmarks,
            imageFavoriteDao = db.imageFavorites,
            tagSubscriptionDao = db.tagSubscriptions,
            seriesFollowDao = db.seriesFollows,
            savedSearchDao = db.savedSearches,
            updateInboxDao = db.updateInbox,
            blockedTermDao = db.blockedTerms,
            searchHistoryDao = db.searchHistory,
            playbackPreferencesDao = db.playbackPreferences,
            readerPreferencesDao = db.readerPreferences,
            tagTranslationDao = db.tagTranslations,
        ),
        settingsDataStore = settingsStore,
        transactionRunner = transactionRunner,
        clock = clock,
        tagDictionaryRepository = tagDictionaryRepository,
        backupRestoreJournalDao = db.backupRestoreJournal,
        privateLibrary = privateLibrary,
    )

    @Test
    fun `locked export clears a hidden cover and preserves its source shelf`() = runTest {
        val db = FakeRavenDb()
        val settings = SettingsDataStore(InMemoryPreferencesDataStore())
        settings.sites.setSiteHidden(SiteId.NHENTAI, true)
        val dao = object : PrivateLibraryDao {
            override fun observeHiddenLibrary() = flowOf(emptyList<PrivateLibraryIdentity>())
            override suspend fun readHiddenLibrary() = emptyList<PrivateLibraryIdentity>()
        }
        val access = PrivateLibraryAccess(settings, dao, backgroundScope)
        val cover = ShelfItem("public", SiteId.NHENTAI, "7", "https://nhentai.net/g/7/", MediaKind.COMIC, "Book", addedAt = 1)
        db.shelves.upsert(Shelf(id = "public", name = "Public", coverCompositeKey = cover.compositeKey).toEntity())
        db.shelfItems.upsertAll(listOf(cover.toEntity()))
        val repository = repo(db, settingsStore = settings, privateLibrary = access)
        val locked = repository.exportPayload()
        assertNull(locked.shelves.single { it.id == "public" }.coverCompositeKey)
        assertTrue(locked.shelfItems.isEmpty())
        access.unlock()
        val unlocked = repository.exportPayload()
        assertEquals(cover.compositeKey, unlocked.shelves.single { it.id == "public" }.coverCompositeKey)
        assertEquals(cover.compositeKey, unlocked.shelfItems.single().compositeKey)
        for (payload in listOf(locked, unlocked)) {
            val destination = repo(FakeRavenDb())
            destination.applyBackup(payload)
            val restored = destination.exportPayload()
            assertEquals(
                payload.shelves.single { it.id == "public" }.coverCompositeKey,
                restored.shelves.single { it.id == "public" }.coverCompositeKey,
            )
            assertEquals(payload.shelfItems, restored.shelfItems)
        }
    }

    @Test
    fun `locked export uses committed hidden members even when the observer still reports public data`() = runTest {
        val db = FakeRavenDb()
        val settings = SettingsDataStore(InMemoryPreferencesDataStore())
        var hidden = emptyList<PrivateLibraryIdentity>()
        var readingSnapshot = false
        val runner = object : DatabaseTransactionRunner {
            override suspend fun <R> invoke(block: suspend () -> R): R = db.transactionRunner {
                readingSnapshot = true
                try {
                    block()
                } finally {
                    readingSnapshot = false
                }
            }
        }
        val access = PrivateLibraryAccess(settings, object : PrivateLibraryDao {
            override fun observeHiddenLibrary() = flowOf(emptyList<PrivateLibraryIdentity>())
            override suspend fun readHiddenLibrary(): List<PrivateLibraryIdentity> {
                assertTrue(readingSnapshot)
                return hidden
            }
        }, backgroundScope)
        access.current()

        val privateItem = ShelfItem(
            "public", SiteId.NHENTAI, "7", "https://nhentai.net/g/7/", MediaKind.COMIC, "Private work", addedAt = 1L,
        )
        val publicItem = privateItem.copy(mediaId = "8", title = "Public work")
        db.shelves.upsert(Shelf(id = "public", name = "Public", coverCompositeKey = privateItem.compositeKey).toEntity())
        db.shelves.upsert(Shelf(id = "hidden", name = "Private shelf", isHidden = true).toEntity())
        db.shelfItems.upsertAll(listOf(privateItem, publicItem, privateItem.copy(shelfId = "hidden")).map { it.toEntity() })
        db.pageBookmarks.upsert(PageBookmark("b", privateItem.siteId, privateItem.mediaId, privateItem.url, privateItem.title, page = 1).toEntity())
        hidden = listOf(PrivateLibraryIdentity(null, "hidden"), PrivateLibraryIdentity(privateItem.siteId.value, privateItem.mediaId))
        assertFalse(access.current().hasPrivateData)

        val repository = repo(db, settingsStore = settings, transactionRunner = runner, privateLibrary = access)
        val locked = repository.exportPayload()
        assertEquals(listOf("8"), locked.shelfItems.map { it.mediaId })
        assertNull(locked.shelves.single { it.id == "public" }.coverCompositeKey)
        assertFalse(locked.shelves.any { it.id == "hidden" })
        assertTrue(locked.pageBookmarks.isEmpty())
        assertNull(repository.exportPayloadForAutomaticSync("test"))
    }

    @Test
    fun `export rechecks the session after reading the snapshot and redacts nested site settings`() = runTest {
        val db = FakeRavenDb()
        val settings = SettingsDataStore(InMemoryPreferencesDataStore())
        settings.sites.setSiteHidden(SiteId.NHENTAI, true)
        val access = PrivateLibraryAccess(settings, object : PrivateLibraryDao {
            override fun observeHiddenLibrary() = flowOf(emptyList<PrivateLibraryIdentity>())
            override suspend fun readHiddenLibrary() = emptyList<PrivateLibraryIdentity>()
        }, backgroundScope)
        val runner = object : DatabaseTransactionRunner {
            override suspend fun <R> invoke(block: suspend () -> R): R = db.transactionRunner(block).also { access.lock() }
        }
        val search = SavedSearch(
            id = "public", name = "Public search", siteIds = listOf(SiteId.R34V),
            filters = AdvancedSearchFilters(siteLanguages = mapOf(SiteId.NHENTAI to ComicLanguage.ALL)),
        )
        db.savedSearches.upsert(search.toEntity())
        db.savedSearches.upsert(search.copy(id = "private", siteIds = listOf(SiteId.NHENTAI)).toEntity())
        access.current()
        access.unlock()

        val payload = repo(db, settingsStore = settings, transactionRunner = runner, privateLibrary = access).exportPayload()

        assertEquals("public", payload.savedSearches.single().id)
        assertTrue(payload.savedSearches.single().filters.siteLanguages.isEmpty())
        assertFalse(SettingsDataStore.KEY_HIDDEN_SITE_IDS in payload.settings)
    }

    @Test
    fun `library bulk clear preserves private rows on the same site until unlocked`() = runTest {
        val db = FakeRavenDb()
        val settings = SettingsDataStore(InMemoryPreferencesDataStore())
        val site = SiteId.NHENTAI
        val access = PrivateLibraryAccess(settings, object : PrivateLibraryDao {
            override fun observeHiddenLibrary() = flowOf(emptyList<PrivateLibraryIdentity>())
            override suspend fun readHiddenLibrary() = listOf(PrivateLibraryIdentity(site.value, "private"))
        }, backgroundScope)
        val favorites = com.raven.app.core.database.repository.FavoriteRepository(db.favorites, db.transactionRunner, privateLibrary = access)
        val history = com.raven.app.core.database.repository.HistoryRepository(
            db.watchProgress, db.readingProgress, db.transactionRunner, privateLibrary = access,
        )
        val bookmarks = com.raven.app.core.database.repository.BookmarkRepository(
            db.pageBookmarks, db.timeBookmarks, db.imageFavorites, db.transactionRunner, privateLibrary = access,
        )
        for ((sid, id) in listOf(site to "public", site to "private", SiteId.R34V to "elsewhere")) {
            favorites.add(FavoriteItem(sid, id, FavoriteKind.COMIC, id, "", addedAt = 1L))
            db.watchProgress.upsert(WatchProgress(sid, id, "", id, "", 1L, 2L, 3L).toEntity())
            db.readingProgress.upsert(ReadingProgress(sid, id, "", id, "", MediaKind.COMIC, 1, 2, 0, 3L).toEntity())
            db.imageFavorites.upsert(ImageFavorite(id, sid, id, id, "", "", 1).toEntity())
        }
        settings.sites.setSiteHidden(SiteId.R34V, true)
        favorites.clearBySite(site)
        history.clearVisibleHistory(site)
        history.clearVisibleHistory(null)
        bookmarks.clearImageFavorites()

        assertEquals(setOf("private", "elsewhere"), db.favorites.getAll().map { it.targetId }.toSet())
        assertEquals(setOf("private", "elsewhere"), db.watchProgress.getAll().map { it.mediaId }.toSet())
        assertEquals(setOf("private", "elsewhere"), db.readingProgress.getAll().map { it.mediaId }.toSet())
        assertEquals(setOf("private", "elsewhere"), db.imageFavorites.getAll().map { it.mediaId }.toSet())

        access.unlock()
        favorites.clearBySite(site)
        history.clearVisibleHistory(null)
        bookmarks.clearImageFavorites()
        assertEquals("elsewhere", db.favorites.getAll().single().targetId)
        assertTrue(db.watchProgress.getAll().isEmpty())
        assertTrue(db.readingProgress.getAll().isEmpty())
        assertTrue(db.imageFavorites.getAll().isEmpty())
    }

    @Test
    fun `a search query at the limit is saved and an oversized legacy query does not enter a backup`() = runTest {
        val db = FakeRavenDb()
        val history = com.raven.app.core.database.repository.SearchHistoryRepository(db.searchHistory, db.transactionRunner)
        val boundary = "a".repeat(2_048)
        val oversized = boundary + "b"
        assertTrue(history.recordSearch(SiteId.NHENTAI, " $boundary "))
        assertFalse(history.recordSearch(SiteId.NHENTAI, oversized))
        db.searchHistory.upsert(com.raven.app.core.database.entity.SearchHistoryEntity(
            SiteId.NHENTAI.value, oversized, com.raven.app.core.model.SearchScope.ALL, searchedAt = 2L,
        ))
        db.savedSearches.upsert(SavedSearch(
            id = "legacy", name = "Long query", query = oversized, siteIds = listOf(SiteId.NHENTAI),
        ).toEntity())

        val exported = repo(db).exportPayload()
        assertEquals(listOf(boundary), exported.searchHistory.map { it.query })
        assertTrue(exported.savedSearches.isEmpty())
        assertTrue(db.searchHistory.getAll().any { it.query == oversized })
        assertEquals(oversized, db.savedSearches.getAll().single().query)
    }

    @Test
    fun `local file cover survives in database but is scrubbed from the exported payload`() = runTest {
        val db = FakeRavenDb()
        val localHash = "b".repeat(64)
        val fileCover = "file:///storage/emulated/0/Raven/comics/$localHash/cover.jpg"
        db.pageBookmarks.upsert(
            PageBookmark(
                id = "pb-1",
                siteId = SiteId.LOCAL,
                mediaId = localHash,
                url = "ravenlocal://$localHash",
                title = "Local Book",
                coverUrl = fileCover,
                page = 3,
            ).toEntity(),
        )
        db.imageFavorites.upsert(
            ImageFavorite("if-1", SiteId.LOCAL, localHash, "Local Book", "ravenlocal://$localHash/2", fileCover, 2)
                .toEntity(),
        )

        val exported = repo(db).exportPayload()

        val exportedBookmark = exported.pageBookmarks.single()
        assertEquals("", exportedBookmark.coverUrl)
        assertTrue(exported.imageFavorites.single().imageUrl.isEmpty())
        // The row on disk still remembers the real preview path.
        assertEquals(fileCover, db.pageBookmarks.getAll().single().coverUrl)
        assertEquals(fileCover, db.imageFavorites.getAll().single().imageUrl)
    }

    @Test
    fun `restoring a backup without image favorites keeps existing local preview URIs`() = runTest {
        val db = FakeRavenDb()
        val localHash = "c".repeat(64)
        val fileImage = "file:///storage/emulated/0/Raven/comics/$localHash/page-2.jpg"
        db.imageFavorites.upsert(
            ImageFavorite("if-local", SiteId.LOCAL, localHash, "Local Book", "ravenlocal://$localHash/2", fileImage, 2)
                .toEntity(),
        )

        repo(db).applyBackup(RavenBackupPayload(exportedAt = 1L))

        val row = db.imageFavorites.getAll().single()
        assertEquals("if-local", row.id)
        assertEquals(fileImage, row.imageUrl)
        assertEquals(2, row.pageIndex)
    }

    @Test
    fun `direct restore rejects invalid hidden site lists before any transaction`() = runTest {
        val db = FakeRavenDb()
        val settings = SettingsDataStore(InMemoryPreferencesDataStore())
        val runner = object : DatabaseTransactionRunner {
            override suspend fun <R> invoke(block: suspend () -> R): R = error("Invalid backup entered a transaction")
        }
        val repository = repo(db, settingsStore = settings, transactionRunner = runner)
        for (bad in listOf("[nhentai]", """["nhentai",]""", "[null]", "[42]", "nhentai]")) {
            val incoming = RavenBackupPayload(
                exportedAt = 1L,
                settings = mapOf(SettingsDataStore.KEY_HIDDEN_SITE_IDS to bad),
                favorites = listOf(FavoriteItem(SiteId.NHENTAI, "id", FavoriteKind.COMIC, "Private", "", addedAt = 1L)),
            )
            val failure = runCatching { repository.applyBackup(incoming) }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
            assertFalse(failure?.message.orEmpty().contains(bad))
            assertNull(db.backupRestoreJournal.get())
            assertTrue(db.favorites.getAll().isEmpty())
        }

        val valid = repo(db, settingsStore = settings)
        for (raw in listOf(" NHENTAI, ,", """["iw\u0061ra"]""")) {
            valid.applyBackup(RavenBackupPayload(exportedAt = 1L, settings = mapOf(SettingsDataStore.KEY_HIDDEN_SITE_IDS to raw)))
        }
        assertEquals(setOf(SiteId.NHENTAI, SiteId.IWARA), settings.readPersistedSettings().hiddenSiteIds)
    }

    @Test
    fun `invalid legacy privacy journal stays pending without committing settings`() = runTest {
        val db = FakeRavenDb()
        val settings = SettingsDataStore(InMemoryPreferencesDataStore())
        val before = settings.readPersistedSettings()
        val journal = BackupRestoreJournalEntity(
            restoreId = "corrupt-list",
            createdAt = 1L,
            settingsJson = """{"hidden_site_ids":"[nhentai]","preferred_quality":"1080p"}""",
            siteLanguagesJson = "{}",
        )
        db.backupRestoreJournal.put(journal)
        val failure = runCatching { repo(db, settingsStore = settings).recoverPendingSettings() }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertEquals("备份中的站点列表格式无效，已暂停恢复以保护片库隐私", failure?.message)
        assertEquals(journal, db.backupRestoreJournal.get())
        assertEquals(before, settings.readPersistedSettings())
    }

    @Test
    fun `settings commit failure keeps a journal and a later recovery completes the restore`() = runTest {
        val db = FakeRavenDb()
        val inner = InMemoryPreferencesDataStore()
        var allowWrites = false
        val gatedStore = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = inner.data
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                if (!allowWrites) throw IOException("simulated preferences write failure")
                return inner.updateData(transform)
            }
        }
        val settingsStore = SettingsDataStore(gatedStore)
        val dao = object : PrivateLibraryDao {
            override fun observeHiddenLibrary() = flowOf(emptyList<PrivateLibraryIdentity>())
            override suspend fun readHiddenLibrary() = emptyList<PrivateLibraryIdentity>()
        }
        fun access() = PrivateLibraryAccess(settingsStore, dao, backgroundScope, restoreJournal = db.backupRestoreJournal)
        val liveAccess = access()
        val repo = repo(db, settingsStore = settingsStore, privateLibrary = liveAccess)

        val incoming = RavenBackupPayload(
            exportedAt = 5L,
            settings = mapOf(
                SettingsDataStore.KEY_PREFERRED_QUALITY to "1080p",
                SettingsDataStore.KEY_HIDDEN_SITE_IDS to "[\"nhentai\"]",
            ),
            siteLanguages = mapOf(SiteId.NHENTAI to com.raven.app.core.model.ComicLanguage.CHINESE),
        )
        val failure = runCatching { repo.applyBackup(incoming) }.exceptionOrNull()

        assertTrue(failure is BackupPartialRestoreException)
        assertTrue(db.backupRestoreJournal.rows.value != null)

        val coldAccess = access()
        assertTrue(liveAccess.current().restoring)
        assertFalse(coldAccess.snapshot()?.allowsSite(SiteId.NHENTAI) ?: true)
        assertTrue(coldAccess.current().restoring)

        allowWrites = true
        assertTrue(repo.recoverPendingSettings())
        assertNull(db.backupRestoreJournal.rows.value)
        runCurrent()
        for (access in listOf(liveAccess, coldAccess)) {
            val policy = access.current()
            assertFalse(policy.restoring)
            assertFalse(policy.allowsSite(SiteId.NHENTAI))
            assertTrue(policy.allowsSite(SiteId.IWARA))
        }
        assertEquals("1080p", settingsStore.currentSettings().preferredQuality)
        assertEquals(
            com.raven.app.core.model.ComicLanguage.CHINESE,
            settingsStore.currentSettings().languageFor(SiteId.NHENTAI),
        )
    }

    @Test
    fun `a failed Room transaction leaves no journal behind`() = runTest {
        val db = FakeRavenDb()
        val failingRunner = object : DatabaseTransactionRunner {
            override suspend fun <R> invoke(block: suspend () -> R): R =
                db.transactionRunner {
                    block()
                    throw IOException("simulated disk full")
                }
        }
        val repo = repo(db, transactionRunner = failingRunner)

        val result = runCatching { repo.applyBackup(RavenBackupPayload(exportedAt = 1L)) }

        assertTrue(result.isFailure)
        assertNull(db.backupRestoreJournal.rows.value)
        assertTrue(db.favorites.getAll().isEmpty())
    }

    @Test
    fun `restore of full shelves and shelf contents can be exported immediately`() = runTest {
        val db = FakeRavenDb()
        val shelfLimit = RavenBackupPayload.MAX_SHELVES
        val itemLimit = RavenBackupPayload.MAX_ITEMS_PER_SHELF
        val watchLater = Shelf(id = Shelf.WATCH_LATER_ID, name = "稍后看", isSystem = true, note = "Local note", createdAt = 1L)
        val localShelves = listOf(watchLater) + List(shelfLimit - 1) { i ->
            Shelf(id = "local-$i", name = "Local $i", createdAt = 1L, modifiedAt = i.toLong())
        }
        db.shelves.upsertAll(localShelves.map { it.toEntity() })
        val localItems = List(itemLimit) { i ->
            ShelfItem(watchLater.id, SiteId.R34V, "local-$i", "", MediaKind.VIDEO, "Local $i", position = 2 * i)
        }
        db.shelfItems.upsertAll(localItems.map { it.toEntity() })
        val incomingItems = List(itemLimit) { i ->
            ShelfItem(watchLater.id, SiteId.R34V, "incoming-$i", "", MediaKind.VIDEO, "Incoming $i", position = i)
        }
        val incomingWatchLater = watchLater.copy(coverCompositeKey = incomingItems.last().compositeKey, modifiedAt = 2L)
        val incoming = RavenBackupPayload(
            exportedAt = 3L,
            shelves = listOf(incomingWatchLater) + List(shelfLimit - 1) { i ->
                Shelf(id = "incoming-$i", name = "Incoming $i", createdAt = 1L, modifiedAt = i.toLong())
            },
            shelfItems = incomingItems,
        )

        val repository = repo(db)
        val summary = repository.applyBackup(incoming)
        assertEquals(shelfLimit, summary.shelvesCount)
        assertEquals(itemLimit, summary.shelfItemsCount)

        val exported = repository.exportPayload()
        assertEquals(localShelves.map { it.id }.toSet(), exported.shelves.map { it.id }.toSet())
        val exportedWatchLater = exported.shelves.single { it.id == watchLater.id }
        assertEquals(watchLater.note, exportedWatchLater.note)
        assertNull(exportedWatchLater.coverCompositeKey)
        assertEquals(localItems.mapIndexed { i, item -> item.copy(position = i) }, exported.shelfItems)
    }

    @Test
    fun `restore leaves local shelves and items intact when the system shelf cannot fit`() = runTest {
        val db = FakeRavenDb()
        val cover = ShelfItem("local-0", SiteId.R34V, "v1", "", MediaKind.VIDEO, "Local video", completed = true)
        db.shelves.upsertAll(List(RavenBackupPayload.MAX_SHELVES) { i ->
            Shelf(
                id = "local-$i", name = "Local $i",
                coverCompositeKey = cover.compositeKey.takeIf { i == 0 },
            ).toEntity()
        })
        db.shelfItems.upsert(cover.toEntity())
        val before = db.shelves.getAll()
        val incoming = RavenBackupPayload(
            exportedAt = 1L,
            shelves = listOf(Shelf(id = Shelf.WATCH_LATER_ID, name = "Backup watch later", isSystem = true)),
            shelfItems = listOf(cover.copy(shelfId = Shelf.WATCH_LATER_ID, mediaId = "incoming")),
        )

        val failure = runCatching { repo(db).applyBackup(incoming) }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException)
        assertTrue(failure?.message.orEmpty().contains("本地片单和“稍后看”总数超过备份上限"))
        assertEquals(before, db.shelves.getAll())
        assertEquals(listOf(cover.toEntity()), db.shelfItems.getAll())
        assertNull(db.backupRestoreJournal.rows.value)
    }

    @Test
    fun `restore of full seen chapter lists keeps the local chapter order and can be exported`() = runTest {
        val db = FakeRavenDb()
        val limit = RavenBackupPayload.MAX_INBOX_ITEMS
        val localSeen = List(limit) { "chapter-$it" }
        val incomingSeen = List(limit) { "chapter-${it + limit / 2}" }
        val local = SeriesFollow(SiteId.R34V, "series", "Series", "", seenChapterIds = localSeen)
        db.seriesFollows.upsert(local.toEntity())
        val incoming = RavenBackupPayload(
            exportedAt = 1L,
            seriesFollows = listOf(local.copy(seenChapterIds = incomingSeen, autoDownload = true)),
        )

        val repository = repo(db)
        repository.applyBackup(incoming)

        val restored = repository.exportPayload().seriesFollows.single()
        assertEquals(localSeen, restored.seenChapterIds)
        assertTrue(restored.autoDownload)
    }

    @Test
    fun `replay after cancelled dictionary hydration preserves later user settings`() = runTest {
        val db = FakeRavenDb()
        val settings = SettingsDataStore(InMemoryPreferencesDataStore())
        val dictionary = com.raven.app.core.common.TagDictionary(emptyMap())
        val translations = object : com.raven.app.core.database.dao.TagTranslationDao by db.tagTranslations {
            override suspend fun getBySource(source: TagTranslationSource): Nothing =
                throw CancellationException("cancelled during dictionary hydration")
        }
        val tags = com.raven.app.core.database.repository.TagDictionaryRepository(
            db.tagTranslations, db.transactionRunner, dictionary,
        )
        val cancellableTags = com.raven.app.core.database.repository.TagDictionaryRepository(
            translations, db.transactionRunner, dictionary,
        )
        val repository = repo(db, settingsStore = settings, tagDictionaryRepository = cancellableTags)
        val backup = RavenBackupPayload(
            exportedAt = 9L,
            settings = mapOf(SettingsDataStore.KEY_PREFERRED_QUALITY to "1080p"),
            customTagTranslations = listOf(TagTranslationEntry(rawSlug = "elf", chineseName = "精灵", updatedAt = 9L)),
        )

        assertTrue(runCatching { repository.applyBackup(backup) }.exceptionOrNull() is CancellationException)
        assertNotNull(db.backupRestoreJournal.rows.value)
        assertEquals("1080p", settings.currentSettings().preferredQuality)
        settings.playback.setPreferredQuality("720p")

        assertTrue(repo(db, settingsStore = settings, tagDictionaryRepository = tags).recoverPendingSettings())
        assertEquals("720p", settings.currentSettings().preferredQuality)
        assertEquals("精灵", dictionary.translate("elf"))
        assertNull(db.backupRestoreJournal.rows.value)
    }

    @Test
    fun `restoring custom translations rehydrates the in-memory tag dictionary`() = runTest {
        val db = FakeRavenDb()
        val runtimeDictionary = com.raven.app.core.common.TagDictionary(mapOf("anime" to "动漫"))
        val tagDictRepo = com.raven.app.core.database.repository.TagDictionaryRepository(
            tagTranslationDao = db.tagTranslations,
            transactionRunner = db.transactionRunner,
            runtimeDictionary = runtimeDictionary,
            clock = { 1_000L },
        )

        val repo = repo(db, tagDictionaryRepository = tagDictRepo)
        repo.applyBackup(
            RavenBackupPayload(
                exportedAt = 9L,
                customTagTranslations = listOf(
                    TagTranslationEntry(rawSlug = "elf", chineseName = "尖耳精灵", updatedAt = 9L),
                ),
            ),
        )

        assertEquals("尖耳精灵", runtimeDictionary.translate("elf"))
    }

    @Test
    fun `two independent time bookmarks sharing one timestamp both survive a restore`() = runTest {
        val db = FakeRavenDb()
        val site = SiteId.R34V
        db.timeBookmarks.upsertAll(
            listOf(
                TimeBookmark("tb-a", site, "v1", "https://rule34video.com/v1", "V1", positionMs = 30_000, label = "A", createdAt = 10L),
                TimeBookmark("tb-b", site, "v1", "https://rule34video.com/v1", "V1", positionMs = 30_000, label = "B", createdAt = 10L),
            ).map { it.toEntity() },
        )

        repo(db).applyBackup(RavenBackupPayload(exportedAt = 1L))

        val merged = db.timeBookmarks.getAll()
        assertEquals(2, merged.size)
        assertEquals(setOf("tb-a", "tb-b"), merged.map { it.id }.toSet())
        assertEquals(setOf("A", "B"), merged.map { it.label }.toSet())
    }

    @Test
    fun `over long custom translations are clamped at write time so the next export still validates`() = runTest {
        val db = FakeRavenDb()
        val tagRepo = com.raven.app.core.database.repository.TagDictionaryRepository(
            tagTranslationDao = db.tagTranslations,
            transactionRunner = db.transactionRunner,
            clock = { 1_000L },
        )

        val tooLong = "长".repeat(RavenBackupPayload.MAX_TAG_CHINESE_NAME_LENGTH + 1)
        assertTrue(tagRepo.upsertCustomEntry("huge", tooLong))

        val stored = tagRepo.getCustomEntries().single()
        assertEquals(RavenBackupPayload.MAX_TAG_CHINESE_NAME_LENGTH, stored.chineseName.length)

        val exported = repo(db, tagDictionaryRepository = tagRepo).exportPayload()
        val entry = exported.customTagTranslations.single()
        assertEquals(RavenBackupPayload.MAX_TAG_CHINESE_NAME_LENGTH, entry.chineseName.length)
    }

    @Test
    fun `legacy subscription order and auto download survive the settings commit path`() = runTest {
        val db = FakeRavenDb()
        val settingsStore = SettingsDataStore(InMemoryPreferencesDataStore())
        val repo = repo(db, settingsStore = settingsStore)

        repo.applyBackup(
            RavenBackupPayload(
                exportedAt = 1L,
                settings = mapOf(
                    "legacy_subscription_order_r34v" to "INTERLEAVED",
                    "auto_download" to "true",
                    SettingsDataStore.KEY_PREFERRED_QUALITY to "720p",
                ),
            ),
        )

        val exportedSettings = settingsStore.exportPortableSettings()
        assertEquals("INTERLEAVED", exportedSettings["legacy_subscription_order_r34v"])
        assertEquals("true", exportedSettings["auto_download"])
        assertEquals("720p", exportedSettings[SettingsDataStore.KEY_PREFERRED_QUALITY])
    }

    @Test
    fun `merger per-site caps match the validator caps so restores stay re-exportable`() {
        // The merger holds private copies of the per-site caps (favorites / subscriptions /
        // blocked terms) because core:database must not depend on core:security. This asserts
        // they still equal the values the validator enforces.
        assertEquals(
            RavenBackupPayload.MAX_FAVORITES_PER_SITE,
            com.raven.app.core.database.domain.BackupMerger.MAX_FAVORITES_PER_SITE,
        )
        assertEquals(
            RavenBackupPayload.MAX_SUBSCRIPTIONS_PER_SITE,
            com.raven.app.core.database.domain.BackupMerger.MAX_SUBSCRIPTIONS_PER_SITE,
        )
        assertEquals(
            RavenBackupPayload.MAX_BLOCKED_PER_SITE,
            com.raven.app.core.database.domain.BackupMerger.MAX_BLOCKED_PER_SITE,
        )
    }

    @Test
    fun `per-site caps bound a merged union and never drop pre-existing local rows`() {
        val site = SiteId.R34V
        // Baggage way above the subscription cap on both sides.
        val localSubs = (0 until 4_000).map { i ->
            com.raven.app.core.model.TagSubscription(site, "local-tag-$i", "L$i", "", sortOrder = i, createdAt = i.toLong())
        }
        val incomingSubs = (0 until 4_000).map { i ->
            com.raven.app.core.model.TagSubscription(site, "backup-tag-$i", "B$i", "", sortOrder = i, createdAt = i.toLong())
        }
        val merged = com.raven.app.core.database.domain.BackupMerger.merge(
            local = RavenBackupPayload(exportedAt = 1L, tagSubscriptions = localSubs),
            incoming = RavenBackupPayload(exportedAt = 2L, tagSubscriptions = incomingSubs),
            now = 3L,
        )

        assertEquals(RavenBackupPayload.MAX_SUBSCRIPTIONS_PER_SITE, merged.tagSubscriptions.size)
        // Local subscriptions survive; the overflow comes out of the incoming set.
        assertTrue(merged.tagSubscriptions.any { it.slug == "local-tag-0" })
        assertTrue(merged.tagSubscriptions.none { it.slug == "backup-tag-3999" })

        val blocked = com.raven.app.core.database.domain.BackupMerger.merge(
            local = RavenBackupPayload(
                exportedAt = 1L,
                blockedTerms = (0 until 12_000).map {
                    com.raven.app.core.model.BlockedTerm(site, "local-$it", createdAt = it.toLong())
                },
            ),
            incoming = RavenBackupPayload(
                exportedAt = 2L,
                blockedTerms = (0 until 12_000).map {
                    com.raven.app.core.model.BlockedTerm(site, "backup-$it", createdAt = it.toLong())
                },
            ),
            now = 3L,
        )
        assertEquals(RavenBackupPayload.MAX_BLOCKED_PER_SITE, blocked.blockedTerms.size)
    }
}
