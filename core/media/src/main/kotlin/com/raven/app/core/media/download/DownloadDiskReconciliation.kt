package com.raven.app.core.media.download

import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.StorageLocation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.raven.app.core.media.storage.readSidecar
import com.raven.app.core.media.storage.scanDiskSidecars
import com.raven.app.core.media.storage.videoSidecarFile
import com.raven.app.core.media.reader.inspectDiskBookForRecovery

/** Reconciles Media3 records and verified sidecars from every readable storage root into Room. */
internal class DownloadDiskReconciliation(
    private val videoDownloadEngine: VideoDownloadEngine,
    private val repository: DownloadStateRepository,
    private val storage: StorageRootManager,
    private val caches: DownloadCaches,
    private val galleryPages: GalleryPageRepository,
    private val galleryRemovalGuard: DeletionGenerationGuard,
    private val clockMs: () -> Long,
) {
    suspend fun sync(): List<DownloadItem> {
        withDownloadFallback("DownloadCoordinator", "Unable to project Media3 downloads", Unit) {
            videoDownloadEngine.projectAllToRepository()
        }
        repeat(2) {
            reconcileScan()?.let { return it }
        }
        return emptyList()
    }

    /** A video deletion invalidates the scan so the caller can try once more. */
    private suspend fun reconcileScan(): List<DownloadItem>? {
        val scanGeneration = videoDownloadEngine.removalGeneration()
        val galleryGenerations = galleryRemovalGuard.snapshotGenerations()
        val scanContext = currentCoroutineContext()
        val sidecars = storage.scanDiskSidecars(
            isVideoCached = { key, root -> caches.isCached(key, root) },
            inspectComicFolder = { siteId, folder, root ->
                galleryPages.inspectDiskBookForRecovery(siteId, folder, root) { scanContext.ensureActive() }
            },
        )
        val projected = mutableListOf<DownloadItem>()
        for (record in sidecars) {
            val acceptedScan = videoDownloadEngine.withMutationLock {
                if (scanGeneration != videoDownloadEngine.removalGeneration()) return@withMutationLock false
                project(record, scanGeneration, galleryGenerations.getValue(record.compositeDownloadId))
                    ?.let(projected::add)
                true
            }
            if (!acceptedScan) return null
        }
        if (projected.isEmpty()) return emptyList()
        return videoDownloadEngine.withMutationLock {
            if (scanGeneration != videoDownloadEngine.removalGeneration()) return@withMutationLock null
            val batch = projected.filter { item ->
                item.kind == DownloadKind.VIDEO || !galleryRemovalGuard.isStale(item.id, galleryGenerations.getValue(item.id))
            }
            if (batch.isNotEmpty()) repository.upsertAll(batch)
            batch
        }
    }

    private suspend fun project(
        scanned: DiskSidecarRecord,
        scanGeneration: Long,
        galleryGeneration: Long,
    ): DownloadItem? {
        val record = if (scanned.kind == DownloadKind.VIDEO) verifyVideoSidecar(scanned) ?: return null else scanned
        val existing = repository.getById(record.compositeDownloadId)
        val projectable = shouldProjectDiskSidecar(
            record = record,
            existing = existing,
            scanGeneration = scanGeneration,
            galleryGeneration = galleryGeneration,
            currentScanGeneration = videoDownloadEngine::removalGeneration,
            galleryGuard = galleryRemovalGuard,
        )
        if (!projectable) return null
        val location = if (storage.isSharedSource(record.sourceRoot)) StorageLocation.SHARED else StorageLocation.PRIVATE
        return projectDiskDownload(record, existing, location, clockMs())
    }

    private fun verifyVideoSidecar(scanned: DiskSidecarRecord): DiskSidecarRecord? {
        val layout = storage.resolveSourceLayout(scanned.sourceRoot)
        val current = storage.readSidecar(storage.videoSidecarFile(scanned.siteId, scanned.mediaId, scanned.quality, layout))
            ?: return null
        val id = scanned.compositeDownloadId
        return current.copy(
            cacheKey = current.cacheKey.ifBlank { id },
            status = if (caches.isCached(id, scanned.sourceRoot)) DownloadStatus.COMPLETED else DownloadStatus.FAILED,
            sourceRoot = scanned.sourceRoot,
        )
    }
}
