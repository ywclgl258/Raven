package com.raven.app.core.media.download

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.download.file.FileDownloadEngine
import com.raven.app.core.media.download.file.FileDownloadSpec
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageMigrationResult
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Unified download entry point backed by the reactive Room download records. */
class DownloadCoordinator(
    private val videoDownloadEngine: VideoDownloadEngine,
    private val galleryDownloadEngine: GalleryDownloadEngine,
    private val fileDownloadEngine: FileDownloadEngine,
    private val downloadPolicyController: DownloadPolicyController,
    private val downloadStateRepository: DownloadStateRepository,
    private val storageRootManager: StorageRootManager,
    private val downloadCaches: DownloadCaches,
    private val galleryPageRepository: GalleryPageRepository,
    private val localLibraryImporter: LocalLibraryImporter,
    private val settingsDataStore: SettingsDataStore,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val applicationScope: CoroutineScope,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    clockMs: () -> Long = System::currentTimeMillis,
) {
    val downloads: Flow<List<DownloadItem>> = downloadStateRepository.observeAll()
    val completedCount: Flow<Int> = downloadStateRepository.observeCompletedCount()
    val networkPolicy: StateFlow<DownloadNetworkPolicy> = downloadPolicyController.policy

    internal val downloadRemoval = DownloadRemoval(downloadStateRepository, videoDownloadEngine, galleryDownloadEngine, fileDownloadEngine, dispatchers)
    private val diskReconciliation = DownloadDiskReconciliation(
        videoDownloadEngine, downloadStateRepository, storageRootManager, downloadCaches,
        galleryPageRepository, downloadRemoval.galleryGuard, clockMs,
    )
    private val offlineResolver = OfflineMediaResolver(
        downloadStateRepository, storageRootManager, downloadCaches, galleryPageRepository, localLibraryImporter,
    )
    private val batchEnqueue = BatchDownloadEnqueue(
        scope = applicationScope,
        dispatcher = dispatchers.io,
        siteName = { siteId -> siteRegistryProvider().get(siteId)?.descriptor?.displayName ?: siteId.value },
    ) { item, groupName ->
        if (item.kind.isGallery) enqueueGallery(item, groupName = groupName) else enqueueVideoWithPreferredQuality(item, groupName = groupName)
    }
    val batchProgress: StateFlow<BatchEnqueueProgress> = batchEnqueue.progress

    fun observeBySite(siteId: SiteId): Flow<List<DownloadItem>> = downloadStateRepository.observeBySite(siteId)

    fun observeByMedia(siteId: SiteId, mediaId: String): Flow<List<DownloadItem>> = downloadStateRepository.observeByMedia(siteId, mediaId)

    fun observeById(id: String): Flow<DownloadItem?> = downloadStateRepository.observeById(id)

    /** Starts policy sync and recovers disk records before waking pending gallery downloads. */
    fun start() {
        downloadPolicyController.start()
        applicationScope.launch(dispatchers.io) {
            withDownloadFallback("DownloadCoordinator", "Unable to reclaim import staging", Unit) {
                localLibraryImporter.reclaimOrphanedImportStaging()
            }
            withDownloadFallback("DownloadCoordinator", "Unable to hydrate local metadata", Unit) {
                localLibraryImporter.hydrateMetadata()
            }
            withDownloadFallback("DownloadCoordinator", "Unable to refresh local books", Unit) {
                localLibraryImporter.refreshBooksSnapshot()
            }
            withDownloadFallback("DownloadCoordinator", "Unable to reconcile offline downloads", Unit) {
                syncFromDisk()
            }
            // The initial snapshot can predate the persisted unmetered-only setting.
            val policy = withDownloadFallback("DownloadCoordinator", "Unable to initialize network policy", null) {
                downloadPolicyController.awaitInitialPolicy()
            }
            if (policy?.isAllowed == true) {
                withDownloadFallback("DownloadCoordinator", "Unable to resume gallery downloads", false) {
                    galleryDownloadEngine.resumePending()
                }
                withDownloadFallback("DownloadCoordinator", "Unable to resume file downloads", false) {
                    fileDownloadEngine.resumePending()
                }
            }
        }
    }

    fun enqueueVideo(item: MediaItem, stream: VideoStream, groupName: String = "", priority: Int = 0): String =
        videoDownloadEngine.enqueue(item, stream, groupName = groupName, priority = priority)

    suspend fun enqueueVideoWithPreferredQuality(item: MediaItem, groupName: String = ""): String = withContext(dispatchers.io) {
        require(item.kind.isVideo) { "仅支持视频加入离线下载队列" }
        val source = siteRegistryProvider().require(item.siteId).videoSource
            ?: error("站点 ${item.siteId.value} 不支持视频下载")
        val candidates = videoDownloadOptions(source.refreshDownloadStreams(item.url))
        val preferred = settingsDataStore.currentSettings().preferredQuality
        val chosen = preferredVideoDownloadOption(candidates, preferred) ?: error("没有可下载的视频流")
        enqueueVideo(item, chosen, groupName = groupName)
    }

    suspend fun enqueueGallery(
        item: MediaItem,
        selectedPages: Collection<Int>? = null,
        groupName: String = "",
        recheckSavedPages: Boolean = false,
        keepQueuedOnFailure: Boolean = false,
        preferOriginal: Boolean? = null,
    ): DownloadItem = galleryDownloadEngine.enqueue(
        item = item,
        selectedPages = selectedPages,
        groupName = groupName,
        recheckSavedPages = recheckSavedPages,
        keepQueuedOnFailure = keepQueuedOnFailure,
        preferOriginal = preferOriginal,
    )

    fun enqueueBatch(items: List<MediaItem>, groupName: String = "") = batchEnqueue.start(items, groupName)

    fun cancelBatch() = batchEnqueue.cancel()

    /** Enqueues an audio/novel download into the shared file download system. */
    suspend fun enqueueFile(spec: FileDownloadSpec): DownloadItem = fileDownloadEngine.enqueue(spec)

    suspend fun pause(id: String) = withContext(dispatchers.io) {
        val item = downloadStateRepository.getById(id) ?: return@withContext
        when (item.kind) {
            DownloadKind.VIDEO -> videoDownloadEngine.setPaused(id, paused = true)
            DownloadKind.AUDIO, DownloadKind.NOVEL -> fileDownloadEngine.pause(id)
            else -> galleryDownloadEngine.pause(id)
        }
    }

    suspend fun resume(id: String) = withContext(dispatchers.io) {
        val item = downloadStateRepository.getById(id) ?: return@withContext
        when (item.kind) {
            DownloadKind.VIDEO -> videoDownloadEngine.setPaused(id, paused = false)
            DownloadKind.AUDIO, DownloadKind.NOVEL -> fileDownloadEngine.resume(id)
            else -> galleryDownloadEngine.resume(id)
        }
    }

    suspend fun pauseAll() = withContext(dispatchers.io) {
        videoDownloadEngine.pauseAll()
        fileDownloadEngine.pauseAll()
        galleryDownloadEngine.allTasks().filter { it.status in ACTIVE_GALLERY_DOWNLOAD_STATUSES }
            .forEach { galleryDownloadEngine.pause(it.id) }
    }

    suspend fun resumeAll() = withContext(dispatchers.io) {
        storageRootManager.checkDownloadsAllowed()
        videoDownloadEngine.resumeAll()
        fileDownloadEngine.resumeAll()
        galleryDownloadEngine.allTasks().filter { it.status == DownloadStatus.PAUSED }
            .forEach { galleryDownloadEngine.resume(it.id) }
    }

    suspend fun retryFailed(id: String): Boolean = withContext(dispatchers.io) {
        val item = downloadStateRepository.getById(id) ?: return@withContext false
        when (item.kind) {
            DownloadKind.VIDEO -> videoDownloadEngine.retryFailed(id)
            DownloadKind.AUDIO, DownloadKind.NOVEL -> fileDownloadEngine.retryFailed(id)
            else -> galleryDownloadEngine.retryFailed(id)
        }
    }

    suspend fun retryAllFailed(ids: Collection<String>? = null): Int = withContext(dispatchers.io) {
        val targetSet = ids?.toSet()
        val failed = downloadStateRepository.observeByStatus(DownloadStatus.FAILED).first()
        failed.count { item ->
            (targetSet == null || item.id in targetSet) &&
                withDownloadFallback("DownloadCoordinator", "Unable to retry a failed download", false) {
                    retryFailed(item.id)
                }
        }
    }

    suspend fun delete(id: String, sourceRoot: String = "") = downloadRemoval.delete(id, sourceRoot)


    suspend fun movePriority(id: String, delta: Int) = withContext(dispatchers.io) {
        if (downloadStateRepository.getById(id)?.kind == DownloadKind.VIDEO) {
            videoDownloadEngine.movePriority(id, delta)
        } else {
            galleryDownloadEngine.movePriority(id, delta)
        }
    }

    suspend fun prioritize(id: String) = withContext(dispatchers.io) {
        if (downloadStateRepository.getById(id)?.kind == DownloadKind.VIDEO) {
            videoDownloadEngine.prioritize(id)
        } else {
            galleryDownloadEngine.prioritize(id)
        }
    }

    suspend fun setPinnedKeep(id: String, pinned: Boolean) = downloadStateRepository.setPinnedKeep(id, pinned)

    suspend fun setGroup(id: String, groupName: String) = withContext(dispatchers.io) {
        downloadStateRepository.updateGroupName(id, groupName.trim())
    }

    suspend fun setGroupForItems(ids: Collection<String>, groupName: String) = withContext(dispatchers.io) {
        downloadStateRepository.updateGroupNames(ids, groupName.trim())
    }

    suspend fun inspectIntegrity(id: String): GalleryAudit? = withContext(dispatchers.io) {
        val item = downloadStateRepository.getById(id) ?: return@withContext null
        if (item.kind == DownloadKind.VIDEO) null else galleryDownloadEngine.inspect(id)
    }

    suspend fun repair(id: String): DownloadItem? = withContext(dispatchers.io) {
        val item = downloadStateRepository.getById(id) ?: return@withContext null
        if (item.kind != DownloadKind.VIDEO) return@withContext galleryDownloadEngine.repair(id)
        if (item.status == DownloadStatus.FAILED) videoDownloadEngine.retryFailed(id)
        downloadStateRepository.getById(id)
    }

    suspend fun syncFromDisk(): List<DownloadItem> = withContext(dispatchers.io) { diskReconciliation.sync() }

    suspend fun isOfflineReady(siteId: SiteId, mediaId: String, kind: MediaKind): Boolean =
        findOfflineHandle(siteId, mediaId, kind) != null

    suspend fun findOfflineHandle(siteId: SiteId, mediaId: String, kind: MediaKind): OfflineMediaHandle? =
        withContext(dispatchers.io) { offlineResolver.find(siteId, mediaId, kind) }

    suspend fun findOfflineHandles(items: List<MediaItem>): Map<String, OfflineMediaHandle> =
        withContext(dispatchers.io) { offlineResolver.findAll(items) }

    suspend fun migrateToSharedStorage(
        onProgress: (doneBytes: Long, totalBytes: Long, currentFileName: String) -> Unit = { _, _, _ -> },
    ): StorageMigrationResult {
        storageRootManager.beginMigration()
        return try {
            storageRootManager.checkSharedStoragePrivacy()
            videoDownloadEngine.pauseAllAndWait()
            videoDownloadEngine.awaitWriteQuiescence()
            galleryDownloadEngine.withWritersStopped {
                storageRootManager.migratePrivateToShared(
                    copyVideos = {
                        downloadCaches.copyPrivateDownloadsToShared { copied, total ->
                            onProgress(copied, total, "正在迁移缓存视频")
                        }
                    },
                    isCompleteComicBook = { folder -> galleryPageRepository.isCompleteBookDirectory(folder) },
                    onProgress = onProgress,
                )
            }
        } finally {
            storageRootManager.endMigration()
        }
    }
}
