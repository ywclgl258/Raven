package com.raven.app

import androidx.room.InvalidationTracker
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.DatabaseCutover
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.NativeSqliteConnection
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.entity.BackupRestoreJournalEntity
import com.raven.app.core.database.entity.BlockedTermEntity
import com.raven.app.core.database.entity.LocalMediaMetadataEntity
import com.raven.app.core.database.entity.PlaybackPreferencesEntity
import com.raven.app.core.database.entity.ReaderPreferencesEntity
import com.raven.app.core.database.entity.TagTranslationEntity
import com.raven.app.core.database.converter.RavenReadingTypeConverters
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.RavenDatabase
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.BrowsePositionRepository
import com.raven.app.core.database.repository.FavoriteFolderRepository
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.FeedEventRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.LikeRepository
import com.raven.app.core.database.repository.MediaAuthorOverrideRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.MediaTagOverrideRepository
import com.raven.app.core.database.repository.NovelAnnotationRepository
import com.raven.app.core.database.repository.NovelPreferencesRepository
import com.raven.app.core.database.repository.ReadingSessionRepository
import com.raven.app.core.database.repository.SearchHistoryRepository
import com.raven.app.core.database.repository.saveSavedSearch
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.followSeries
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.serialization.json.Json
import com.raven.app.core.database.datastore.DiscoveryInterest
import com.raven.app.core.database.datastore.DiscoveryScope
import com.raven.app.core.database.datastore.DiscoverySettings
import com.raven.app.core.database.datastore.DownloadSettingsStore
import com.raven.app.core.database.datastore.SettingsKeys
import com.raven.app.core.database.repository.ShelfDaos
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.database.repository.SeriesSkipRuleRepository
import com.raven.app.core.database.model.BrowsePosition
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.database.model.NovelReadingDirection
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.FeedEvent
import com.raven.app.core.model.FeedEventKind
import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelAnnotation
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.ReaderStartPosition
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.SeriesSkipRule
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.TagTranslationSource
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.WatchProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.koin.core.context.GlobalContext
import java.io.File
import org.junit.runner.RunWith

/**
 * P4 step 3: compare the Room write path with the Rust-owned SQLite connection on the same
 * database file. Requires `-Praven.rustPlugins=true -Praven.rustSqlite=true`.
 */
@RunWith(AndroidJUnit4::class)
class RoomRustWriteComparisonAndroidTest {
    private val selectFavorites =
        "SELECT site_id, kind, target_id, title, url, cover_url, added_at, extra FROM favorites ORDER BY added_at"

