package com.raven.app.core.database

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.dao.RoomLibraryFtsDao
import com.raven.app.core.database.dao.nativeSearch
import com.raven.app.core.database.entity.FavoriteFolderEntity
import com.raven.app.core.database.entity.FavoriteFolderItemEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.ImageFavoriteLimitReachedException
import com.raven.app.core.database.repository.ReadingSessionRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.gallerySnapshot
import com.raven.app.core.database.repository.recordSavedSearchResults
import com.raven.app.core.database.repository.restoreFavorites
import com.raven.app.core.database.repository.saveSavedSearch
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingSessionKind
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PersonalDataRetentionRoomTest {
    @Before
    fun ensureRustLoaded() {
        RustParsers.loadOrThrow()
    }
    @Test
    fun savedSearchMergeCommitsOnlyLiveSiteBaselinesAndNewInboxKeys() = withDatabase { room ->
        val strict = InstrumentationRegistry.getArguments().getString("ravenStrictNative").toBoolean()
        if (strict) check(RustParsers.load()) { "Expected the ARM64 database test library" }
        val before = if (strict) RustParsers.operationCounts()?.get(513) else null
        val runner = TestRoomTransactionRunner(room)
        val repo = SubscriptionRepository(
            room.tagSubscriptionDao(), room.savedSearchDao(), room.updateInboxDao(), runner,
            inboxDismissedDao = room.inboxDismissedDao(),
        )
        val sites = listOf(SiteId.NHENTAI, SiteId.HITOMI, SiteId.JMCOMIC)
        val original = SavedSearch("search", "old label", siteIds = sites)
        val live = repo.saveSavedSearch(original.copy(name = "current label", siteIds = sites.take(2)))
        val items = sites.map { MediaItem(it, "same:chapter", "", MediaKind.COMIC, it.value) }
        assertEquals(0 to true, repo.recordSavedSearchResults(original, setOf(sites[0]), emptyList(), 10))
        val batch = items + items.first().copy(title = "duplicate")
        assertEquals(1 to true, repo.recordSavedSearchResults(original, sites.toSet(), batch, 20))
        val inbox = repo.observeInbox().first()
        assertEquals(items.take(2), inbox.map { it.item })
        assertEquals(listOf(false, true), inbox.map { it.isRead })
        assertTrue(inbox.all { it.sourceLabel == live.name })
        repo.dismissInboxItem(inbox.first())
        assertEquals(0 to false, repo.recordSavedSearchResults(original, sites.toSet(), batch, 15))
        assertEquals(listOf(items[1]), repo.observeInbox().first().map { it.item })
        val saved = checkNotNull(room.savedSearchDao().getById(live.id))
        assertEquals(live.siteIds.map { it.value }, saved.baselinedSiteIds)
        assertEquals(20L, saved.lastCheckedAt)
        if (strict) {
            val after = checkNotNull(RustParsers.operationCounts()?.get(513))
            assertEquals(3, after.first - (before?.first ?: 0))
            assertEquals(before?.second ?: 0, after.second)
            assertEquals(0, RustParsers.rejectedFrames()[513] ?: 0)
        }
    }

    @Test
    fun pruningOlderAnchorsLeavesOtherSitesAndTheDefaultScope() = withDatabase { room ->
        val repo = BrowsePositionRepository(room.browsePositionDao(), TestRoomTransactionRunner(room), maxPositions = 1)
        val oldest = BrowsePosition("home:nhentai:ENGLISH", SiteId.NHENTAI, "42", 2, updatedAt = 3)
        val otherSite = oldest.copy(positionKey = "home:hitomi:ENGLISH", siteId = SiteId.HITOMI, updatedAt = 1)
        val default = oldest.copy(positionKey = "default:resume", siteId = null, updatedAt = 2)
        val newest = oldest.copy(positionKey = "home:nhentai:CHINESE", updatedAt = 4)
        repo.save(otherSite)
        repo.save(default)
        repo.save(oldest)
        repo.save(newest)

        assertNull(repo.get(oldest.positionKey))
        assertEquals(listOf(newest, default, otherSite), repo.observeAll().first())
    }

    @Test
    fun onlyOneWriterCanFillTheLastFavoriteSlot() = withDatabase { room ->
        val repo = BookmarkRepository(
            room.pageBookmarkDao(), room.timeBookmarkDao(), room.imageFavoriteDao(), TestRoomTransactionRunner(room),
            maxImageFavorites = 2,
        )
        val existing = ImageFavorite("existing", SiteId.NHENTAI, "42", "Gallery", "", "", pageIndex = 1, addedAt = 1)
        repo.saveImageFavorite(existing)
        val candidates = listOf(
            existing.copy(siteId = SiteId.HITOMI, addedAt = 2),
            existing.copy(siteId = SiteId.JMCOMIC, addedAt = 3),
        )

        withTimeout(5_000) {
            val results = candidates.map { candidate ->
                async { runCatching { repo.toggleImageFavorite(candidate) } }
            }.awaitAll()
            assertEquals(1, results.count { it.getOrNull() == true })
            assertEquals(listOf(2), results.mapNotNull { (it.exceptionOrNull() as? ImageFavoriteLimitReachedException)?.limit })

            val favorites = repo.observeImageFavorites().first()
            val winner = candidates[results.indexOfFirst { it.getOrNull() == true }]
            assertEquals(2, favorites.size)
            assertTrue(existing in favorites)
            assertEquals(winner.siteId, favorites.single { it.id != existing.id }.siteId)
        }
    }

    @Test
    fun restoringFavoritesKeepsLocalFolderMemberships() = withDatabase { room ->
        val favorite = FavoriteItem(SiteId.NHENTAI, "m", FavoriteKind.COMIC, "title", "", addedAt = 1)
        val folders = room.favoriteFolderDao()
        val dao = room.favoriteDao()
        dao.restoreFavorites(listOf(favorite))
        val members = listOf("a", "b").map { id ->
            folders.upsertFolder(FavoriteFolderEntity(id, id, 0, 1L, 1L))
            FavoriteFolderItemEntity(id, favorite.siteId.value, favorite.kind, favorite.targetId, 1L)
        }
        folders.insertMemberships(members)
        folders.upsertFolder(FavoriteFolderEntity("empty", "empty", 2, 1L, 1L))
        repeat(2) {
            TestRoomTransactionRunner(room).runWithoutFtsTriggers { dao.restoreFavorites(listOf(favorite.copy(title = "updated"))) }
        }
        assertEquals(setOf("a", "b", "empty"), folders.getFolders().map { it.id }.toSet())
        assertEquals(members.toSet(), folders.observeAllMemberships().first().toSet())
        assertEquals("updated", dao.getAll().single().title)
    }

    @Test
    fun restoreNotifiesTheRoomObserverAndDoesNotRewriteUnchangedFavorites() = withDatabase { room ->
        val strict = InstrumentationRegistry.getArguments().getString("ravenStrictNative").toBoolean()
        if (strict) check(RustParsers.load()) { "Expected the ARM64 database test library" }
        val before = if (strict) checkNotNull(RustParsers.operationCounts()) else emptyMap()
        val runner = TestRoomTransactionRunner(room)
        val dao = room.favoriteDao()
        val rows = List(149) { i ->
            FavoriteItem(SiteId.NHENTAI, "m$i", FavoriteKind.COMIC, "title", "", addedAt = i.toLong())
        }
        suspend fun restore() = runner.runWithoutFtsTriggers {
            dao.restoreFavorites(rows, runner, dao.getAll().map { it.toDomain() })
        }
        withTimeout(10_000) {
            coroutineScope {
                val observing = CompletableDeferred<Unit>()
                val latest = async {
                    dao.observeAll().first { snapshot ->
                        if (snapshot.isEmpty()) observing.complete(Unit)
                        snapshot.size == rows.size
                    }
                }
                observing.await()
                restore()
                assertEquals(rows.toSet(), latest.await().map { it.toDomain() }.toSet())
            }
        }
        restore()
        if (strict) {
            val after = checkNotNull(RustParsers.operationCounts())
            fun calls(id: Int): Int {
                val (count, missing) = after[id] ?: (0 to 0)
                assertEquals(0, missing)
                return count - (before[id]?.first ?: 0)
            }
            assertEquals(2, calls(509))
            assertEquals(2, (after[821]?.first ?: 0) - (before[821]?.first ?: 0))
            assertEquals(before[821]?.second ?: 0, after[821]?.second ?: 0)
            assertEquals(0, RustParsers.rejectedFrames()[509] ?: 0)
            assertEquals(1, calls(1000 + Change.RestoreFavorite.operation))
            assertEquals(0, calls(1000 + Change.SaveFavorite.operation))
        }
    }

    @Test
    fun sqliteConstraintFromNestedWorkKeepsItsIdentityAndRollsBackBulkDdl() = withDatabase { room ->
        val strict = InstrumentationRegistry.getArguments().getString("ravenStrictNative").toBoolean()
        if (strict) check(RustParsers.load()) { "Expected the ARM64 database test library" }
        val runner = TestRoomTransactionRunner(room)
        val repo = FavoriteRepository(room.favoriteDao(), runner)
        val favorite = FavoriteItem(SiteId.NHENTAI, "atomic", FavoriteKind.COMIC, "Orbit", "", addedAt = 1)
        runner.runWithoutFtsTriggers { Unit }
        var original: SQLiteConstraintException? = null
        try {
            runner.runWithoutFtsTriggers {
                repo.add(favorite)
                runner {
                    try {
                        room.openHelper.writableDatabase.execSQL("INSERT INTO favorites SELECT * FROM favorites")
                    } catch (failure: SQLiteConstraintException) {
                        original = failure
                        throw failure
                    }
                }
            }
            error("Expected a duplicate primary key")
        } catch (failure: SQLiteConstraintException) {
            assertSame(original, failure)
        }
        assertTrue(room.favoriteDao().getAll().isEmpty())
        repo.add(favorite)
        assertEquals(listOf("atomic"), room.libraryFtsDao().search("orbit").map { it.mediaId })
    }

    @Test
    fun nestedDaoAcrossDispatchersAndCancelledBulkRestoreShareOneTransaction() = withDatabase { room ->
        val strict = InstrumentationRegistry.getArguments().getString("ravenStrictNative").toBoolean()
        if (strict) check(RustParsers.load()) { "Expected the ARM64 database test library" }
        val runner = TestRoomTransactionRunner(room)
        val repo = FavoriteRepository(room.favoriteDao(), runner)
        val favorite = FavoriteItem(SiteId.NHENTAI, "discard", FavoriteKind.COMIC, "Orbit", "", addedAt = 1)
        val search = room.libraryFtsDao()
        withTimeout(10_000) {
            // Install the same custom triggers as a completed restore on the in-memory fixture.
            runner.runWithoutFtsTriggers { Unit }
            val written = CompletableDeferred<Unit>()
            val restore = launch {
                runner.runWithoutFtsTriggers {
                    repo.add(favorite)
                    withContext(Dispatchers.Default) {
                        runner {
                            assertTrue(repo.isFavorite(favorite.siteId, favorite.kind, favorite.targetId))
                            // A generated suspend @Transaction must re-enter the existing writer.
                            assertTrue(search.search("orbit").isEmpty())
                        }
                    }
                    written.complete(Unit)
                    awaitCancellation()
                }
            }
            written.await()
            restore.cancelAndJoin()
            assertTrue(room.favoriteDao().getAll().isEmpty())
            repo.add(favorite.copy(targetId = "keep"))
            assertEquals(listOf("keep"), search.search("orbit").map { it.mediaId })
            if (RustParsers.available) {
                val dao = search as RoomLibraryFtsDao
                val native = runner { checkNotNull(dao.nativeSearch("orbit", 10, listOf("other"), false)) }
                assertEquals(search.search("orbit"), native)
            }
            assertNull(runner<String?> { null })
        }
    }

    @Test
    fun galleryQueueProjectionMatchesFullSnapshotOnTheRoomConnection() = withDatabase { room ->
        val strict = InstrumentationRegistry.getArguments().getString("ravenStrictNative").toBoolean()
        if (strict) check(RustParsers.load()) { "Expected the ARM64 database test library" }
        val dao = room.downloadItemDao()
        val repo = DownloadStateRepository(dao, transactionRunner = TestRoomTransactionRunner(room))
        val rows = List(240) { index ->
            val kind = when (index % 5) {
                0 -> DownloadKind.VIDEO
                1 -> DownloadKind.COMIC
                else -> DownloadKind.PHOTO
            }
            val status = DownloadStatus.entries[index % DownloadStatus.entries.size]
            DownloadItem(
                "id$index", SiteId.EVERIA, "m$index", "", "Book $index", kind = kind, status = status,
                priority = index % 8, createdAt = index.toLong(), updatedAt = (index / 2).toLong(),
            ).toEntity().copy(errorCategory = DownloadErrorCategory.STORAGE.takeIf { index % 13 == 0 })
        }
        dao.upsertAll(rows)
        val stored = dao.getAll().filter { it.kind.isGallery }
        val cases = listOf(
            emptySet(), setOf("id1", "id2"),
            stored.filter { it.status == DownloadStatus.DOWNLOADING }.mapTo(hashSetOf()) { it.id },
            stored.mapTo(hashSetOf()) { it.id },
        )
        for (excluded in cases) {
            val expected = stored.filterNot { it.id in excluded }.gallerySnapshot()
            val before = if (strict) checkNotNull(RustParsers.operationCounts()) else emptyMap()
            val result = repo.galleryQueueSnapshot(excluded)
            assertEquals(expected.runnableCount, result.runnableCount)
            assertEquals(expected.primary, result.primary)
            assertEquals(expected.next, result.next)
            assertEquals(expected.retries, result.retries)
            if (strict) {
                val after = checkNotNull(RustParsers.operationCounts())
                assertEquals((before[500]?.first ?: 0) + 1, after.getValue(500).first)
                assertEquals(0, after.getValue(500).second)
                assertEquals(0, RustParsers.rejectedFrames()[500] ?: 0)
                assertEquals(before[250], after[250])
            }
        }
    }

    @Test
    fun downloadRankAndGroupBatchesShareTheRoomTransaction() = withDatabase { room ->
        val strict = InstrumentationRegistry.getArguments().getString("ravenStrictNative").toBoolean()
        if (strict) check(RustParsers.load()) { "Expected the ARM64 database test library" }
        val dao = room.downloadItemDao()
        val runner = TestRoomTransactionRunner(room)
        val repo = DownloadStateRepository(dao, clock = { 400L }, transactionRunner = runner)
        val tasks = List(301) { index ->
            DownloadItem(
                "id$index", SiteId.EVERIA, "m$index", "", "Book $index", kind = DownloadKind.PHOTO,
                status = DownloadStatus.PAUSED, createdAt = index.toLong(),
            ).toEntity()
        }
        dao.upsertAll(tasks)
        val ids = tasks.map { it.id }
        val before = if (strict) checkNotNull(RustParsers.operationCounts()) else emptyMap()
        suspend fun revise() {
            assertTrue(repo.moveGalleryPriority(ids.last(), -300))
            repo.updateGroupNames(ids + ids.first(), "  Shelf A  ")
        }
        val marker = IllegalStateException("abort test transaction")
        try {
            runner {
                revise()
                throw marker
            }
        } catch (problem: IllegalStateException) {
            assertTrue(problem === marker)
        }
        assertEquals(tasks.toSet(), dao.getAll().toSet())
        revise()
        val updated = dao.getAll()
        assertEquals(listOf(ids.last()) + ids.dropLast(1), updated.map { it.id })
        assertEquals((301 downTo 1).toList(), updated.map { it.priority })
        assertTrue(updated.all { it.groupName == "Shelf A" && it.updatedAt == 400L })
        if (strict) {
            val after = checkNotNull(RustParsers.operationCounts())
            for (op in listOf(511, 1000 + Change.DownloadPriorities.operation, 1000 + Change.DownloadGroups.operation)) {
                assertEquals((before[op]?.first ?: 0) + 2, after.getValue(op).first)
                assertEquals(0, after.getValue(op).second)
            }
            assertEquals(0, RustParsers.rejectedFrames()[511] ?: 0)
            assertEquals(before[251], after[251])
        }
    }

    @Test
    fun readingTimesUseTheRequestedKindAndTimeWindowForBothTitleAndSum() = withDatabase { room ->
        val repo = ReadingSessionRepository(room.readingSessionDao())
        val site = SiteId.MANGACOPY
        repo.record(site, "book", "Before", ReadingSessionKind.COMIC, 99, 900)
        repo.record(site, "book", "Visible", ReadingSessionKind.COMIC, 100, 10)
        repo.record(site, "book", "", ReadingSessionKind.COMIC, 110, 20)
        repo.record(site, "book", "Novel", ReadingSessionKind.NOVEL, 120, 40)
        val comic = repo.topBooks(ReadingSessionKind.COMIC, since = 100).first().single()
        assertEquals(30L, comic.totalDurationMs)
        assertEquals("Visible", comic.mediaTitle)
        assertEquals("", repo.topBooks(ReadingSessionKind.COMIC, since = 110).first().single().mediaTitle)
    }

    @Test
    fun rollback_emits_no_rows() = withDatabase { room ->
        val dao = room.favoriteDao()
        val favorite = FavoriteItem(SiteId.NHENTAI, "rolled-back", FavoriteKind.COMIC, "title", "", addedAt = 1)
        val runner = TestRoomTransactionRunner(room)
        val failure = runCatching {
            runner {
                dao.restoreFavorites(listOf(favorite))
                error("abort before commit")
            }
        }
        assertTrue(failure.isFailure)
        assertTrue(dao.getAll().isEmpty())
    }

    @Test
    fun legacy_room_writer_is_detected_when_jvm_writes_are_forbidden() = withDatabase { room ->
        val dao = room.favoriteDao()
        val repo = FavoriteRepository(dao, TestRoomTransactionRunner(room))
        val item = FavoriteItem(SiteId.NHENTAI, "writer-probe", FavoriteKind.COMIC, "Writer probe", "", addedAt = 1)
        val db = room.openHelper.writableDatabase
        db.execSQL(
            """
            CREATE TEMP TRIGGER forbid_room_favorite_insert
            BEFORE INSERT ON main.favorites
            BEGIN
                SELECT RAISE(ABORT, 'P4_ROOM_WRITE_FORBIDDEN');
            END
            """.trimIndent(),
        )
        try {
            val failure = try {
                repo.add(item)
                error("Expected the legacy Room writer to be blocked")
            } catch (blocked: SQLiteConstraintException) {
                blocked
            }
            assertTrue(
                "Unexpected failure: ${failure.message}",
                failure.message.orEmpty().contains("P4_ROOM_WRITE_FORBIDDEN"),
            )
            assertTrue(dao.getAll().isEmpty())
        } finally {
            db.execSQL("DROP TRIGGER IF EXISTS temp.forbid_room_favorite_insert")
        }
        // The same operation succeeds once the write ban is lifted: the fixture is intact.
        repo.add(item)
        assertEquals(listOf(item), dao.getAll().map { it.toDomain() })
    }

    private fun withDatabase(block: suspend (RavenDatabase) -> Unit) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val room = Room.inMemoryDatabaseBuilder(context, RavenDatabase::class.java).build()
        try {
            block(room)
        } finally {
            room.close()
        }
    }
}
