package com.raven.app.core.media.download

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.download.file.FileDownloadSpec
import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.media.storage.StorageMigrationResult
import com.raven.app.core.model.AuthorRef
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Unified download entry point backed by the reactive Room download records. */
class DownloadCoordinator(
    private val engines: DownloadEngines,
    private val downloadPolicyController: DownloadPolicyController,
    private val downloadStateRepository: DownloadStateRepository,
    private val infrastructure: DownloadInfrastructure,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val applicationScope: CoroutineScope,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    clockMs: () -> Long = System::currentTimeMillis,
) {
    val downloads: Flow<List<DownloadItem>> = downloadStateRepository.observeAll()
    val completedCount: Flow<Int> = downloadStateRepository.observeCompletedCount()
    val networkPolicy: StateFlow<DownloadNetworkPolicy> = downloadPolicyController.policy

    internal val downloadRemoval = DownloadRemoval(downloadStateRepository, engines.video, engines.gallery, engines.file, dispatchers)
    private val diskReconciliation = DownloadDiskReconciliation(
        engines.video, downloadStateRepository, infrastructure.storageRootManager, infrastructure.downloadCaches,
        infrastructure.galleryPageRepository, downloadRemoval.galleryGuard, clockMs,
    )
    private val offlineResolver = OfflineMediaResolver(
        downloadStateRepository, infrastructure.storageRootManager, infrastructure.downloadCaches, infrastructure.galleryPageRepository, infrastructure.localLibraryImporter,
    )
    private val batchEnqueue = BatchDownloadEnqueue(
        scope = applicationScope,
        dispatcher = dispatchers.io,
        siteName = { siteId -> siteRegistryProvider().get(siteId)?.descriptor?.displayName ?: siteId.value },
    ) { item, groupName ->
        if (item.kind.isGallery) enqueueGallery(item, groupName = groupName) else enqueueVideoWithPreferredQuality(item, groupName = groupName)
    }
    val batchProgress: StateFlow<BatchEnqueueProgress> = batchEnqueue.progress
    private val storageMigration =
        DownloadStorageMigration(
            infrastructure.storageRootManager, engines.video, engines.gallery, engines.file,
            infrastructure.downloadCaches, infrastructure.galleryPageRepository,
        )

    fun observeBySite(siteId: SiteId): Flow<List<DownloadItem>> = downloadStateRepository.observeBySite(siteId)

    fun observeByMedia(siteId: SiteId, mediaId: String): Flow<List<DownloadItem>> = downloadStateRepository.observeByMedia(siteId, mediaId)

    fun observeById(id: String): Flow<DownloadItem?> = downloadStateRepository.observeById(id)

    /** Starts policy sync and recovers disk records before waking pending gallery downloads. */
    fun start() {
        downloadPolicyController.start()
        applicationScope.launch(dispatchers.io) {
            withDownloadFallback("DownloadCoordinator", "Unable to reclaim import staging", Unit) {
                infrastructure.localLibraryImporter.reclaimOrphanedImportStaging()
            }
            withDownloadFallback("DownloadCoordinator", "Unable to hydrate local metadata", Unit) {
                infrastructure.localLibraryImporter.hydrateMetadata()
            }
            withDownloadFallback("DownloadCoordinator", "Unable to refresh local books", Unit) {
                infrastructure.localLibraryImporter.refreshBooksSnapshot()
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
                    engines.gallery.resumePending()
                }
            }
            networkPolicy.map { it.isAllowed }.distinctUntilChanged().collect { allowed ->
                withDownloadFallback("DownloadCoordinator", "Unable to apply file download policy", Unit) {
                    engines.file.onNetworkChanged(allowed)
                }
            }
        }
    }

    fun enqueueVideo(
        item: MediaItem,
        stream: VideoStream,
        groupName: String = "",
        priority: Int = 0,
        authors: List<AuthorRef> = emptyList(),
        description: String = "",
    ): String = engines.video.enqueue(item, stream, groupName = groupName, priority = priority, authors = authors, description = description)

    suspend fun enqueueVideoWithPreferredQuality(
        item: MediaItem,
        groupName: String = "",
        authors: List<AuthorRef> = emptyList(),
        description: String = "",
    ): String = withContext(dispatchers.io) {
        require(item.kind.isVideo) { "仅支持视频加入离线下载队列" }
        val source = siteRegistryProvider().require(item.siteId).videoSource
            ?: error("站点 ${item.siteId.value} 不支持视频下载")
        val candidates = videoDownloadOptions(source.refreshDownloadStreams(item.url))
        val preferred = infrastructure.settingsDataStore.currentSettings().preferredQuality
        val chosen = preferredVideoDownloadOption(candidates, preferred) ?: error("没有可下载的视频流")
        enqueueVideo(item, chosen, groupName = groupName, authors = authors, description = description)
    }

    suspend fun enqueueGallery(
        item: MediaItem,
        selectedPages: Collection<Int>? = null,
        groupName: String = "",
        recheckSavedPages: Boolean = false,
        keepQueuedOnFailure: Boolean = false,
        preferOriginal: Boolean? = null,
    ): DownloadItem = engines.gallery.enqueue(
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
    suspend fun enqueueFile(spec: FileDownloadSpec): DownloadItem = engines.file.enqueue(spec)

    suspend fun pause(id: String) = withContext(dispatchers.io) {
        val item = downloadStateRepository.getById(id) ?: return@withContext
        when (item.kind) {
            DownloadKind.VIDEO -> engines.video.setPaused(id, paused = true)
            DownloadKind.AUDIO, DownloadKind.NOVEL -> engines.file.pause(id)
            else -> engines.gallery.pause(id)
        }
    }

    suspend fun resume(id: String) = withContext(dispatchers.io) {
        val item = downloadStateRepository.getById(id) ?: return@withContext
        when (item.kind) {
            DownloadKind.VIDEO -> engines.video.setPaused(id, paused = false)
            DownloadKind.AUDIO, DownloadKind.NOVEL -> engines.file.resume(id)
            else -> engines.gallery.resume(id)
        }
    }

    suspend fun pauseAll() = withContext(dispatchers.io) {
        engines.video.pauseAll()
        engines.file.pauseAll()
        DownloadBatch.PAUSE_GALLERIES.select(engines.gallery.allTasks())
            .forEach { engines.gallery.pause(it.id) }
    }

    suspend fun resumeAll() = withContext(dispatchers.io) {
        infrastructure.storageRootManager.checkDownloadsAllowed()
        engines.video.resumeAll()
        engines.file.resumeAll()
        DownloadBatch.RESUME_GALLERIES.select(engines.gallery.allTasks())
            .forEach { engines.gallery.resume(it.id) }
    }

    suspend fun retryFailed(id: String): Boolean = withContext(dispatchers.io) {
        val item = downloadStateRepository.getById(id) ?: return@withContext false
        when (item.kind) {
            DownloadKind.VIDEO -> engines.video.retryFailed(id)
            DownloadKind.AUDIO, DownloadKind.NOVEL -> engines.file.retryFailed(id)
            else -> engines.gallery.retryFailed(id)
        }
    }

    suspend fun retryAllFailed(ids: Collection<String>? = null): Int = withContext(dispatchers.io) {
        val failed = downloadStateRepository.observeByStatus(DownloadStatus.FAILED).first()
        DownloadBatch.RETRY_FAILED.select(failed, ids).count { item ->
            withDownloadFallback("DownloadCoordinator", "Unable to retry a failed download", false) {
                retryFailed(item.id)
            }
        }
    }

    fun observeCompletedFile(siteId: SiteId, mediaId: String, kind: DownloadKind): Flow<DownloadItem?> =
        observeByMedia(siteId, mediaId).map { rows ->
            rows.filter { it.kind == kind && it.status == DownloadStatus.COMPLETED }.maxByOrNull { it.updatedAt }
        }.distinctUntilChanged()

    /** A sheet may outlive a retry, a pin change or a replacement download with the same id. */
    suspend fun deleteCompleted(expected: DownloadItem): Boolean =
        downloadRemoval.deleteIfEligible(expected.id) { current ->
            current == expected && current.status == DownloadStatus.COMPLETED && !current.siteId.isLocal
        }

    suspend fun delete(id: String, sourceRoot: String = "") = downloadRemoval.delete(id, sourceRoot)

    suspend fun movePriority(id: String, delta: Int) = withContext(dispatchers.io) {
        val kind = downloadStateRepository.getById(id)?.kind ?: return@withContext
        if (kind == DownloadKind.VIDEO) {
            engines.video.movePriority(id, delta)
        } else if (kind.isGallery) {
            engines.gallery.movePriority(id, delta)
        }
    }

    suspend fun prioritize(id: String) = withContext(dispatchers.io) {
        val kind = downloadStateRepository.getById(id)?.kind ?: return@withContext
        if (kind == DownloadKind.VIDEO) {
            engines.video.prioritize(id)
        } else if (kind.isGallery) {
            engines.gallery.prioritize(id)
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
        if (item.kind.isGallery) engines.gallery.inspect(id) else null
    }

    suspend fun repair(id: String): DownloadItem? = withContext(dispatchers.io) {
        val item = downloadStateRepository.getById(id) ?: return@withContext null
        if (item.kind.isGallery) return@withContext engines.gallery.repair(id)
        if (item.kind != DownloadKind.VIDEO) return@withContext null
        if (item.status == DownloadStatus.FAILED) engines.video.retryFailed(id)
        downloadStateRepository.getById(id)
    }

    suspend fun syncFromDisk(): List<DownloadItem> = withContext(dispatchers.io) { diskReconciliation.sync() }

    internal suspend fun resumeFileFromWakeup(id: String): Boolean {
        downloadPolicyController.start()
        downloadPolicyController.awaitInitialPolicy()
        return engines.file.resumeFromWakeup(id, downloadPolicyController.isNetworkAllowed)
    }

    suspend fun isOfflineReady(siteId: SiteId, mediaId: String, kind: MediaKind): Boolean =
        findOfflineHandle(siteId, mediaId, kind) != null

    suspend fun findOfflineHandle(siteId: SiteId, mediaId: String, kind: MediaKind): OfflineMediaHandle? =
        withContext(dispatchers.io) { offlineResolver.find(siteId, mediaId, kind) }

    suspend fun findOfflineHandles(items: List<MediaItem>): Map<String, OfflineMediaHandle> =
        withContext(dispatchers.io) { offlineResolver.findAll(items) }

    suspend fun migrateToSharedStorage(
        onProgress: (doneBytes: Long, totalBytes: Long, currentFileName: String) -> Unit = { _, _, _ -> },
    ): StorageMigrationResult = storageMigration.migrate(onProgress)
}
