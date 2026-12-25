package com.raven.app.feature.settings

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.DownloadItemDao
import com.raven.app.core.database.dao.PrivateLibraryDao
import com.raven.app.core.database.dao.PrivateLibraryIdentity
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.ShelfDaos
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.media.reader.GalleryPageOptions
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import com.raven.app.core.network.RavenHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class StorageHealthRepositoryTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeDownloadItemDao : DownloadItemDao {
        private val rows = MutableStateFlow<List<DownloadItemEntity>>(emptyList())

        override fun observeAll(): Flow<List<DownloadItemEntity>> = rows
        override fun observeByStatus(status: DownloadStatus): Flow<List<DownloadItemEntity>> =
            rows.map { it.filter { row -> row.status == status } }
        override fun observeByStatuses(statuses: List<DownloadStatus>): Flow<List<DownloadItemEntity>> =
            rows.map { it.filter { row -> row.status in statuses } }
        override fun observeBySite(siteId: String): Flow<List<DownloadItemEntity>> =
            rows.map { it.filter { row -> row.siteId == siteId } }
        override fun observeById(id: String): Flow<DownloadItemEntity?> =
            rows.map { it.firstOrNull { row -> row.id == id } }
        override fun observeByMedia(siteId: String, mediaId: String): Flow<List<DownloadItemEntity>> =
            rows.map { it.filter { row -> row.siteId == siteId && row.mediaId == mediaId } }
        override fun observeCompletedCount(): Flow<Int> =
            rows.map { it.count { row -> row.status == DownloadStatus.COMPLETED } }
        override suspend fun getById(id: String): DownloadItemEntity? = rows.value.firstOrNull { it.id == id }
        override suspend fun getByMedia(siteId: String, mediaId: String): List<DownloadItemEntity> =
            rows.value.filter { it.siteId == siteId && it.mediaId == mediaId }
        override suspend fun getAll(): List<DownloadItemEntity> = rows.value
        override suspend fun autoCleanupCandidates(
            cutoff: Long,
            hiddenSites: List<String>,
            downloadId: String?,
        ): List<DownloadItemEntity> = emptyList()

        override suspend fun upsert(entity: DownloadItemEntity) {
            rows.update { list -> list.filterNot { it.id == entity.id } + entity }
        }

        override suspend fun upsertAll(entities: List<DownloadItemEntity>) {
            val ids = entities.map { it.id }.toSet()
            rows.update { list -> list.filterNot { it.id in ids } + entities }
        }

        override suspend fun updateStatus(
            id: String,
            status: DownloadStatus,
            errorCategory: DownloadErrorCategory?,
            errorMessage: String?,
            retryAtEpochMs: Long?,
            updatedAt: Long,
        ) {
            rows.update { list ->
                list.map {
                    if (it.id == id) {
                        it.copy(
                            status = status,
                            errorCategory = errorCategory,
                            errorMessage = errorMessage,
                            retryAtEpochMs = retryAtEpochMs,
                            updatedAt = updatedAt,
                        )
                    } else {
                        it
                    }
                }
            }
        }

        override suspend fun updateProgress(
            id: String,
            progressFraction: Float,
            completedUnits: Int,
            totalUnits: Int,
            downloadedBytes: Long,
            totalBytes: Long?,
            updatedAt: Long,
        ) {
            rows.update { list ->
                list.map {
                    if (it.id == id) {
                        it.copy(
                            progressFraction = progressFraction,
                            completedUnits = completedUnits,
                            totalUnits = totalUnits,
                            downloadedBytes = downloadedBytes,
                            totalBytes = totalBytes,
                            updatedAt = updatedAt,
                        )
                    } else {
                        it
                    }
                }
            }
        }

        override suspend fun updatePriority(id: String, priority: Int, updatedAt: Long) {
            rows.update { list -> list.map { if (it.id == id) it.copy(priority = priority, updatedAt = updatedAt) else it } }
        }

        override suspend fun updateGroupName(id: String, groupName: String, updatedAt: Long) {
            rows.update { list -> list.map { if (it.id == id) it.copy(groupName = groupName, updatedAt = updatedAt) else it } }
        }

        override suspend fun updateLocalPath(
            id: String,
            storageLocation: StorageLocation,
            localPath: String?,
            updatedAt: Long,
        ) {
            rows.update { list ->
                list.map {
                    if (it.id == id) {
                        it.copy(storageLocation = storageLocation, localPath = localPath, updatedAt = updatedAt)
                    } else {
                        it
                    }
                }
            }
        }

        override suspend fun deleteById(id: String) {
            rows.update { list -> list.filterNot { it.id == id } }
        }

        override suspend fun deleteByMedia(siteId: String, mediaId: String) {
            rows.update { list -> list.filterNot { it.siteId == siteId && it.mediaId == mediaId } }
        }

        override suspend fun deleteByStatus(status: DownloadStatus) {
            rows.update { list -> list.filterNot { it.status == status } }
        }

        override suspend fun deleteAll() {
            rows.value = emptyList()
        }
    }

    private fun sampleDownload(
        id: String,
        kind: DownloadKind,
        siteId: SiteId,
        mediaId: String,
        title: String,
        bytes: Long,
        localPath: String,
        pinnedKeep: Boolean = false,
        updatedAt: Long = 100L,
    ): DownloadItemEntity = DownloadItemEntity(
        id = id,
        siteId = siteId.value,
        mediaId = mediaId,
        url = "https://example.invalid/$mediaId",
        title = title,
        coverUrl = "",
        kind = kind,
        status = DownloadStatus.COMPLETED,
        quality = if (kind == DownloadKind.VIDEO) "720p" else null,
        groupName = "",
        progressFraction = 1f,
        completedUnits = 1,
        totalUnits = 1,
        downloadedBytes = bytes,
        totalBytes = bytes,
        selectedPages = emptyList(),
        errorCategory = null,
        errorMessage = null,
        retryAtEpochMs = null,
        priority = 0,
        storageLocation = StorageLocation.PRIVATE,
        localPath = localPath,
        createdAt = updatedAt,
        updatedAt = updatedAt,
        pinnedKeep = pinnedKeep,
    )

    @Test
    fun `clearDownloads skips pinnedKeep items and forwards exact sourceRoot from localPath`() = runTest {
        val db = FakeDatabaseBundle()
        val downloadDao = FakeDownloadItemDao()
        val downloadStateRepo = DownloadStateRepository(downloadDao)
        val historyRepo = HistoryRepository(
            watchProgressDao = db.watchProgressDao,
            readingProgressDao = db.readingProgressDao,
            transactionRunner = ImmediateTransactionRunner,
        )
        val shelfRepo = ShelfRepository(
            daos = ShelfDaos(
                shelfDao = db.shelfDao,
                shelfItemDao = db.shelfItemDao,
                smartShelfDao = db.smartShelfDao,
                watchProgressDao = db.watchProgressDao,
                readingProgressDao = db.readingProgressDao,
                favoriteDao = db.favoriteDao,
                downloadItemDao = downloadDao,
            ),
            transactionRunner = ImmediateTransactionRunner,
        )
        val registry = createTestSiteRegistry()
        val privateDir = tempFolder.newFolder("health-private")
        val sharedDir = tempFolder.newFolder("health-shared")
        val localDir = tempFolder.newFolder("health-local")
        val cacheDir = tempFolder.newFolder("health-cache")

        val storage = StorageRootManager(
            context = null,
            settingsDataStore = db.settingsDataStore,
            privateRootOverride = privateDir,
            sharedRootOverride = sharedDir,
            sharedPermissionProvider = { true },
            dispatchers = mainDispatcherRule.appDispatchers,
        )
        val localImporter = LocalLibraryImporter(
            context = null,
            rootDir = localDir,
            dispatchers = mainDispatcherRule.appDispatchers,
            requireAndroidImageDecoder = false,
        )
        val reader = GalleryPageRepository(
            context = null,
            imageClient = RavenHttpClient(),
            storageRootManager = storage,
            localLibraryImporter = localImporter,
            siteRegistryProvider = { registry },
            dispatchers = mainDispatcherRule.appDispatchers,
            options = GalleryPageOptions(
                cacheRootOverride = cacheDir,
                requireAndroidImageDecoder = false,
            ),
        )

        downloadDao.upsert(
            sampleDownload(
                id = "nhentai:pinned-comic",
                kind = DownloadKind.COMIC,
                siteId = SiteId.NHENTAI,
                mediaId = "pinned-comic",
                title = "Pinned Comic",
                bytes = 8192L,
                localPath = sharedDir.absolutePath,
                pinnedKeep = true,
                updatedAt = 100L,
            ),
        )
        downloadDao.upsert(
            sampleDownload(
                id = "nhentai:normal-comic",
                kind = DownloadKind.COMIC,
                siteId = SiteId.NHENTAI,
                mediaId = "normal-comic",
                title = "Normal Comic",
                bytes = 4096L,
                localPath = sharedDir.absolutePath,
                pinnedKeep = false,
                updatedAt = 200L,
            ),
        )
        downloadDao.upsert(
            sampleDownload(
                id = "r34v:pinned-vid:720p",
                kind = DownloadKind.VIDEO,
                siteId = SiteId.R34V,
                mediaId = "pinned-vid",
                title = "Pinned Video",
                bytes = 16384L,
                localPath = privateDir.absolutePath,
                pinnedKeep = true,
                updatedAt = 300L,
            ),
        )
        downloadDao.upsert(
            sampleDownload(
                id = "r34v:normal-vid:720p",
                kind = DownloadKind.VIDEO,
                siteId = SiteId.R34V,
                mediaId = "normal-vid",
                title = "Normal Video",
                bytes = 10240L,
                localPath = sharedDir.absolutePath,
                pinnedKeep = false,
                updatedAt = 400L,
            ),
        )
        downloadDao.upsert(
            checkNotNull(downloadDao.getById("r34v:normal-vid:720p")).copy(
                id = "r34v:active-vid:720p", mediaId = "active-vid",
            ),
        )

        val deletedCalls = mutableListOf<Pair<String, String>>()
        val repo = StorageHealthRepository(
            dependencies = StorageHealthDependencies(
                storage = storage,
                downloads = null,
                downloadState = downloadStateRepo,
                localLibrary = localImporter,
                history = historyRepo,
                shelves = shelfRepo,
                reader = reader,
                playback = null,
                imageLoader = null,
                siteRegistry = registry,
                diagnostics = EmptyFeedbackDiagnosticSource(),
                clearDiagnosticLogs = {},
                dispatchers = mainDispatcherRule.appDispatchers,
                syncDownloadsFromDisk = {},
                deleteDownloadForCleanup = { id ->
                    if (id == "r34v:active-vid:720p") {
                        false
                    } else {
                        deletedCalls += id to checkNotNull(downloadDao.getById(id)).localPath.orEmpty()
                        downloadDao.deleteById(id)
                        true
                    }
                },
            ),
        )

        val snapshot = repo.measureSnapshot()
        assertEquals(1, snapshot.pinnedGalleryCount)
        assertEquals(1, snapshot.pinnedVideoCount)

        repo.clear(StorageHealthCategory.GALLERY_DOWNLOADS)
        assertEquals(listOf("nhentai:normal-comic" to sharedDir.absolutePath), deletedCalls)

        deletedCalls.clear()
        repo.clear(StorageHealthCategory.VIDEO_DOWNLOADS)
        assertEquals(listOf("r34v:normal-vid:720p" to sharedDir.absolutePath), deletedCalls)

        val remainingIds = downloadDao.getAll().map { it.id }.toSet()
        assertEquals(setOf("nhentai:pinned-comic", "r34v:pinned-vid:720p", "r34v:active-vid:720p"), remainingIds)
    }

    @Test
    fun `measureSnapshot isolates hidden private-space download bytes while private space is locked`() = runTest {
        val db = FakeDatabaseBundle()
        val downloadDao = FakeDownloadItemDao()
        val downloadStateRepo = DownloadStateRepository(downloadDao)
        val historyRepo = HistoryRepository(
            watchProgressDao = db.watchProgressDao,
            readingProgressDao = db.readingProgressDao,
            transactionRunner = ImmediateTransactionRunner,
        )
        val shelfRepo = ShelfRepository(
            daos = ShelfDaos(
                shelfDao = db.shelfDao,
                shelfItemDao = db.shelfItemDao,
                smartShelfDao = db.smartShelfDao,
                watchProgressDao = db.watchProgressDao,
                readingProgressDao = db.readingProgressDao,
                favoriteDao = db.favoriteDao,
                downloadItemDao = downloadDao,
            ),
            transactionRunner = ImmediateTransactionRunner,
        )
        val registry = createTestSiteRegistry()
        val privateDir = tempFolder.newFolder("health-priv-space")
        val sharedDir = tempFolder.newFolder("health-priv-shared")
        val localDir = tempFolder.newFolder("health-priv-local")
        val cacheDir = tempFolder.newFolder("health-priv-cache")

        val storage = StorageRootManager(
            context = null,
            settingsDataStore = db.settingsDataStore,
            privateRootOverride = privateDir,
            sharedRootOverride = sharedDir,
            sharedPermissionProvider = { true },
            dispatchers = mainDispatcherRule.appDispatchers,
        )
        val localImporter = LocalLibraryImporter(
            context = null,
            rootDir = localDir,
            dispatchers = mainDispatcherRule.appDispatchers,
            requireAndroidImageDecoder = false,
        )
        val reader = GalleryPageRepository(
            context = null,
            imageClient = RavenHttpClient(),
            storageRootManager = storage,
            localLibraryImporter = localImporter,
            siteRegistryProvider = { registry },
            dispatchers = mainDispatcherRule.appDispatchers,
            options = GalleryPageOptions(
                cacheRootOverride = cacheDir,
                requireAndroidImageDecoder = false,
            ),
        )

        db.settingsDataStore.sites.setSiteHidden(SiteId.NHENTAI, true)
        val fakePrivateDao = object : PrivateLibraryDao {
            override fun observeHiddenLibrary(): Flow<List<PrivateLibraryIdentity>> = flowOf(emptyList())
            override suspend fun readHiddenLibrary(): List<PrivateLibraryIdentity> = emptyList()
        }
        val privateAccess = PrivateLibraryAccess(
            settings = db.settingsDataStore,
            dao = fakePrivateDao,
            scope = backgroundScope,
        )

        val hiddenHash = StorageRootManager.sha256Hex("secret-book")
        val hiddenBookDir = File(privateDir, "gallery-downloads/nhentai/$hiddenHash").apply { mkdirs() }
        File(hiddenBookDir, "0.image").writeBytes(ByteArray(100_000) { 1 })

        val visibleHash = StorageRootManager.sha256Hex("public-book")
        val visibleBookDir = File(privateDir, "gallery-downloads/hanime1/$visibleHash").apply { mkdirs() }
        File(visibleBookDir, "0.image").writeBytes(ByteArray(1_024) { 2 })

        downloadDao.upsert(
            sampleDownload(
                id = "nhentai:secret-book",
                kind = DownloadKind.COMIC,
                siteId = SiteId.NHENTAI,
                mediaId = "secret-book",
                title = "Secret",
                bytes = 100_000L,
                localPath = privateDir.absolutePath,
                updatedAt = 10L,
            ),
        )
        downloadDao.upsert(
            sampleDownload(
                id = "hanime1:public-book",
                kind = DownloadKind.COMIC,
                siteId = SiteId.HANIME1,
                mediaId = "public-book",
                title = "Public",
                bytes = 1_024L,
                localPath = privateDir.absolutePath,
                updatedAt = 20L,
            ),
        )

        val repo = StorageHealthRepository(
            dependencies = StorageHealthDependencies(
                storage = storage,
                downloads = null,
                downloadState = downloadStateRepo,
                localLibrary = localImporter,
                history = historyRepo,
                shelves = shelfRepo,
                reader = reader,
                playback = null,
                imageLoader = null,
                siteRegistry = registry,
                diagnostics = EmptyFeedbackDiagnosticSource(),
                clearDiagnosticLogs = {},
                dispatchers = mainDispatcherRule.appDispatchers,
                deleteDownloadForCleanup = { error("Measurement cannot delete downloads") },
                privateLibrary = privateAccess,
            ),
        )

        // While locked, hidden NHENTAI bytes (100_000) must NOT leak into GALLERY_DOWNLOADS
        val lockedSizes = repo.measureSnapshot().sizes
        assertEquals(1_024L, lockedSizes[StorageHealthCategory.GALLERY_DOWNLOADS])

        // Once private space is unlocked, full disk bytes become visible
        privateAccess.unlock()
        val unlockedSizes = repo.measureSnapshot().sizes
        assertTrue((unlockedSizes[StorageHealthCategory.GALLERY_DOWNLOADS] ?: 0L) >= 101_024L)
    }
}
