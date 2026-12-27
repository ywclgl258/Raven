package com.raven.app.core.media.download

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.dao.DownloadItemDao
import com.raven.app.core.database.dao.DownloadRetentionDao
import com.raven.app.core.database.dao.FavoriteDao
import com.raven.app.core.database.dao.ImageFavoriteDao
import com.raven.app.core.database.dao.PageBookmarkDao
import com.raven.app.core.database.dao.PlaybackPreferencesDao
import com.raven.app.core.database.dao.ReaderPreferencesDao
import com.raven.app.core.database.dao.ReadingProgressDao
import com.raven.app.core.database.dao.ShelfDao
import com.raven.app.core.database.dao.ShelfItemDao
import com.raven.app.core.database.dao.SmartShelfDao
import com.raven.app.core.database.dao.TimeBookmarkDao
import com.raven.app.core.database.dao.WatchProgressDao
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.database.entity.FavoriteEntity
import com.raven.app.core.database.entity.ImageFavoriteEntity
import com.raven.app.core.database.entity.PageBookmarkEntity
import com.raven.app.core.database.entity.PlaybackPreferencesEntity
import com.raven.app.core.database.entity.ReaderPreferencesEntity
import com.raven.app.core.database.entity.ReadingProgressEntity
import com.raven.app.core.database.entity.ShelfEntity
import com.raven.app.core.database.entity.ShelfItemEntity
import com.raven.app.core.database.entity.SmartShelfEntity
import com.raven.app.core.database.entity.TimeBookmarkEntity
import com.raven.app.core.database.entity.WatchProgressEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.model.OfflineAutoCleanupPolicy
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.ShelfDaos
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.media.TestMediaFixtures
import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.media.storage.deleteLocalBookCompletely
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.WatchProgress
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import com.raven.app.core.media.storage.removeVideoSidecar
import com.raven.app.core.media.storage.videoSidecarFile
import com.raven.app.core.media.storage.writeVideoSidecar

class CleanupAndStorageFixesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val unusedRetention = DownloadRetentionDao { _, _, _, _, _, _ -> error("Retention is disabled") }

    private fun testPreferences(): PreferencesRepository {
        val state = MutableStateFlow(emptyPreferences())
        val store = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = state
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                val updated = transform(state.value)
                state.value = updated
                return updated
            }
        }
        val settingsStore = SettingsDataStore(store)
        val noOpPlaybackDao = Proxy.newProxyInstance(
            PlaybackPreferencesDao::class.java.classLoader,
            arrayOf(PlaybackPreferencesDao::class.java),
        ) { _, method, _ ->
            if (method.returnType == Flow::class.java) flowOf<PlaybackPreferencesEntity?>(null) else null
        } as PlaybackPreferencesDao
        val noOpReaderDao = Proxy.newProxyInstance(
            ReaderPreferencesDao::class.java.classLoader,
            arrayOf(ReaderPreferencesDao::class.java),
        ) { _, method, _ ->
            if (method.returnType == Flow::class.java) flowOf<ReaderPreferencesEntity?>(null) else null
        } as ReaderPreferencesDao
        return PreferencesRepository(settingsStore, noOpPlaybackDao, noOpReaderDao)
    }

    private fun dummyCoordinator(): DownloadCoordinator =
        sun.misc.Unsafe::class.java.getDeclaredField("theUnsafe")
            .apply { isAccessible = true }
            .get(null)
            .let { unsafe ->
                unsafe.javaClass
                    .getMethod("allocateInstance", Class::class.java)
                    .invoke(unsafe, DownloadCoordinator::class.java) as DownloadCoordinator
            }

    private fun comicDownload(
        id: String,
        mediaId: String,
        updatedAt: Long,
        localPath: String,
        pinnedKeep: Boolean = false,
        siteId: String = SiteId.JMCOMIC.value,
    ) = DownloadItemEntity(
        id = id,
        siteId = siteId,
        mediaId = mediaId,
        url = "https://example.test/$mediaId",
        title = mediaId,
        coverUrl = "",
        kind = DownloadKind.COMIC,
        status = DownloadStatus.COMPLETED,
        quality = null,
        groupName = "",
        progressFraction = 1f,
        completedUnits = 10,
        totalUnits = 10,
        downloadedBytes = 1024L,
        totalBytes = 1024L,
        selectedPages = emptyList(),
        errorCategory = null,
        errorMessage = null,
        retryAtEpochMs = null,
        priority = 0,
        storageLocation = StorageLocation.SHARED,
        localPath = localPath,
        createdAt = updatedAt,
        updatedAt = updatedAt,
        pinnedKeep = pinnedKeep,
    )

    private fun progressFor(
        item: DownloadItemEntity,
        kind: MediaKind = MediaKind.SERIAL_COMIC,
        seriesId: String? = null,
    ) = ReadingProgressEntity(
        siteId = item.siteId,
        mediaId = item.mediaId,
        url = item.url,
        title = item.title,
        coverUrl = "",
        kind = kind,
        currentPage = 10,
        totalPages = 10,
        scrollOffsetPx = 0,
        updatedAt = item.updatedAt,
        completed = true,
        seriesId = seriesId,
    )

    @Test
    fun manualCleanupRechecksOpenReadersPlayingVideosPinsAndStorageRoots() = runBlocking {
        val comic = comicDownload("reader", "chapter", 1L, "/original")
        val video = comicDownload("video:720p", "video", 2L, "/original").copy(kind = DownloadKind.VIDEO)
        val latePin = comicDownload("pin", "pinned", 3L, "/original")
        val moved = comicDownload("moved", "moved", 4L, "/original")
        val audio = comicDownload("audio", "tracks", 5L, "/original").copy(kind = DownloadKind.AUDIO)
        val dao = InMemoryDownloadDao(listOf(comic, video, latePin, moved, audio), emptyList())
        val readers = ActiveReaderSessions()
        val attempts = mutableListOf<Pair<String, String>>()
        val playing = mutableSetOf<String>()
        val cleanup = OfflineAutoCleanup(
            dao, testPreferences(), dummyCoordinator(),
            activeMediaKeys = { readers.keys() + playing },
            readingProgressDao = InMemoryReadingProgressDao(),
            retentionDao = unusedRetention,
            deleteAction = { id, root ->
                attempts += id to root
                dao.deleteById(id)
            },
        )

        val closeReader = readers.register { setOf("${comic.siteId}:${comic.mediaId}") }
        playing += "${video.siteId}:${video.mediaId}"
        playing += "${audio.siteId}:${audio.mediaId}"
        dao.setPinnedKeep(latePin.id, true)
        dao.upsert(moved.copy(localPath = "/migrated"))

        try {
            assertFalse(cleanup.deleteManually(comic.id, includePinned = true))
            assertFalse(cleanup.deleteManually(video.id, includePinned = true))
            assertFalse(cleanup.deleteManually(latePin.id, includePinned = false))
            assertFalse(cleanup.deleteManually(audio.id, includePinned = false, expected = audio.toDomain()))
            playing.clear()
            val replacement = audio.copy(createdAt = 6L, updatedAt = 6L)
            dao.upsert(replacement)
            assertFalse(cleanup.deleteManually(audio.id, includePinned = false, expected = audio.toDomain()))
            assertFalse(cleanup.deleteManually(moved.id, includePinned = false, expected = moved.toDomain()))
            assertTrue(cleanup.deleteManually(audio.id, includePinned = false, expected = replacement.toDomain()))
            assertTrue(cleanup.deleteManually(moved.id, includePinned = false))
            assertTrue(cleanup.deleteManually(latePin.id, includePinned = true))
            assertEquals(listOf(audio.id to "/original", moved.id to "/migrated", latePin.id to "/original"), attempts)
        } finally {
            closeReader()
        }
    }

    @Test
    fun cleanupPropagatesCancellationAndCountsFailedDeletesWithoutBlockingOtherItems() = runBlocking {
        val items = listOf("first", "second").map { comicDownload(it, it, 1L, "") }
        val dao = InMemoryDownloadDao(initial = items, ageCandidates = items)
        val prefs = testPreferences().apply { downloads.setOfflineCleanup(OfflineAutoCleanupPolicy.WEEK) }
        var cancel = true
        val attempts = mutableListOf<String>()
        val cleanup = OfflineAutoCleanup(
            dao, prefs, dummyCoordinator(),
            readingProgressDao = InMemoryReadingProgressDao(),
            retentionDao = unusedRetention,
            deleteAction = { id, _ ->
                attempts += id
                if (cancel) throw CancellationException("cancel cleanup")
                if (id == items.first().id) throw IOException("unavailable")
                dao.deleteById(id)
            },
        )
        try {
            cleanup.run()
            throw AssertionError("Cleanup must propagate cancellation")
        } catch (expected: CancellationException) {
            assertEquals(listOf(items.first().id), attempts)
        }
        cancel = false
        attempts.clear()
        cleanup.run()
        assertEquals(items.map { it.id }, attempts)
        assertEquals(listOf(items.first()), dao.getAll())
        assertEquals("Download deletion failures in this cleanup run: 1", RavenLog.errors().last { it.tag == "OfflineAutoCleanup" }.message)
    }

    @Test
    fun `offline auto cleanup protects pinnedKeep, passes sourceRoot, and enforces series retention and autoDeleteRead`() =
        runBlocking {
            val prefs = testPreferences()
            prefs.downloads.setOfflineCleanup(OfflineAutoCleanupPolicy.WEEK)
            prefs.downloads.setSeriesRetentionMaxChapters(2)
            prefs.downloads.setAutoDeleteReadChapters(true)

            val now = 100L * 86_400_000L
            val oldRoot = "/storage/emulated/0/Raven"
            val privateRoot = "/data/user/0/com.raven.app/files"

            // Series S1 has 4 chapters: ch1 (oldest, pinned!), ch2 (old), ch3 (recent), ch4 (newest)
            val ch1Pinned = comicDownload("jmcomic:s1:ch1", "s1:ch1", now - 10_000L, oldRoot, pinnedKeep = true)
            val ch2Excess = comicDownload("jmcomic:s1:ch2", "s1:ch2", now - 8_000L, oldRoot, pinnedKeep = false)
            val ch3Kept = comicDownload("jmcomic:s1:ch3", "s1:ch3", now - 4_000L, privateRoot, pinnedKeep = false)
            val ch4Newest = comicDownload("jmcomic:s1:ch4", "s1:ch4", now - 1_000L, privateRoot, pinnedKeep = false)

            // Read chapter (autoDeleteReadChapters) + pinned read chapter (must be kept!)
            val readCh = comicDownload("jmcomic:s2:ch1", "s2:ch1", now - 2_000L, oldRoot, pinnedKeep = false)
            val readPinnedCh = comicDownload("jmcomic:s2:ch2", "s2:ch2", now - 3_000L, oldRoot, pinnedKeep = true)

            // Age-expired item returned by autoCleanupCandidates (including a pinned one to verify Kotlin guard)
            val agedItem = comicDownload("nhentai:aged-1", "aged-1", now - 20L * 86_400_000L, oldRoot, pinnedKeep = false, siteId = SiteId.NHENTAI.value)
            val agedPinned = comicDownload("nhentai:aged-pin", "aged-pin", now - 20L * 86_400_000L, oldRoot, pinnedKeep = true, siteId = SiteId.NHENTAI.value)

            val dao = InMemoryDownloadDao(
                initial = listOf(ch1Pinned, ch2Excess, ch3Kept, ch4Newest, readCh, readPinnedCh, agedItem, agedPinned),
                ageCandidates = listOf(agedItem, agedPinned),
            )
            val readingDao = InMemoryReadingProgressDao(
                listOf(progressFor(readCh, seriesId = "s2"), progressFor(readPinnedCh, seriesId = "s2")),
            )

            val deletedCalls = mutableListOf<Pair<String, String>>()
            val readers = ActiveReaderSessions()
            val openKeys = mutableSetOf(ch3Kept.id)
            val closeReader = readers.register { openKeys }
            val cleanup = OfflineAutoCleanup(
                dao = dao,
                preferences = prefs,
                downloads = dummyCoordinator(),
                clockMs = { now },
                activeMediaKeys = readers::keys,
                readingProgressDao = readingDao,
                retentionDao = DownloadRetentionDao { siteId, seriesId, id, _, _, keepCount ->
                    assertEquals(ch2Excess.siteId, siteId)
                    assertEquals("s1", seriesId)
                    assertEquals(ch2Excess.id, id)
                    assertEquals(2, keepCount)
                    true
                },
                deleteAction = { id, sourceRoot ->
                    deletedCalls += id to sourceRoot
                    dao.deleteById(id)
                    if (id == agedItem.id) openKeys.add(readCh.id)
                },
            )

            val previewIds = cleanup.preview().map { it.id }.toSet()
            assertEquals(setOf(agedItem.id, ch2Excess.id, readCh.id), previewIds)

            cleanup.run()
            assertTrue(dao.getById(readCh.id) != null)
            assertFalse(readCh.id in cleanup.preview().map { it.id })
            closeReader()
            assertTrue(readCh.id in cleanup.preview().map { it.id })
            cleanup.run()

            // Verify exact deleted IDs and that sourceRoot was passed verbatim!
            assertEquals(
                mapOf(
                    agedItem.id to oldRoot,
                    ch2Excess.id to oldRoot,
                    readCh.id to oldRoot,
                ),
                deletedCalls.toMap(),
            )
            // Verify all pinnedKeep items and newest N chapters survived
            assertTrue(dao.getById(ch1Pinned.id) != null)
            assertTrue(dao.getById(readPinnedCh.id) != null)
            assertTrue(dao.getById(agedPinned.id) != null)
            assertTrue(dao.getById(ch3Kept.id) != null)
            assertTrue(dao.getById(ch4Newest.id) != null)
        }

    @Test
    fun finishedChapterCleanupRequiresSerialEvidenceAndRechecksOnlyTheCandidate() = runBlocking {
        val legacy = comicDownload("legacy", "opaque-chapter", 1, "/private")
        val composite = comicDownload("composite", "series:ch2", 2, "/private")
        val moved = comicDownload("moved", "chapter-3", 3, "/private")
        val standalone = comicDownload("standalone", "namespace:book", 4, "/private")
        val photo = comicDownload("photo", "photo", 5, "/private").copy(kind = DownloadKind.PHOTO)
        val parent = comicDownload("parent", "series", 6, "/private")
        val unknownSerial = comicDownload("unknown-serial", "unlinked", 7, "/private")
        val unfinished = comicDownload("unfinished", "chapter-4", 8, "/private")
        val dao = InMemoryDownloadDao(
            listOf(legacy, composite, moved, standalone, photo, parent, unknownSerial, unfinished),
            ageCandidates = emptyList(),
        )
        val reads = InMemoryReadingProgressDao(
            listOf(
                progressFor(legacy, MediaKind.COMIC, seriesId = "series"),
                progressFor(composite),
                progressFor(moved, seriesId = "series"),
                progressFor(standalone, MediaKind.COMIC),
                progressFor(photo, MediaKind.PHOTO, seriesId = "series"),
                progressFor(parent, seriesId = parent.mediaId),
                progressFor(unknownSerial),
                progressFor(unfinished, seriesId = "series").copy(completed = false),
            ),
        )
        val deleted = mutableListOf<String>()
        val cleanup = OfflineAutoCleanup(
            dao = dao,
            preferences = testPreferences().apply { downloads.setAutoDeleteReadChapters(true) },
            downloads = dummyCoordinator(),
            readingProgressDao = reads,
            retentionDao = unusedRetention,
            deleteAction = { id, _ ->
                deleted += id
                dao.deleteById(id)
                if (id == legacy.id) dao.upsert(moved.copy(localPath = "/migrated"))
            },
        )

        assertEquals(listOf(legacy.id, composite.id, moved.id), cleanup.preview().map { it.id })
        cleanup.run()

        assertEquals(listOf(legacy.id, composite.id), deleted)
        assertEquals("/migrated", dao.getById(moved.id)?.localPath)
        assertEquals(2, dao.fullReads)
        assertEquals(2, reads.fullReads)
    }

    @Test
    fun `deleteLocalBookCompletely clears favorites, image favorites, page and time bookmarks, shelves, and history`() =
        runBlocking {
            val dispatchers = DefaultAppDispatchers()
            val importer = LocalLibraryImporter(
                context = null,
                rootDir = tempFolder.newFolder("cleanup-local-lib"),
                dispatchers = dispatchers,
                requireAndroidImageDecoder = false,
                freeSpaceProvider = { 10L * 1024L * 1024L * 1024L },
            )
            val zipOut = ByteArrayOutputStream()
            ZipOutputStream(zipOut).use { zip ->
                zip.putNextEntry(ZipEntry("01.png"))
                zip.write(TestMediaFixtures.validPng("local-cleanup"))
                zip.closeEntry()
            }
            val imported = importer.importArchiveStream("Local Comic", ByteArrayInputStream(zipOut.toByteArray()))
            val otherId = "b".repeat(64)

            val tx = object : DatabaseTransactionRunner {
                override suspend fun <R> invoke(block: suspend () -> R): R = block()
            }
            val shelfDao = InMemoryShelfDao()
            val shelfItemDao = InMemoryShelfItemDao()
            val smartShelfDao = Proxy.newProxyInstance(
                SmartShelfDao::class.java.classLoader,
                arrayOf(SmartShelfDao::class.java),
            ) { _, method, _ ->
                if (method.returnType == Flow::class.java) flowOf(emptyList<SmartShelfEntity>()) else emptyList<SmartShelfEntity>()
            } as SmartShelfDao
            val watchDao = InMemoryWatchProgressDao()
            val readingDao = InMemoryReadingProgressDao()
            val favoriteDao = InMemoryFavoriteDao()
            val downloadDao = InMemoryDownloadDao(emptyList(), emptyList())
            val shelves = ShelfRepository(
                daos = ShelfDaos(
                    shelfDao = shelfDao,
                    shelfItemDao = shelfItemDao,
                    smartShelfDao = smartShelfDao,
                    watchProgressDao = watchDao,
                    readingProgressDao = readingDao,
                    favoriteDao = favoriteDao,
                    downloadItemDao = downloadDao,
                ),
                transactionRunner = tx,
            )
            val history = HistoryRepository(watchDao, readingDao, tx)
            val favorites = FavoriteRepository(favoriteDao, tx)
            val pageBmDao = InMemoryPageBookmarkDao()
            val timeBmDao = InMemoryTimeBookmarkDao()
            val imageFavDao = InMemoryImageFavoriteDao()
            val bookmarks = BookmarkRepository(pageBmDao, timeBmDao, imageFavDao, tx)

            val shelf = shelves.createShelf(name = "My Shelf")
            shelves.addItem(
                shelf.id,
                ShelfItem(
                    shelfId = shelf.id,
                    siteId = SiteId.LOCAL,
                    mediaId = imported.id,
                    url = "ravenlocal://${imported.id}",
                    kind = MediaKind.COMIC,
                    title = "Local Comic",
                ),
            )
            history.saveWatchProgress(WatchProgress(SiteId.LOCAL, imported.id, "ravenlocal://${imported.id}", "Local", "", 1000L, 5000L, 100L))
            history.saveReadingProgress(ReadingProgress(SiteId.LOCAL, imported.id, "ravenlocal://${imported.id}", "Local", "", MediaKind.COMIC, 1, 1, 0, 100L))
            favorites.add(
                FavoriteItem(
                    siteId = SiteId.LOCAL,
                    targetId = imported.id,
                    kind = FavoriteKind.COMIC,
                    title = "Local Comic",
                    url = "ravenlocal://${imported.id}",
                    addedAt = 100L,
                ),
            )
            favorites.add(
                FavoriteItem(
                    siteId = SiteId.LOCAL,
                    targetId = otherId,
                    kind = FavoriteKind.COMIC,
                    title = "Other Comic",
                    url = "ravenlocal://$otherId",
                    addedAt = 100L,
                ),
            )
            bookmarks.savePageBookmark(
                PageBookmark(
                    id = "pbm1",
                    siteId = SiteId.LOCAL,
                    mediaId = imported.id,
                    url = "ravenlocal://${imported.id}",
                    title = "Local",
                    page = 1,
                    totalPages = 1,
                    note = "note",
                    createdAt = 100L,
                ),
            )
            bookmarks.saveTimeBookmark(
                TimeBookmark(
                    id = "tbm1",
                    siteId = SiteId.LOCAL,
                    mediaId = imported.id,
                    url = "ravenlocal://${imported.id}",
                    title = "Local",
                    positionMs = 500L,
                    label = "mark",
                    createdAt = 100L,
                ),
            )
            bookmarks.saveImageFavorite(
                ImageFavorite(
                    id = "img1",
                    siteId = SiteId.LOCAL,
                    mediaId = imported.id,
                    mediaTitle = "Local",
                    pageUrl = "ravenlocal://${imported.id}/1",
                    imageUrl = "file:///1.png",
                    pageIndex = 1,
                    addedAt = 100L,
                ),
            )
            bookmarks.saveImageFavorite(
                ImageFavorite(
                    id = "img-other",
                    siteId = SiteId.LOCAL,
                    mediaId = otherId,
                    mediaTitle = "Other",
                    pageUrl = "ravenlocal://$otherId/1",
                    imageUrl = "file:///2.png",
                    pageIndex = 1,
                    addedAt = 100L,
                ),
            )

            deleteLocalBookCompletely(
                bookId = imported.id,
                localLibraryImporter = importer,
                shelfRepository = shelves,
                historyRepository = history,
                favoriteRepository = favorites,
                bookmarkRepository = bookmarks,
            )

            assertNull(importer.getBook(imported.id))
            assertTrue(shelves.observeContainingShelfIds(SiteId.LOCAL, imported.id).first().isEmpty())
            assertNull(history.getWatchProgress(SiteId.LOCAL, imported.id))
            assertNull(history.getReadingProgress(SiteId.LOCAL, imported.id))
            assertFalse(favorites.isFavorite(SiteId.LOCAL, FavoriteKind.COMIC, imported.id))
            assertTrue(favorites.isFavorite(SiteId.LOCAL, FavoriteKind.COMIC, otherId))
            assertTrue(bookmarks.observePageBookmarks(SiteId.LOCAL, imported.id).first().isEmpty())
            assertTrue(bookmarks.observeTimeBookmarks(SiteId.LOCAL, imported.id).first().isEmpty())
            assertTrue(bookmarks.observeImageFavoritesForMedia(SiteId.LOCAL, imported.id).first().isEmpty())
            assertEquals(1, bookmarks.observeImageFavoritesForMedia(SiteId.LOCAL, otherId).first().size)
        }

    @Test
    fun `storage root manager throws IOException when video sidecar delete fails`() {
        val manager = StorageRootManager(
            context = null,
            settingsDataStore = null,
            privateRootOverride = tempFolder.newFolder("sidecar-del-private"),
            sharedRootOverride = null,
        )
        val layout = manager.ensure(StorageLocation.PRIVATE)
        val record = DiskSidecarRecord(
            kind = DownloadKind.VIDEO,
            siteId = SiteId.R34V,
            mediaId = "vid-1",
            quality = "720p",
            title = "Video 1",
        )
        manager.writeVideoSidecar(record, layout)
        val sidecarFile = manager.videoSidecarFile(SiteId.R34V, "vid-1", "720p", layout)
        assertTrue(sidecarFile.isFile)

        // Normal remove deletes file cleanly
        manager.removeVideoSidecar(SiteId.R34V, "vid-1", "720p")
        assertFalse(sidecarFile.exists())

        // Non-empty directory at sidecar path makes File.delete() return false -> must throw IOException
        sidecarFile.mkdirs()
        File(sidecarFile, "blocker").writeText("lock")
        var threw = false
        try {
            manager.removeVideoSidecar(SiteId.R34V, "vid-1", "720p")
        } catch (_: IOException) {
            threw = true
        }
        assertTrue("removeVideoSidecar must throw IOException when File.delete() returns false", threw)
    }

    // ---- In-memory test DAO fakes ----

    private class InMemoryDownloadDao(
        initial: List<DownloadItemEntity>,
        private val ageCandidates: List<DownloadItemEntity>,
    ) : DownloadItemDao {
        private val map = MutableStateFlow(initial.associateBy { it.id })
        var fullReads = 0
            private set

        override fun observeAll() = map.map { it.values.toList() }
        override fun observeByStatus(status: DownloadStatus) = map.map { it.values.filter { e -> e.status == status } }
        override fun observeByStatuses(statuses: List<DownloadStatus>) = map.map { it.values.filter { e -> e.status in statuses } }
        override fun observeBySite(siteId: String) = map.map { it.values.filter { e -> e.siteId == siteId } }
        override fun observeById(id: String) = map.map { it[id] }
        override fun observeByMedia(siteId: String, mediaId: String) = map.map { it.values.filter { e -> e.siteId == siteId && e.mediaId == mediaId } }
        override fun observeCompletedCount() = map.map { it.values.count { e -> e.status == DownloadStatus.COMPLETED } }
        override suspend fun getById(id: String) = map.value[id]
        override suspend fun getByMedia(siteId: String, mediaId: String) = map.value.values.filter { it.siteId == siteId && it.mediaId == mediaId }
        override suspend fun getAll(): List<DownloadItemEntity> {
            fullReads++
            return map.value.values.toList()
        }
        override suspend fun autoCleanupCandidates(cutoff: Long, hiddenSites: List<String>, downloadId: String?): List<DownloadItemEntity> =
            ageCandidates.mapNotNull { map.value[it.id] }
                .filter { it.siteId !in hiddenSites && (downloadId == null || it.id == downloadId) }
        override suspend fun upsert(entity: DownloadItemEntity) { map.value = map.value + (entity.id to entity) }
        override suspend fun upsertAll(entities: List<DownloadItemEntity>) { map.value = map.value + entities.associateBy { it.id } }
        override suspend fun updateStatus(id: String, status: DownloadStatus, errorCategory: DownloadErrorCategory?, errorMessage: String?, retryAtEpochMs: Long?, updatedAt: Long) = Unit
        override suspend fun updateProgress(id: String, progressFraction: Float, completedUnits: Int, totalUnits: Int, downloadedBytes: Long, totalBytes: Long?, updatedAt: Long) = Unit
        override suspend fun updatePriority(id: String, priority: Int, updatedAt: Long) = Unit
        override suspend fun updateGroupName(id: String, groupName: String, updatedAt: Long) = Unit
        override suspend fun updateLocalPath(id: String, storageLocation: StorageLocation, localPath: String?, updatedAt: Long) = Unit
        override suspend fun deleteById(id: String) { map.value = map.value - id }
        override suspend fun deleteByMedia(siteId: String, mediaId: String) { map.value = map.value.filterValues { !(it.siteId == siteId && it.mediaId == mediaId) } }
        override suspend fun deleteByStatus(status: DownloadStatus) { map.value = map.value.filterValues { it.status != status } }
        override suspend fun deleteAll() { map.value = emptyMap() }
    }

    private class InMemoryReadingProgressDao(initial: List<ReadingProgressEntity> = emptyList()) : ReadingProgressDao {
        private val rows = MutableStateFlow(initial.associateBy { "${it.siteId}:${it.mediaId}" })
        var fullReads = 0
            private set

        override fun observeRecent(limit: Int) = rows.map { it.values.take(limit) }
        override fun observeAll() = rows.map { it.values.toList() }
        override fun observeBySite(siteId: String) = rows.map { it.values.filter { r -> r.siteId == siteId } }
        override fun observeOne(siteId: String, mediaId: String) = rows.map { it["$siteId:$mediaId"] }
        override suspend fun getOne(siteId: String, mediaId: String) = rows.value["$siteId:$mediaId"]
        override suspend fun getAll(): List<ReadingProgressEntity> {
            fullReads++
            return rows.value.values.toList()
        }
        override suspend fun upsert(entity: ReadingProgressEntity) { rows.value = rows.value + ("${entity.siteId}:${entity.mediaId}" to entity) }
        override suspend fun upsertAll(entities: List<ReadingProgressEntity>) { entities.forEach { upsert(it) } }
        override suspend fun delete(siteId: String, mediaId: String) { rows.value = rows.value - "$siteId:$mediaId" }
        override suspend fun deleteBySite(siteId: String) { rows.value = rows.value.filterValues { it.siteId != siteId } }
        override suspend fun deleteAll() { rows.value = emptyMap() }
        override suspend fun pruneSite(siteId: String, limit: Int) = Unit
        override suspend fun deleteWork(siteId: String, workId: String) = Unit
        override suspend fun linkChapters(siteId: String, seriesId: String, seriesTitle: String?, seriesUrl: String?, chapterIds: List<String>) = Unit
    }

    private class InMemoryWatchProgressDao : WatchProgressDao {
        private val rows = MutableStateFlow<Map<String, WatchProgressEntity>>(emptyMap())
        override fun observeRecent(limit: Int) = rows.map { it.values.take(limit) }
        override fun observeAll() = rows.map { it.values.toList() }
        override fun observeBySite(siteId: String) = rows.map { it.values.filter { r -> r.siteId == siteId } }
        override fun observeOne(siteId: String, mediaId: String) = rows.map { it["$siteId:$mediaId"] }
        override suspend fun getOne(siteId: String, mediaId: String) = rows.value["$siteId:$mediaId"]
        override suspend fun getAll() = rows.value.values.toList()
        override suspend fun upsert(entity: WatchProgressEntity) { rows.value = rows.value + ("${entity.siteId}:${entity.mediaId}" to entity) }
        override suspend fun upsertAll(entities: List<WatchProgressEntity>) { entities.forEach { upsert(it) } }
        override suspend fun delete(siteId: String, mediaId: String) { rows.value = rows.value - "$siteId:$mediaId" }
        override suspend fun deleteBySite(siteId: String) { rows.value = rows.value.filterValues { it.siteId != siteId } }
        override suspend fun deleteAll() { rows.value = emptyMap() }
        override suspend fun pruneSite(siteId: String, limit: Int) = Unit
    }

    private class InMemoryShelfDao : ShelfDao {
        private val rows = MutableStateFlow<Map<String, ShelfEntity>>(emptyMap())
        override fun observeAll() = rows.map { it.values.toList() }
        override fun observeById(id: String) = rows.map { it[id] }
        override suspend fun getById(id: String) = rows.value[id]
        override suspend fun getAll() = rows.value.values.toList()
        override suspend fun insertIgnore(entity: ShelfEntity): Long {
            if (entity.id in rows.value) return -1L
            rows.value = rows.value + (entity.id to entity)
            return 1L
        }
        override suspend fun upsert(entity: ShelfEntity) { rows.value = rows.value + (entity.id to entity) }
        override suspend fun upsertAll(entities: List<ShelfEntity>) { entities.forEach { upsert(it) } }
        override suspend fun updateModifiedAt(id: String, modifiedAt: Long) {
            rows.value[id]?.let { rows.value = rows.value + (id to it.copy(modifiedAt = modifiedAt)) }
        }
        override suspend fun clearCoverIfMatching(id: String, compositeKey: String, modifiedAt: Long) {
            rows.value[id]?.takeIf { it.coverCompositeKey == compositeKey }?.let {
                rows.value = rows.value + (id to it.copy(coverCompositeKey = null, modifiedAt = modifiedAt))
            }
        }
        override suspend fun deleteById(id: String) { rows.value = rows.value - id }
        override suspend fun deleteAll() { rows.value = emptyMap() }
    }

    private class InMemoryShelfItemDao : ShelfItemDao {
        private val rows = MutableStateFlow<List<ShelfItemEntity>>(emptyList())
        override fun observeAll() = rows
        override fun observeByShelf(shelfId: String) = rows.map { it.filter { r -> r.shelfId == shelfId } }
        override fun observeContainingShelfIds(siteId: String, mediaId: String) =
            rows.map { it.filter { r -> r.siteId == siteId && r.mediaId == mediaId }.map { r -> r.shelfId } }
        override suspend fun getByShelf(shelfId: String) = rows.value.filter { it.shelfId == shelfId }
        override suspend fun getAll() = rows.value
        override suspend fun getOne(shelfId: String, siteId: String, mediaId: String) =
            rows.value.firstOrNull { it.shelfId == shelfId && it.siteId == siteId && it.mediaId == mediaId }
        override suspend fun getMaxPosition(shelfId: String) = rows.value.filter { it.shelfId == shelfId }.maxOfOrNull { it.position }
        override suspend fun upsert(entity: ShelfItemEntity) {
            rows.value = rows.value.filterNot { it.shelfId == entity.shelfId && it.siteId == entity.siteId && it.mediaId == entity.mediaId } + entity
        }
        override suspend fun upsertAll(entities: List<ShelfItemEntity>) { entities.forEach { upsert(it) } }
        override suspend fun updateCompleted(shelfId: String, siteId: String, mediaId: String, completed: Boolean, changedAt: Long) = Unit
        override suspend fun updatePosition(shelfId: String, siteId: String, mediaId: String, position: Int) = Unit
        override suspend fun delete(shelfId: String, siteId: String, mediaId: String) {
            rows.value = rows.value.filterNot { it.shelfId == shelfId && it.siteId == siteId && it.mediaId == mediaId }
        }
        override suspend fun deleteByShelf(shelfId: String) { rows.value = rows.value.filterNot { it.shelfId == shelfId } }
        override suspend fun deleteAll() { rows.value = emptyList() }
    }

    private class InMemoryFavoriteDao : FavoriteDao {
        private val rows = MutableStateFlow<List<FavoriteEntity>>(emptyList())
        override fun observeAll() = rows
        override fun observeMediaFavorites() = rows.map { it.filter { r -> r.kind.isMediaWork } }
        override fun observeBySite(siteId: String) = rows.map { it.filter { r -> r.siteId == siteId } }
        override fun observeByKind(kind: FavoriteKind) = rows.map { it.filter { r -> r.kind == kind } }
        override fun observeBySiteAndKind(siteId: String, kind: FavoriteKind) = rows.map { it.filter { r -> r.siteId == siteId && r.kind == kind } }
        override fun observeExists(siteId: String, kind: FavoriteKind, targetId: String) =
            rows.map { it.any { r -> r.siteId == siteId && r.kind == kind && r.targetId == targetId } }
        override suspend fun exists(siteId: String, kind: FavoriteKind, targetId: String) =
            rows.value.any { it.siteId == siteId && it.kind == kind && it.targetId == targetId }
        override suspend fun getAll() = rows.value
        override suspend fun upsert(entity: FavoriteEntity) {
            rows.value = rows.value.filterNot { it.siteId == entity.siteId && it.kind == entity.kind && it.targetId == entity.targetId } + entity
        }
        override suspend fun upsertAll(entities: List<FavoriteEntity>) { entities.forEach { upsert(it) } }
        override suspend fun delete(siteId: String, kind: FavoriteKind, targetId: String) {
            rows.value = rows.value.filterNot { it.siteId == siteId && it.kind == kind && it.targetId == targetId }
        }
        override suspend fun deleteBySite(siteId: String) { rows.value = rows.value.filterNot { it.siteId == siteId } }
        override suspend fun deleteAll() { rows.value = emptyMap<String, FavoriteEntity>().values.toList() }
    }

    private class InMemoryPageBookmarkDao : PageBookmarkDao {
        private val rows = MutableStateFlow<List<PageBookmarkEntity>>(emptyList())
        override fun observeAll() = rows
        override fun observeByMedia(siteId: String, mediaId: String) = rows.map { it.filter { r -> r.siteId == siteId && r.mediaId == mediaId } }
        override suspend fun getByMediaAndPage(siteId: String, mediaId: String, page: Int) =
            rows.value.firstOrNull { it.siteId == siteId && it.mediaId == mediaId && it.page == page }
        override suspend fun getAll() = rows.value
        override suspend fun upsert(entity: PageBookmarkEntity) { rows.value = rows.value.filterNot { it.id == entity.id } + entity }
        override suspend fun upsertAll(entities: List<PageBookmarkEntity>) { entities.forEach { upsert(it) } }
        override suspend fun deleteById(id: String) { rows.value = rows.value.filterNot { it.id == id } }
        override suspend fun deleteByMedia(siteId: String, mediaId: String) { rows.value = rows.value.filterNot { it.siteId == siteId && it.mediaId == mediaId } }
        override suspend fun deleteAll() { rows.value = emptyList() }
    }

    private class InMemoryTimeBookmarkDao : TimeBookmarkDao {
        private val rows = MutableStateFlow<List<TimeBookmarkEntity>>(emptyList())
        override fun observeAll() = rows
        override fun observeByMedia(siteId: String, mediaId: String) = rows.map { it.filter { r -> r.siteId == siteId && r.mediaId == mediaId } }
        override suspend fun getAll() = rows.value
        override suspend fun getById(id: String) = rows.value.firstOrNull { it.id == id }
        override suspend fun upsert(entity: TimeBookmarkEntity) { rows.value = rows.value.filterNot { it.id == entity.id } + entity }
        override suspend fun upsertAll(entities: List<TimeBookmarkEntity>) { entities.forEach { upsert(it) } }
        override suspend fun deleteById(id: String) { rows.value = rows.value.filterNot { it.id == id } }
        override suspend fun deleteByMedia(siteId: String, mediaId: String) { rows.value = rows.value.filterNot { it.siteId == siteId && it.mediaId == mediaId } }
        override suspend fun deleteAll() { rows.value = emptyList() }
    }

    private class InMemoryImageFavoriteDao : ImageFavoriteDao {
        private val rows = MutableStateFlow<List<ImageFavoriteEntity>>(emptyList())
        override fun observeAll() = rows
        override fun observeBySite(siteId: String) = rows.map { it.filter { r -> r.siteId == siteId } }
        override fun observeByMedia(siteId: String, mediaId: String) = rows.map { it.filter { r -> r.siteId == siteId && r.mediaId == mediaId } }
        override fun observeExists(siteId: String, mediaId: String, pageIndex: Int) =
            rows.map { it.any { r -> r.siteId == siteId && r.mediaId == mediaId && r.pageIndex == pageIndex } }
        override suspend fun getByMediaAndPage(siteId: String, mediaId: String, pageIndex: Int) =
            rows.value.firstOrNull { it.siteId == siteId && it.mediaId == mediaId && it.pageIndex == pageIndex }
        override suspend fun getAll() = rows.value
        override suspend fun count() = rows.value.size
        override suspend fun existsById(id: String) = rows.value.any { it.id == id }
        override suspend fun upsert(entity: ImageFavoriteEntity) { rows.value = rows.value.filterNot { it.id == entity.id } + entity }
        override suspend fun upsertAll(entities: List<ImageFavoriteEntity>) { entities.forEach { upsert(it) } }
        override suspend fun deleteById(id: String) { rows.value = rows.value.filterNot { it.id == id } }
        override suspend fun deleteAll() { rows.value = emptyList() }
    }
}