    private fun roomRows(room: RavenDatabase): List<List<String?>> =
        room.openHelper.readableDatabase.query(selectFavorites).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(List(cursor.columnCount) { index ->
                        if (cursor.isNull(index)) null else cursor.getString(index)
                    })
                }
            }
        }

    @Test
    fun room_and_rust_connection_see_the_same_favorite_rows() {
        assumeTrue(
            "requires -Praven.rustPlugins=true -Praven.rustSqlite=true",
            BuildConfig.RUST_PLUGINS && BuildConfig.RUST_SQLITE,
        )
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "p4-room-rust-${System.nanoTime()}.db"
        val file = context.getDatabasePath(name)
        context.deleteDatabase(name)
        try {
            val favorite = FavoriteItem(
                siteId = SiteId.NHENTAI,
                targetId = "a",
                kind = FavoriteKind.COMIC,
                title = "Orbit",
                url = "https://example.invalid/a",
                coverUrl = "https://example.invalid/a.jpg",
                addedAt = 1,
                extra = mapOf("a" to "b"),
            )
            val before = runBlocking {
                val room = Room.databaseBuilder(context, RavenDatabase::class.java, name).build()
                try {
                    FavoriteRepository(room.favoriteDao(), TestRoomTransactionRunner(room)).add(favorite)
                    roomRows(room)
                } finally {
                    room.close()
                }
            }
            assertEquals(1, before.size)
            assertEquals(
                listOf(
                    "nhentai",
                    "COMIC",
                    "a",
                    "Orbit",
                    "https://example.invalid/a",
                    "https://example.invalid/a.jpg",
                    "1",
                ),
                before.single().take(7),
            )

            NativeSqliteConnection.openForCutover(file.absolutePath).use { rust ->
                assertEquals(before, rust.query(selectFavorites).map { row -> row.map { it?.toString() } })
                val changed = rust.execute(
                    "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
                    listOf("nhentai", "COMIC", "b", "From Rust", "", "", 2L, "{}"),
                )
                assertEquals(1, changed)
                assertEquals(listOf("favorites"), rust.takeCommittedChanges())
                assertEquals(2, rust.query(selectFavorites).size)
            }

            runBlocking {
                val room = Room.databaseBuilder(context, RavenDatabase::class.java, name).build()
                try {
                    val favorites = FavoriteRepository(room.favoriteDao(), TestRoomTransactionRunner(room))
                        .observeBySiteAndKind(SiteId.NHENTAI, FavoriteKind.COMIC)
                        .first()
                    assertEquals(listOf("b", "a"), favorites.map { it.targetId })
                    assertEquals("From Rust", favorites.first().title)
                    assertTrue(favorites.first().extra.isEmpty())
                } finally {
                    room.close()
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun room_and_rust_connection_see_the_same_watch_progress_rows() {
        assumeTrue(
            "requires -Praven.rustPlugins=true -Praven.rustSqlite=true",
            BuildConfig.RUST_PLUGINS && BuildConfig.RUST_SQLITE,
        )
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "p4-room-rust-progress-${System.nanoTime()}.db"
        val file = context.getDatabasePath(name)
        context.deleteDatabase(name)
        val select =
            "SELECT site_id, media_id, url, title, cover_url, position_ms, duration_ms, updated_at, completed, quality FROM watch_progress ORDER BY media_id"
        try {
            val before = runBlocking {
                val room = Room.databaseBuilder(context, RavenDatabase::class.java, name).build()
                try {
                    HistoryRepository(room.watchProgressDao(), room.readingProgressDao(), TestRoomTransactionRunner(room))
                        .saveWatchProgress(
                            WatchProgress(
                                siteId = SiteId.R34V,
                                mediaId = "m1",
                                url = "https://example.invalid/v",
                                title = "Orbit",
                                positionMs = 2_000,
                                durationMs = 120_000,
                                updatedAt = 1,
                            ),
                        )
                    room.openHelper.readableDatabase.query(select).use { cursor ->
                        buildList {
                            while (cursor.moveToNext()) {
                                add(List(cursor.columnCount) { index ->
                                    if (cursor.isNull(index)) null else cursor.getString(index)
                                })
                            }
                        }
                    }
                } finally {
                    room.close()
                }
            }
            assertEquals(1, before.size)
            assertEquals(
                listOf(
                    "r34v",
                    "m1",
                    "https://example.invalid/v",
                    "Orbit",
                    "",
                    "2000",
                    "120000",
                    "1",
                    "0",
                    null,
                ),
                before.single(),
            )

            NativeSqliteConnection.openForCutover(file.absolutePath).use { rust ->
                assertEquals(before, rust.query(select).map { row -> row.map { it?.toString() } })
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO watch_progress (site_id, media_id, url, title, cover_url, position_ms, duration_ms, updated_at, completed, quality) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)",
                        listOf("r34v", "m2", "", "From Rust", "", 500L, 1_000L, 2L, 1L, "1080p"),
                    ),
                )
                assertEquals(listOf("watch_progress"), rust.takeCommittedChanges())
                assertEquals(2, rust.query(select).size)
            }

            runBlocking {
                val room = Room.databaseBuilder(context, RavenDatabase::class.java, name).build()
                try {
                    val history = HistoryRepository(
                        room.watchProgressDao(),
                        room.readingProgressDao(),
                        TestRoomTransactionRunner(room),
                    )
                    val fromRust = history.getWatchProgress(SiteId.R34V, "m2")
                    assertEquals("From Rust", fromRust?.title)
                    assertEquals(500L, fromRust?.positionMs)
                    assertEquals(true, fromRust?.completed)
                    assertEquals("1080p", fromRust?.quality)
                } finally {
                    room.close()
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun renderSqlValue(value: Any?): String = when (value) {
        null -> "null"
        is Long -> "int:$value"
        is String -> "str:$value"
        is Double -> "real:$value"
        is ByteArray -> "blob:" + value.joinToString(",")
        else -> "${value::class.simpleName}:$value"
    }

    private fun logicalState(connection: NativeSqliteConnection): Map<String, List<List<String>>> {
        val tables = connection.query("PRAGMA main.table_list")
            .filter { row -> row[0] == "main" && row[2] == "table" && !(row[1] as String).startsWith("sqlite_") }
            .map { row -> row[1] as String }
            .sorted()
        return tables.associateWith { table ->
            connection.query("SELECT * FROM \"$table\" ORDER BY rowid")
                .map { row -> row.map(::renderSqlValue) }
        }
    }

    @Test
    fun isolated_copies_converge_for_room_writes_and_rust_writes() {
        assumeTrue(
            "requires -Praven.rustPlugins=true -Praven.rustSqlite=true",
            BuildConfig.RUST_PLUGINS && BuildConfig.RUST_SQLITE,
        )
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val stamp = System.nanoTime()
        val seedName = "p4-ab-seed-$stamp.db"
        val roomName = "p4-ab-room-$stamp.db"
        val rustName = "p4-ab-rust-$stamp.db"
        val seedFile = context.getDatabasePath(seedName)
        val roomFile = context.getDatabasePath(roomName)
        val rustFile = context.getDatabasePath(rustName)
        listOf(seedName, roomName, rustName).forEach { context.deleteDatabase(it) }
        val seedFavorite = FavoriteItem(
            siteId = SiteId.NHENTAI,
            targetId = "seed-fav",
            kind = FavoriteKind.COMIC,
            title = "Seed Orbit",
            url = "https://example.invalid/seed",
            coverUrl = "",
            addedAt = 1,
        )
        val seedWatch = WatchProgress(
            siteId = SiteId.R34V,
            mediaId = "seed-w",
            url = "https://example.invalid/w",
            title = "Seed Watch",
            positionMs = 100,
            durationMs = 1_000,
            updatedAt = 1,
        )
        val newFavorite = FavoriteItem(
            siteId = SiteId.NHENTAI,
            targetId = "new-fav",
            kind = FavoriteKind.COMIC,
            title = "New Orbit",
            url = "https://example.invalid/new",
            coverUrl = "",
            addedAt = 2,
        )
        val newWatch = WatchProgress(
            siteId = SiteId.R34V,
            mediaId = "new-w",
            url = "",
            title = "New Watch",
            positionMs = 500,
            durationMs = 1_000,
            updatedAt = 2,
        )
        val savedFiltersJson = RavenTypeConverters().fromAdvancedSearchFilters(AdvancedSearchFilters())
        val savedSiteIdsJson = RavenTypeConverters().fromStringList(listOf("nhentai"))
        val inboxJson = RavenTypeConverters().fromMediaItem(
            MediaItem(SiteId.NHENTAI, "new-fav", "https://example.invalid/new", MediaKind.COMIC, "New Orbit"),
        )
        var createdFolderId = ""
        val newReading = ReadingProgress(
            siteId = SiteId.NHENTAI,
            mediaId = "new-r",
            url = "https://example.invalid/r",
            title = "New Read",
            kind = MediaKind.NOVEL,
            currentPage = 3,
            totalPages = 10,
            scrollOffsetPx = 120,
            updatedAt = 3,
            seriesId = "series-a",
            seriesTitle = "Series A",
        )
        try {
            // Closed and checkpointed Room seed database.
            runBlocking {
                val room = Room.databaseBuilder(context, RavenDatabase::class.java, seedName).build()
                try {
                    val tx = TestRoomTransactionRunner(room)
                    FavoriteRepository(room.favoriteDao(), tx).add(seedFavorite)
                    HistoryRepository(room.watchProgressDao(), room.readingProgressDao(), tx).saveWatchProgress(seedWatch)
                    // Room.databaseBuilder in this module skips RavenDatabase's seed callback; the
                    // bulk transaction path installs FTS triggers and rebuilds the index from the seed.
                    tx.runWithoutFtsTriggers { }
                } finally {
                    room.close()
                }
            }
            NativeSqliteConnection.openForCutover(seedFile.absolutePath).use { seed ->
                assertEquals(Triple(0, 0, 0), seed.walCheckpointTruncate())
            }
            assertTrue(!File(seedFile.absolutePath + "-wal").exists() || File(seedFile.absolutePath + "-wal").length() == 0L)
            seedFile.copyTo(roomFile, overwrite = true)
            seedFile.copyTo(rustFile, overwrite = true)

            // Copy A: same writes through Room / repositories.
            runBlocking {
                val room = Room.databaseBuilder(context, RavenDatabase::class.java, roomName).build()
                try {
                    val tx = TestRoomTransactionRunner(room)
                    val favorites = FavoriteRepository(room.favoriteDao(), tx)
                    favorites.add(newFavorite)
                    favorites.add(seedFavorite.copy(title = "Seed Orbit Renamed"))
                    val history = HistoryRepository(room.watchProgressDao(), room.readingProgressDao(), tx)
                    history.saveWatchProgress(newWatch)
                    history.saveReadingProgress(newReading)
                    val folders = FavoriteFolderRepository(room.favoriteFolderDao(), tx, clock = { 7L })
                    val folder = folders.create("Ab Folder")
                    createdFolderId = folder.id
                    folders.assign(folder.id, listOf(seedFavorite, newFavorite))
                    val bookmarks = BookmarkRepository(
                        room.pageBookmarkDao(),
                        room.timeBookmarkDao(),
                        room.imageFavoriteDao(),
                        tx,
                    )
                    bookmarks.saveImageFavorite(
                        ImageFavorite(
                            id = "img-1",
                            siteId = SiteId.NHENTAI,
                            mediaId = "new-fav",
                            mediaTitle = "New Orbit",
                            pageUrl = "https://example.invalid/p",
                            imageUrl = "https://example.invalid/i.jpg",
                            pageIndex = 2,
                            addedAt = 4,
                        ),
                    )
                    BrowsePositionRepository(room.browsePositionDao(), tx)
                        .save(BrowsePosition("pos-1", SiteId.R34V, "work-1", 3, "shelf-a", 5))
                    NovelPreferencesRepository(room.novelPreferencesDao(), tx)
                        .saveBook(SiteId.NHENTAI, "series-x", NovelTypographySettings(fontSizeSp = 18, readingDirection = NovelReadingDirection.PAGED_LTR, themeId = "sepia", keepScreenOn = true, brightnessPercent = 80, autoScrollSpeedDp = 12, lineHeight = 1.5f, paragraphSpacingDp = 8, paragraphIndentChars = 2, horizontalMarginDp = 16))
                    SearchHistoryRepository(room.searchHistoryDao(), tx, clock = { 9L })
                        .recordSearch(SiteId.NHENTAI, "orbit query", SearchScope.ALL)
                    bookmarks.savePageBookmark(
                        PageBookmark(
                            id = "pg-1",
                            siteId = SiteId.NHENTAI,
                            mediaId = "new-fav",
                            url = "https://example.invalid/p",
                            title = "New Orbit",
                            coverUrl = "",
                            page = 4,
                            totalPages = 50,
                            scrollOffsetPx = 30,
                            note = "note",
                            createdAt = 12,
                        ),
                    )
                    bookmarks.saveTimeBookmark(
                        TimeBookmark(
                            id = "tb-1",
                            siteId = SiteId.R34V,
                            mediaId = "new-w",
                            url = "",
                            title = "New Watch",
                            coverUrl = "",
                            positionMs = 250,
                            durationMs = 1_000,
                            label = "cut",
                            groupName = "grp",
                            createdAt = 13,
                            endPositionMs = 600,
                        ),
                    )
                    LikeRepository(room.mediaLikeDao(), tx, clock = { 17L }).like(
                        LikedMedia(
                            siteId = SiteId.R34V,
                            mediaId = "work-like",
                            kind = MediaKind.VIDEO,
                            title = "Liked Work",
                            url = "https://example.invalid/like",
                            coverUrl = "",
                            authorName = "Author",
                            tags = emptyList(),
                            likedAt = 17L,
                        ),
                    )
                    SeriesSkipRuleRepository(room.seriesSkipRuleDao(), clock = { 15L }, transactionRunner = tx)
                        .saveRule(
                            SeriesSkipRule(
                                siteId = SiteId.R34V,
                                seriesKey = "series-k",
                                introStartMs = 100,
                                introEndMs = 200,
                                outroStartMs = 300,
                                autoSkip = false,
                                updatedAt = 15,
                            ),
                        )
                    val shelves = ShelfRepository(
                        ShelfDaos(
                            room.shelfDao(),
                            room.shelfItemDao(),
                            room.smartShelfDao(),
                            room.watchProgressDao(),
                            room.readingProgressDao(),
                            room.favoriteDao(),
                            room.downloadItemDao(),
                        ),
                        tx,
                        clock = { 19L },
                    )
                    shelves.createShelf(name = "Ab Shelf", note = "shelf note", isPinned = true, id = "shelf-a")
                    shelves.addItem(
                        "shelf-a",
                        ShelfItem(
                            shelfId = "shelf-a",
                            siteId = SiteId.NHENTAI,
                            mediaId = "new-fav",
                            url = "https://example.invalid/shelf",
                            kind = MediaKind.COMIC,
                            title = "Shelf Comic",
                            coverUrl = "",
                            position = 0,
                            addedAt = 21L,
                            completed = false,
                        ),
                    )
                    val feedEvents = FeedEventRepository(room.feedEventDao(), tx, clock = { 23L })
                    feedEvents.record(FeedEvent(SiteId.NHENTAI, "new-fav", FeedEventKind.IMPRESSION, occurredAt = 23))
                    feedEvents.flush()
                    MediaAuthorOverrideRepository(room.mediaAuthorOverrideDao(), clock = { 25L }, transactionRunner = tx)
                        .set(SiteId.NHENTAI, "new-fav", listOf(TagRef("elf", "精灵")))
                    MediaTagOverrideRepository(room.mediaTagOverrideDao(), clock = { 27L }, transactionRunner = tx)
                        .set(SiteId.NHENTAI, "new-fav", listOf(TagRef("maid", "女仆")))
                    ReadingSessionRepository(room.readingSessionDao(), tx).record(
                        siteId = SiteId.NHENTAI,
                        mediaId = "new-r",
                        mediaTitle = "New Read",
                        mediaKind = MediaKind.NOVEL.name,
                        startedAt = 31L,
                        durationMs = 5_000L,
                        pagesRead = 3,
                    )
                    NovelAnnotationRepository(room.novelAnnotationDao(), tx).upsert(
                        NovelAnnotation(
                            siteId = SiteId.NHENTAI,
                            mediaId = "new-r",
                            chapterId = " ch-1 ",
                            chapterTitle = "Chapter 1",
                            chapterIndex = 2,
                            blockIndex = 5,
                            startOffset = 10,
                            endOffset = 20,
                            textExcerpt = "ex",
                            note = "note",
                            color = "#ff0000",
                            createdAt = 41L,
                            updatedAt = 42L,
                        ),
                    )
                    DownloadStateRepository(room.downloadItemDao(), clock = { 51L }).upsert(
                        DownloadItem(
                            id = "dl-1",
                            siteId = SiteId.NHENTAI,
                            mediaId = "new-fav",
                            url = "https://example.invalid/download",
                            title = "Downloaded Work",
                            coverUrl = "",
                            kind = DownloadKind.COMIC,
                            status = DownloadStatus.QUEUED,
                            quality = null,
                            groupName = "grp",
                            progressFraction = 0.5f,
                            completedUnits = 2,
                            totalUnits = 4,
                            downloadedBytes = 1_024L,
                            totalBytes = 2_048L,
                            selectedPages = listOf(1, 3),
                            errorCategory = null,
                            errorMessage = null,
                            retryAtEpochMs = null,
                            priority = 2,
                            storageLocation = StorageLocation.PRIVATE,
                            localPath = null,
                            createdAt = 51L,
                            updatedAt = 51L,
                            pinnedKeep = true,
                            isSiteDownload = false,
                        ),
                    )
                    room.playbackPreferencesDao().upsert(
                        PlaybackPreferencesEntity(
                            siteId = "nhentai",
                            defaultSpeed = 1.5f,
                            longPressSpeed = 3.0f,
                            seekStepSeconds = 15,
                            gestureSensitivitySeconds = 20,
                            preferredQuality = "1080p",
                            autoFullscreen = true,
                            autoDownload = false,
                            subtitleOffsetMs = 250,
                        ),
                    )
                    val subscriptions = SubscriptionRepository(
                        room.tagSubscriptionDao(),
                        room.savedSearchDao(),
                        room.updateInboxDao(),
                        tx,
                        clock = { 63L },
                        seriesFollowDao = room.seriesFollowDao(),
                        inboxDismissedDao = room.inboxDismissedDao(),
                    )
                    subscriptions.subscribe(
                        TagSubscription(
                            siteId = SiteId.NHENTAI,
                            slug = " elf ",
                            label = "精灵",
                            url = "https://example.invalid/tag",
                            scope = SearchScope.TAG,
                            createdAt = 61L,
                        ),
                    )
                    subscriptions.followSeries(
                        SeriesFollow(
                            siteId = SiteId.NHENTAI,
                            seriesId = "series-1",
                            title = "Series Title",
                            url = "https://example.invalid/series",
                        ),
                        listOf(
                            MediaItem(
                                siteId = SiteId.NHENTAI,
                                id = "ch-1",
                                url = "https://example.invalid/ch-1",
                                kind = MediaKind.COMIC,
                                title = "Chapter 1",
                            ),
                        ),
                    )
                    subscriptions.dismissInboxItem(
                        UpdateInboxItem(
                            id = "ub-1",
                            sourceKind = InboxSourceKind.TAG_SUBSCRIPTION,
                            sourceId = "nhentai:elf",
                            sourceLabel = "精灵",
                            item = MediaItem(SiteId.NHENTAI, "new-fav", "https://example.invalid/new", MediaKind.COMIC, "New Orbit"),
                            discoveredAt = 70L,
                        ),
                    )
                    room.blockedTermDao().upsert(BlockedTermEntity("nhentai", "spoiler", 73L))
                    room.backupRestoreJournalDao().put(
                        BackupRestoreJournalEntity(
                            restoreId = "restore-1",
                            createdAt = 75L,
                            settingsJson = "{\"theme\":\"dark\"}",
                            siteLanguagesJson = "{\"nhentai\":\"zh\"}",
                        ),
                    )
                    room.tagTranslationDao().upsert(
                        TagTranslationEntity(
                            namespace = "",
                            rawSlug = "elf",
                            source = TagTranslationSource.BUILTIN,
                            chineseName = "精灵",
                            intro = "intro text",
                            updatedAt = 77L,
                        ),
                    )
                    room.localMediaMetadataDao().upsert(
                        LocalMediaMetadataEntity(
                            localId = "local-1",
                            title = "Local Title",
                            author = "Local Author",
                            series = "Local Series",
                            language = "zh",
                            tags = null,
                            customCoverPage = 3,
                            updatedAt = 81L,
                        ),
                    )
                    room.readerPreferencesDao().upsert(
                        ReaderPreferencesEntity(
                            siteId = "nhentai",
                            mediaId = "new-r",
                            mode = ReaderMode.LTR,
                            fit = ReaderFit.ORIGINAL,
                            startPosition = ReaderStartPosition.FIRST,
                            cropPercent = 5,
                            combineCover = true,
                            preferOriginalImages = true,
                            volumeKeyPaging = false,
                            reverseVolumeKeys = true,
                            keepScreenOn = true,
                            brightnessPercent = 70,
                            colorFilter = "SEPIA",
                            colorFilterIntensity = 60,
                            autoTrimMargins = true,
                            autoScrollSpeedDp = 90,
                            spreadPageOffset = 2,
                            spreadSoloWidePages = false,
                            spreadPageShift = 3,
                            tapZonePreset = "CLASSIC",
                            stripPageGapDp = 4,
                            smartEdgeBackground = true,
                            autoWebtoonDetect = false,
                            backgroundPalette = "OBSIDIAN",
                            pageAnimation = "SLIDE",
                            tapZoneActions = null,
                        ),
                    )
                    MediaTagCacheRepository(room.mediaTagCacheDao(), tx, clock = { 83L })
                        .upsertTags(SiteId.NHENTAI, "new-fav", listOf(TagRef("elf", "精灵")))
                    subscriptions.upsertInboxItems(
                        listOf(
                            UpdateInboxItem(
                                id = "in-1",
                                sourceKind = InboxSourceKind.SAVED_SEARCH,
                                sourceId = "ss-1",
                                sourceLabel = "Saved One",
                                item = MediaItem(SiteId.NHENTAI, "new-fav", "https://example.invalid/new", MediaKind.COMIC, "New Orbit"),
                                discoveredAt = 87L,
                            ),
                        ),
                    )
                    subscriptions.saveSavedSearch(
                        SavedSearch(
                            id = "ss-1",
                            name = "Saved One",
                            query = " orbit ",
                            scope = SearchScope.ALL,
                            siteIds = listOf(SiteId.NHENTAI),
                            sort = FeedSort.NEWEST,
                            language = ComicLanguage.ALL,
                            createdAt = 85L,
                        ),
                    )
                    shelves.saveSmartShelf(
                        SmartShelf(
                            id = "smart-1",
                            name = "AB",
                            rule = SmartShelfRule.UNFINISHED,
                            createdAt = 89L,
                        ),
                    )
                } finally {
                    room.close()
                }
            }

            // Copy B: same writes as SQL through the Rust-owned connection.
            NativeSqliteConnection.openForCutover(rustFile.absolutePath).use { rust ->
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO favorites (site_id, kind, target_id, title, url, cover_url, added_at, extra) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
                        listOf("nhentai", "COMIC", "new-fav", "New Orbit", "https://example.invalid/new", "", 2L, "{}"),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "UPDATE favorites SET title = ?1 WHERE site_id = ?2 AND kind = ?3 AND target_id = ?4",
                        listOf("Seed Orbit Renamed", "nhentai", "COMIC", "seed-fav"),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO watch_progress (site_id, media_id, url, title, cover_url, position_ms, duration_ms, updated_at, completed, quality) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)",
                        listOf("r34v", "new-w", "", "New Watch", "", 500L, 1_000L, 2L, 0L, null),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO reading_progress (site_id, media_id, url, title, cover_url, kind, current_page, total_pages, scroll_offset_px, updated_at, completed, series_id, series_title, series_url) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14)",
                        listOf(
                            "nhentai", "new-r", "https://example.invalid/r", "New Read", "", "NOVEL",
                            3L, 10L, 120L, 3L, 0L, "series-a", "Series A", null,
                        ),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO favorite_folders (id, name, position, created_at, updated_at) VALUES (?1, ?2, ?3, ?4, ?5)",
                        listOf(createdFolderId, "Ab Folder", 0L, 7L, 7L),
                    ),
                )
                listOf("seed-fav", "new-fav").forEach { targetId ->
                    assertEquals(
                        1,
                        rust.execute(
                            "INSERT OR IGNORE INTO favorite_folder_items (folder_id, site_id, kind, target_id, added_at) VALUES (?1, ?2, ?3, ?4, ?5)",
                            listOf(createdFolderId, "nhentai", "COMIC", targetId, 7L),
                        ),
                    )
                }
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO image_favorites (id, site_id, media_id, media_title, page_url, image_url, page_index, added_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
                        listOf("img-1", "nhentai", "new-fav", "New Orbit", "https://example.invalid/p", "https://example.invalid/i.jpg", 2L, 4L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO browse_positions (position_key, site_id, work_id, through_page, shelf_id, updated_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
                        listOf("pos-1", "r34v", "work-1", 3L, "shelf-a", 5L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO novel_preferences (site_id, media_id, font_size_sp, line_height, paragraph_spacing_dp, paragraph_indent_chars, horizontal_margin_dp, reading_direction, theme_id, keep_screen_on, brightness_percent, auto_scroll_speed_dp) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)",
                        listOf("nhentai", "series-x", 18L, 1.5, 8L, 2L, 16L, "PAGED_LTR", "sepia", 1L, 80L, 12L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO search_history (site_id, query, scope, searched_at) VALUES (?1, ?2, ?3, ?4)",
                        listOf("nhentai", "orbit query", "ALL", 9L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO page_bookmarks (id, site_id, media_id, url, title, cover_url, page, total_pages, scroll_offset_px, note, created_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)",
                        listOf("pg-1", "nhentai", "new-fav", "https://example.invalid/p", "New Orbit", "", 4L, 50L, 30L, "note", 12L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO time_bookmarks (id, site_id, media_id, url, title, cover_url, position_ms, duration_ms, label, group_name, created_at, end_position_ms) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)",
                        listOf("tb-1", "r34v", "new-w", "", "New Watch", "", 250L, 1_000L, "cut", "grp", 13L, 600L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO media_likes (site_id, media_id, kind, title, url, cover_url, author_name, tags_json, liked_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
                        listOf("r34v", "work-like", "VIDEO", "Liked Work", "https://example.invalid/like", "", "Author", "[]", 17L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO series_skip_rules (site_id, series_key, intro_start_ms, intro_end_ms, outro_start_ms, auto_skip, updated_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
                        listOf("r34v", "series-k", 100L, 200L, 300L, 0L, 15L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO shelves (id, name, note, is_pinned, is_system, cover_composite_key, created_at, modified_at, is_hidden) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
                        listOf("shelf-a", "Ab Shelf", "shelf note", 1L, 0L, null, 19L, 20L, 0L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO shelf_items (shelf_id, site_id, media_id, url, kind, title, cover_url, position, added_at, completed, duration_seconds, page_count, completion_changed_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13)",
                        listOf("shelf-a", "nhentai", "new-fav", "https://example.invalid/shelf", "COMIC", "Shelf Comic", "", 0L, 21L, 0L, null, null, null),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO feed_events (site_id, media_id, event_type, occurred_at) VALUES (?1, ?2, ?3, ?4)",
                        listOf("nhentai", "new-fav", FeedEventKind.IMPRESSION, 23L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO media_author_overrides (site_id, media_id, authors_json, updated_at) VALUES (?1, ?2, ?3, ?4)",
                        listOf("nhentai", "new-fav", "[{\"slug\":\"elf\",\"label\":\"精灵\",\"namespace\":\"\",\"url\":\"\",\"count\":null}]", 25L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO media_tag_overrides (site_id, media_id, tags_json, updated_at) VALUES (?1, ?2, ?3, ?4)",
                        listOf("nhentai", "new-fav", "[{\"slug\":\"maid\",\"label\":\"女仆\",\"namespace\":\"\",\"url\":\"\",\"count\":null}]", 27L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO reading_sessions (site_id, media_id, media_title, media_kind, started_at, duration_ms, pages_read) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)",
                        listOf("nhentai", "new-r", "New Read", "NOVEL", 31L, 5_000L, 3L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT OR REPLACE INTO novel_annotations (id, site_id, media_id, chapter_id, chapter_title, chapter_index, block_index, start_offset, end_offset, text_excerpt, note, color, created_at, updated_at) VALUES (NULLIF(?1, 0), ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14)",
                        listOf(0L, "nhentai", "new-r", "ch-1", "Chapter 1", 2L, 5L, 10L, 20L, "ex", "note", "#ff0000", 41L, 42L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO download_items (id, site_id, media_id, url, title, cover_url, kind, status, quality, group_name, progress_fraction, completed_units, total_units, downloaded_bytes, total_bytes, selected_pages, error_category, error_message, retry_at_epoch_ms, priority, storage_location, local_path, created_at, updated_at, pinned_keep, is_site_download, tags_json) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19, ?20, ?21, ?22, ?23, ?24, ?25, ?26, ?27)",
                        listOf(
                            "dl-1", "nhentai", "new-fav", "https://example.invalid/download", "Downloaded Work", "",
                            "COMIC", "QUEUED", null, "grp", 0.5, 2L, 4L, 1_024L, 2_048L, "[1,3]",
                            null, null, null, 2L, "PRIVATE", null, 51L, 51L, 1L, 0L, "[]",
                        ),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO playback_preferences (site_id, default_speed, long_press_speed, seek_step_seconds, gesture_sensitivity_seconds, preferred_quality, auto_fullscreen, auto_download, subtitle_offset_ms) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
                        listOf("nhentai", 1.5, 3.0, 15L, 20L, "1080p", 1L, 0L, 250L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO tag_subscriptions (site_id, slug, label, url, scope, sort_order, created_at, last_checked_at, avg_update_interval_ms, next_check_after_ms) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)",
                        listOf("nhentai", "elf", "精灵", "https://example.invalid/tag", "TAG", 0L, 61L, null, null, null),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO series_follows (site_id, series_id, title, url, cover_url, created_at, last_checked_at, seen_chapter_ids, auto_download, avg_update_interval_ms, next_check_after_ms) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)",
                        listOf("nhentai", "series-1", "Series Title", "https://example.invalid/series", "", 63L, 63L, "[\"ch-1\"]", 0L, null, null),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO inbox_dismissed (entry_key, source_kind, source_id, item_key, dismissed_at) VALUES (?1, ?2, ?3, ?4, ?5)",
                        listOf("TAG_SUBSCRIPTION:nhentai:elf:nhentai:new-fav", "TAG_SUBSCRIPTION", "nhentai:elf", "nhentai:new-fav", 63L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO blocked_terms (site_id, term, created_at) VALUES (?1, ?2, ?3)",
                        listOf("nhentai", "spoiler", 73L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO backup_restore_journal (id, restore_id, created_at, settings_json, site_languages_json) VALUES (?1, ?2, ?3, ?4, ?5)",
                        listOf(1L, "restore-1", 75L, "{\"theme\":\"dark\"}", "{\"nhentai\":\"zh\"}"),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO tag_translations (namespace, raw_slug, source, chinese_name, intro, updated_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6)",
                        listOf("", "elf", "BUILTIN", "精灵", "intro text", 77L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO local_media_metadata (local_id, title, author, series, language, tags_json, custom_cover_page, updated_at) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
                        listOf("local-1", "Local Title", "Local Author", "Local Series", "zh", null, 3L, 81L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO reader_preferences (site_id, media_id, mode, fit, start_position, crop_percent, combine_cover, prefer_original_images, volume_key_paging, reverse_volume_keys, keep_screen_on, brightness_percent, color_filter, color_filter_intensity, auto_trim_margins, auto_scroll_speed_dp, spread_page_offset, spread_solo_wide_pages, spread_page_shift, tap_zone_preset, strip_page_gap_dp, smart_edge_background, auto_webtoon_detect, background_palette, page_animation, tap_zone_actions) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, ?19, ?20, ?21, ?22, ?23, ?24, ?25, ?26)",
                        listOf(
                            "nhentai", "new-r", "LTR", "ORIGINAL", "FIRST", 5L, 1L, 1L, 0L, 1L, 1L, 70L,
                            "SEPIA", 60L, 1L, 90L, 2L, 0L, 3L, "CLASSIC", 4L, 1L, 0L, "OBSIDIAN", "SLIDE", null,
                        ),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO media_tag_cache (site_id, media_id, tags_json, authors_json, updated_at) VALUES (?1, ?2, ?3, ?4, ?5)",
                        listOf(
                            "nhentai", "new-fav",
                            "[{\"slug\":\"elf\",\"label\":\"精灵\",\"namespace\":\"\",\"url\":\"\",\"count\":null}]",
                            "[]", 83L,
                        ),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO update_inbox (id, source_kind, source_id, source_label, site_id, media_id, item_json, discovered_at, is_read) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
                        listOf("in-1", "SAVED_SEARCH", "ss-1", "Saved One", "nhentai", "new-fav", inboxJson, 87L, 0L),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO saved_searches (id, name, query, scope, site_ids, media_kind, sort, language, filters, created_at, last_checked_at, baseline_site_ids) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12)",
                        listOf(
                            "ss-1", "Saved One", "orbit", "ALL", savedSiteIdsJson, null, "NEWEST", "ALL",
                            savedFiltersJson, 85L, null, "[]",
                        ),
                    ),
                )
                assertEquals(
                    1,
                    rust.execute(
                        "INSERT INTO smart_shelves (id, name, rule, media_kind_filter, site_id_filter, is_pinned, created_at, filter_json) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
                        listOf("smart-1", "AB", "UNFINISHED", null, null, 0L, 89L, ""),
                    ),
                )
                assertTrue(
                    rust.takeCommittedChanges().containsAll(
                        listOf(
                            "favorites", "watch_progress", "reading_progress",
                            "favorite_folders", "favorite_folder_items", "image_favorites",
                            "browse_positions", "novel_preferences",
                            "search_history", "page_bookmarks", "time_bookmarks",
                            "media_likes", "series_skip_rules",
                            "shelves", "shelf_items", "feed_events",
                            "media_author_overrides", "media_tag_overrides", "reading_sessions",
                            "novel_annotations", "download_items", "playback_preferences",
                            "tag_subscriptions", "series_follows",
                            "inbox_dismissed", "blocked_terms", "backup_restore_journal", "tag_translations",
                            "local_media_metadata", "reader_preferences", "media_tag_cache",
                            "update_inbox", "saved_searches", "smart_shelves",
                        ),
                    ),
                )
            }

            NativeSqliteConnection.openForCutover(roomFile.absolutePath).use { roomCopy ->
                NativeSqliteConnection.openForCutover(rustFile.absolutePath).use { rustCopy ->
                    val roomState = logicalState(roomCopy)
                    val rustState = logicalState(rustCopy)
                    assertEquals(roomState.keys, rustState.keys)
                    assertEquals(roomState, rustState)
                    val favorites = roomState.getValue("favorites")
                    assertEquals(2, favorites.size)
                    val newRow = favorites.single { it[2] == "str:new-fav" }
                    assertEquals(
                        listOf(
                            "str:nhentai",
                            "str:COMIC",
                            "str:new-fav",
                            "str:New Orbit",
                            "str:https://example.invalid/new",
                            "str:",
                            "int:2",
                            "str:{}",
                        ),
                        newRow,
                    )
                    val watchRow = roomState.getValue("watch_progress").single { it[1] == "str:new-w" }
                    assertEquals("int:500", watchRow[5])
                    assertEquals("int:1000", watchRow[6])
                    assertEquals("int:0", watchRow[8])
                    assertEquals("null", watchRow[9])
                    val readingRow = roomState.getValue("reading_progress").single { it[1] == "str:new-r" }
                    assertEquals(
                        listOf(
                            "str:nhentai", "str:new-r", "str:https://example.invalid/r", "str:New Read", "str:",
                            "str:NOVEL", "int:3", "int:10", "int:120", "int:3", "int:0",
                            "str:series-a", "str:Series A", "null",
                        ),
                        readingRow,
                    )
                    assertEquals(
                        listOf("str:nhentai", "str:orbit query", "str:ALL", "int:9"),
                        roomState.getValue("search_history").single(),
                    )
                    assertEquals(
                        listOf(
                            "str:pg-1", "str:nhentai", "str:new-fav", "str:https://example.invalid/p", "str:New Orbit",
                            "str:", "int:4", "int:50", "int:30", "str:note", "int:12",
                        ),
                        roomState.getValue("page_bookmarks").single(),
                    )
                    assertEquals(
                        listOf(
                            "str:tb-1", "str:r34v", "str:new-w", "str:", "str:New Watch", "str:",
                            "int:250", "int:1000", "str:cut", "str:grp", "int:13", "int:600",
                        ),
                        roomState.getValue("time_bookmarks").single(),
                    )
                    assertEquals(
                        listOf(
                            "str:r34v", "str:work-like", "str:VIDEO", "str:Liked Work",
                            "str:https://example.invalid/like", "str:", "str:Author", "str:[]", "int:17",
                        ),
                        roomState.getValue("media_likes").single(),
                    )
                    assertEquals(
                        listOf(
                            "str:r34v", "str:series-k", "int:100", "int:200", "int:300", "int:0", "int:15",
                        ),
                        roomState.getValue("series_skip_rules").single(),
                    )
                    assertEquals(
                        listOf(
                            "str:shelf-a", "str:Ab Shelf", "str:shelf note", "int:1", "int:0", "null", "int:19", "int:20", "int:0",
                        ),
                        roomState.getValue("shelves").single(),
                    )
                    assertEquals(
                        listOf(
                            "str:shelf-a", "str:nhentai", "str:new-fav", "str:https://example.invalid/shelf", "str:COMIC",
                            "str:Shelf Comic", "str:", "int:0", "int:21", "int:0", "null", "null", "null",
                        ),
                        roomState.getValue("shelf_items").single(),
                    )
                    assertEquals(
                        listOf("str:nhentai", "str:new-fav", "str:[{\"slug\":\"elf\",\"label\":\"精灵\",\"namespace\":\"\",\"url\":\"\",\"count\":null}]", "int:25"),
                        roomState.getValue("media_author_overrides").single(),
                    )
                    assertEquals(
                        listOf("str:nhentai", "str:new-fav", "str:[{\"slug\":\"maid\",\"label\":\"女仆\",\"namespace\":\"\",\"url\":\"\",\"count\":null}]", "int:27"),
                        roomState.getValue("media_tag_overrides").single(),
                    )
                    assertEquals(
                        listOf(
                            "int:1", "str:nhentai", "str:new-r", "str:New Read", "str:NOVEL",
                            "int:31", "int:5000", "int:3",
                        ),
                        roomState.getValue("reading_sessions").single(),
                    )
                    assertEquals(
                        listOf(
                            "int:1", "str:nhentai", "str:new-r", "str:ch-1", "str:Chapter 1", "int:2", "int:5",
                            "int:10", "int:20", "str:ex", "str:note", "str:#ff0000", "int:41", "int:42",
                        ),
                        roomState.getValue("novel_annotations").single(),
                    )
                    val downloadRow = roomState.getValue("download_items").single()
                    assertEquals("str:dl-1", downloadRow[0])
                    assertEquals("str:COMIC", downloadRow[6])
                    assertEquals("str:QUEUED", downloadRow[7])
                    assertEquals("null", downloadRow[8])
                    assertEquals("real:0.5", downloadRow[10])
                    assertEquals("str:[1,3]", downloadRow[15])
                    assertEquals("null", downloadRow[16])
                    assertEquals("null", downloadRow[21])
                    assertEquals("int:51", downloadRow[22])
                    assertEquals("int:1", downloadRow[24])
                    assertEquals("str:[]", downloadRow[26])
                    assertEquals(
                        listOf(
                            "str:nhentai", "real:1.5", "real:3.0", "int:15", "int:20",
                            "str:1080p", "int:1", "int:0", "int:250",
                        ),
                        roomState.getValue("playback_preferences").single(),
                    )
                    assertEquals(
                        listOf(
                            "str:nhentai", "str:elf", "str:精灵", "str:https://example.invalid/tag",
                            "str:TAG", "int:0", "int:61", "null", "null", "null",
                        ),
                        roomState.getValue("tag_subscriptions").single(),
                    )
                    assertEquals(
                        listOf(
                            "str:nhentai", "str:series-1", "str:Series Title", "str:https://example.invalid/series",
                            "str:", "int:63", "int:63", "str:[\"ch-1\"]", "int:0", "null", "null",
                        ),
                        roomState.getValue("series_follows").single(),
                    )
                    assertEquals(
                        listOf(
                            "str:TAG_SUBSCRIPTION:nhentai:elf:nhentai:new-fav", "str:TAG_SUBSCRIPTION",
                            "str:nhentai:elf", "str:nhentai:new-fav", "int:63",
                        ),
                        roomState.getValue("inbox_dismissed").single(),
                    )
                    assertEquals(
                        listOf("str:nhentai", "str:spoiler", "int:73"),
                        roomState.getValue("blocked_terms").single(),
                    )
                    assertEquals(
                        listOf(
                            "int:1", "str:restore-1", "int:75",
                            "str:{\"theme\":\"dark\"}", "str:{\"nhentai\":\"zh\"}",
                        ),
                        roomState.getValue("backup_restore_journal").single(),
                    )
                    assertEquals(
                        listOf("str:", "str:elf", "str:BUILTIN", "str:精灵", "str:intro text", "int:77"),
                        roomState.getValue("tag_translations").single(),
                    )
                    assertEquals(
                        listOf(
                            "str:local-1", "str:Local Title", "str:Local Author", "str:Local Series",
                            "str:zh", "null", "int:3", "int:81",
                        ),
                        roomState.getValue("local_media_metadata").single(),
                    )
                    assertEquals(
                        listOf(
                            "str:nhentai", "str:new-r", "str:LTR", "str:ORIGINAL", "str:FIRST", "int:5",
                            "int:1", "int:1", "int:0", "int:1", "int:1", "int:70", "str:SEPIA", "int:60",
                            "int:1", "int:90", "int:2", "int:0", "int:3", "str:CLASSIC", "int:4", "int:1",
                            "int:0", "str:OBSIDIAN", "str:SLIDE", "null",
                        ),
                        roomState.getValue("reader_preferences").single(),
                    )
                    assertEquals(
                        listOf(
                            "str:nhentai", "str:new-fav",
                            "str:[{\"slug\":\"elf\",\"label\":\"精灵\",\"namespace\":\"\",\"url\":\"\",\"count\":null}]",
                            "str:[]", "int:83",
                        ),
                        roomState.getValue("media_tag_cache").single(),
                    )
                    assertEquals(
                        listOf(
                            "str:in-1", "str:SAVED_SEARCH", "str:ss-1", "str:Saved One",
                            "str:nhentai", "str:new-fav", "str:$inboxJson", "int:87", "int:0",
                        ),
                        roomState.getValue("update_inbox").single(),
                    )
                    assertEquals(
                        listOf(
                            "str:ss-1", "str:Saved One", "str:orbit", "str:ALL", "str:$savedSiteIdsJson",
                            "null", "str:NEWEST", "str:ALL", "str:$savedFiltersJson", "int:85", "null", "str:[]",
                        ),
                        roomState.getValue("saved_searches").single(),
                    )
                    assertEquals(
                        listOf(
                            "str:smart-1", "str:AB", "str:UNFINISHED", "null", "null", "int:0", "int:89", "str:",
                        ),
                        roomState.getValue("smart_shelves").single(),
                    )

                    val fts = "SELECT target_id FROM library_search_fts WHERE library_search_fts MATCH 'orbit' ORDER BY target_id"
                    val roomHits = roomCopy.query(fts)
                    assertEquals(roomHits, rustCopy.query(fts))
                    assertTrue(roomHits.any { it.firstOrNull() == "new-fav" })
                    assertTrue(roomHits.any { it.firstOrNull() == "seed-fav" })
                    val readFts = "SELECT media_id FROM library_search_fts WHERE library_search_fts MATCH 'read' ORDER BY media_id"
                    val readHits = roomCopy.query(readFts)
                    assertEquals(readHits, rustCopy.query(readFts))
                    assertTrue(readHits.any { it.firstOrNull() == "new-r" })
                }
            }
        } finally {
            listOf(seedName, roomName, rustName).forEach { context.deleteDatabase(it) }
        }
    }

    @Test
    fun non_portable_datastore_keys_roundtrip_with_non_default_values() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.filesDir, "p4-prefs-extra-${System.nanoTime()}.preferences_pb")
        file.delete()
        try {
            runBlocking {
                val writerScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
                val store = PreferenceDataStoreFactory.create(scope = writerScope) { file }
                try {
                    // favorites_group_mode is written by DownloadSettingsStore via Keys.FAVORITES_GROUP_MODE.
                    store.updateData { it.toMutablePreferences().apply { set(SettingsKeys.FAVORITES_GROUP_MODE, "SITE") } }
                    // discovery_scope/interest are kotlinx-serializable values written by DiscoverySettings.
                    val scope = DiscoveryScope(SiteId.NHENTAI, MediaKind.COMIC)
                    val interest = DiscoveryInterest(
                        scope = scope,
                        sectionId = "section-7",
                        tag = TagRef("elf", "精灵"),
                        enabled = false,
                    )
                    val discoveryJson = Json { encodeDefaults = true; ignoreUnknownKeys = true; coerceInputValues = true }
                    store.updateData {
                        it.toMutablePreferences().apply {
                            set(stringPreferencesKey("discovery_scope"), discoveryJson.encodeToString(DiscoveryScope.serializer(), scope))
                            set(stringPreferencesKey("discovery_interest"), discoveryJson.encodeToString(DiscoveryInterest.serializer(), interest))
                        }
                    }
                } finally {
                    writerScope.cancel()
                }
            }
            runBlocking {
                val readerScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
                val reopened = PreferenceDataStoreFactory.create(scope = readerScope) { file }
                try {
                    val prefs = reopened.data.first()
                    assertEquals("SITE", prefs[SettingsKeys.FAVORITES_GROUP_MODE])
                    val scopeJson = prefs[stringPreferencesKey("discovery_scope")]
                    val interestJson = prefs[stringPreferencesKey("discovery_interest")]
                    assertTrue(scopeJson!!.contains("\"siteId\":\"nhentai\"") && scopeJson.contains("\"kind\":\"COMIC\""))
                    assertTrue(interestJson!!.contains("\"sectionId\":\"section-7\""))
                    assertTrue(interestJson.contains("\"enabled\":false"))
                    assertTrue(interestJson.contains("\"slug\":\"elf\""))
                } finally {
                    readerScope.cancel()
                }
            }
        } finally {
            file.delete()
        }
    }

    /**
     * P4 step 6 device drill: after the cutover maintenance window Rust is the single writer.
     * Room stays open for reads and subscription refreshes (RustCommitNotifier); a restart
     * reopens Room and sees every post-cutover favorite and watch progress. Room never writes
     * the same database after the cutover (no RoomTransactionRunner writes and no Room DAO
     * writes in this test).
     */
    @Test
    fun cutover_drill_rust_writer_refreshes_room_subscriptions_and_restart_consistent() {
        assumeTrue(
            "requires -Praven.rustPlugins=true -Praven.rustSqlite=true",
            BuildConfig.RUST_PLUGINS && BuildConfig.RUST_SQLITE,
        )
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "p4-cutover-drill-${System.nanoTime()}.db"
        val file = context.getDatabasePath(name)
        context.deleteDatabase(name)
        try {
            // Pre-cutover world: Room creates the schema and one seed favorite, then closes.
            runBlocking {
                val room = Room.databaseBuilder(context, RavenDatabase::class.java, name).build()
                try {
                    FavoriteRepository(room.favoriteDao(), TestRoomTransactionRunner(room)).add(
                        FavoriteItem(
                            siteId = SiteId.NHENTAI,
                            targetId = "pre-cutover",
                            kind = FavoriteKind.COMIC,
                            title = "Before Cutover",
                            url = "https://example.invalid/pre",
                            addedAt = 1,
                        ),
                    )
                } finally {
                    room.close()
                }
            }

            // Maintenance-window step (journaled, idempotent procedure).
            assertEquals(DatabaseCutover.Phase.SWITCHED, DatabaseCutover(file).run().phase)

            // Cutover world: Rust is the single writer; Room stays open for reads/subscriptions.
            NativeSqliteConnection.openForCutover(file.absolutePath).use { rust ->
                val room = Room.databaseBuilder(context, RavenDatabase::class.java, name).build()
                try {
                    val notifier = RustCommitNotifier(room)
                    val runner = RustConnectionTransactionRunner(rust, notifier::notifyCommitted)
                    val favorites = FavoriteRepository(transactionRunner = runner, clock = { 9L })
                    val history = HistoryRepository(transactionRunner = runner)
                    val roomReader = FavoriteRepository(room.favoriteDao(), TestRoomTransactionRunner(room))
                    runBlocking {
                        val flow = favorites.observeAll().produceIn(this)
                        val roomFlow = roomReader.observeAll().produceIn(this)
                        try {
                            val initial = withTimeout(15_000) { flow.receive() }
                            assertEquals(listOf("pre-cutover"), initial.map { it.targetId })
                            assertEquals(initial, withTimeout(15_000) { roomFlow.receive() })

                            val invalidated = java.util.concurrent.CopyOnWriteArrayList<Set<String>>()
                            val observer = object : InvalidationTracker.Observer("favorites") {
                                override fun onInvalidated(tables: Set<String>) {
                                    invalidated.add(tables.toSet())
                                }
                            }
                            room.invalidationTracker.addObserver(observer)
                            try {
                                favorites.add(
                                    FavoriteItem(
                                        siteId = SiteId.NHENTAI,
                                        targetId = "post-cutover",
                                        kind = FavoriteKind.COMIC,
                                        title = "After Cutover",
                                        url = "https://example.invalid/post",
                                        addedAt = 2,
                                    ),
                                )
                                val updated = withTimeout(15_000) { flow.receive() }
                                assertEquals(updated, withTimeout(15_000) { roomFlow.receive() })
                                assertEquals(
                                    listOf("post-cutover", "pre-cutover"),
                                    updated.map { it.targetId }.sorted(),
                                )
                            } finally {
                                room.invalidationTracker.removeObserver(observer)
                            }

                            history.saveWatchProgress(
                                WatchProgress(
                                    siteId = SiteId.R34V,
                                    mediaId = "after-cutover-w",
                                    url = "https://example.invalid/w",
                                    title = "Watch After",
                                    positionMs = 500,
                                    durationMs = 2_000,
                                    updatedAt = 3,
                                ),
                            )
                            assertEquals(
                                "Watch After",
                                history.getWatchProgress(SiteId.R34V, "after-cutover-w")?.title,
                            )
                            assertTrue(
                                "expected an invalidation carrying favorites, got $invalidated",
                                invalidated.any { it.contains("favorites") },
                            )
                        } finally {
                            roomFlow.cancel()
                            flow.cancel()
                        }
                    }
                } finally {
                    room.close()
                }
            }

            // Restart: a fresh Room instance reads everything committed after the cutover.
            runBlocking {
                val restarted = Room.databaseBuilder(context, RavenDatabase::class.java, name).build()
                try {
                    val tx = TestRoomTransactionRunner(restarted)
                    val favorites = FavoriteRepository(restarted.favoriteDao(), tx).observeAll().first()
                    assertEquals(
                        listOf("post-cutover", "pre-cutover"),
                        favorites.map { it.targetId }.sorted(),
                    )
                    val history = HistoryRepository(
                        restarted.watchProgressDao(),
                        restarted.readingProgressDao(),
                        tx,
                    )
                    assertEquals(
                        "Watch After",
                        history.getWatchProgress(SiteId.R34V, "after-cutover-w")?.title,
                    )
                } finally {
                    restarted.close()
                }
            }
        } finally {
            context.deleteDatabase(name)
            File(file.parentFile, "$name.cutover-journal").delete()
        }
    }

    @Test
    fun cutover_reads_and_reactive_flows_work_after_room_is_closed() {
        assumeTrue(
            "requires -Praven.rustPlugins=true -Praven.rustSqlite=true",
            BuildConfig.RUST_PLUGINS && BuildConfig.RUST_SQLITE,
        )
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "p4-room-closed-reads-${System.nanoTime()}.db"
        val file = context.getDatabasePath(name)
        context.deleteDatabase(name)
        try {
            val bootstrap = Room.databaseBuilder(context, RavenDatabase::class.java, name).build()
            val favoriteDao = bootstrap.favoriteDao()
            val watchDao = bootstrap.watchProgressDao()
            val readingDao = bootstrap.readingProgressDao()
            runBlocking {
                FavoriteRepository(favoriteDao, TestRoomTransactionRunner(bootstrap)).add(
                    FavoriteItem(
                        siteId = SiteId.NHENTAI,
                        targetId = "seed-closed",
                        kind = FavoriteKind.COMIC,
                        title = "Before Close",
                        url = "https://example.invalid/seed",
                        addedAt = 1,
                    ),
                )
            }
            // Close Room completely before Rust takes over both reads and writes.
            bootstrap.close()
            assertEquals(DatabaseCutover.Phase.SWITCHED, DatabaseCutover(file).run().phase)

            NativeSqliteConnection.openForCutover(file.absolutePath).use { rust ->
                val runner = RustConnectionTransactionRunner(rust)
                val favorites = FavoriteRepository(favoriteDao, runner, clock = { 10L })
                val history = HistoryRepository(watchDao, readingDao, runner)
                runBlocking {
                    val flow = favorites.observeAll().produceIn(this)
                    try {
                        val initial = withTimeout(15_000) { flow.receive() }
                        assertEquals(listOf("seed-closed"), initial.map { it.targetId })

                        favorites.add(
                            FavoriteItem(
                                siteId = SiteId.NHENTAI,
                                targetId = "after-close",
                                kind = FavoriteKind.COMIC,
                                title = "After Close",
                                url = "https://example.invalid/after",
                                addedAt = 2,
                            ),
                        )
                        val updated = withTimeout(15_000) { flow.receive() }
                        assertEquals(
                            listOf("after-close", "seed-closed"),
                            updated.map { it.targetId }.sorted(),
                        )

                        history.saveWatchProgress(
                            WatchProgress(
                                siteId = SiteId.R34V,
                                mediaId = "closed-w1",
                                url = "https://example.invalid/w1",
                                title = "Watch Closed",
                                positionMs = 900,
                                durationMs = 5_000,
                                updatedAt = 3,
                            ),
                        )
                        assertEquals(
                            "Watch Closed",
                            history.getWatchProgress(SiteId.R34V, "closed-w1")?.title,
                        )
                    } finally {
                        flow.cancel()
                    }
                }
            }
        } finally {
            context.deleteDatabase(name)
            File(file.parentFile, "$name.cutover-journal").delete()
        }
    }

    /**
     * P4 op 566: in a cutover build the app wires [DatabaseTransactionRunner] to the Rust
     * connection and bootstraps the schema there; resolving the runner and running a read must
     * never open the Room [RavenDatabase].
     */
    @Test
    fun cutover_app_never_opens_room_database() {
        assumeTrue(
            "requires -Praven.rustPlugins=true -Praven.rustSqlite=true",
            BuildConfig.RUST_PLUGINS && BuildConfig.RUST_SQLITE,
        )
        val koin = GlobalContext.get()
        val runner = koin.get<DatabaseTransactionRunner>()
        assertTrue(
            "cutover must wire the Rust runner",
            runner is RustConnectionTransactionRunner,
        )
        runBlocking {
            val repository = koin.get<FavoriteRepository>()
            repository.isFavorite(SiteId.R34V, FavoriteKind.COMIC, "cutover-check")
        }
        assertNull(
            "cutover app must not register Room RavenDatabase in production DI",
            koin.getOrNull<RavenDatabase>(),
        )
    }
}
