package com.raven.app.core.media.download

import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.raven.app.core.media.reader.auditDownload
import com.raven.app.core.media.reader.auditWriteTarget
import com.raven.app.core.media.reader.commitDownload
import com.raven.app.core.media.reader.removeDownload

/** Serializes maintenance with removal and storage migration. */
internal class GalleryDownloadMaintenance(
    private val queue: GalleryDownloadQueue,
    private val pages: GalleryPageRepository,
    private val storage: StorageRootManager,
    private val clockMs: () -> Long,
    private val enqueueRepair: suspend (MediaItem, Collection<Int>?) -> DownloadItem,
) {
    private val lock = Mutex()

    suspend fun remove(id: String, sourceRoot: String) = lock.withLock {
        queue.remove(id) { task ->
            pages.removeDownload(task.siteId, task.mediaId, sourceRoot = sourceRoot, knownRoot = task.localPath.orEmpty())
        }
    }

    suspend fun inspect(id: String): GalleryAudit {
        val task = queue.getTask(id) ?: error("下载任务不存在")
        return pages.auditDownload(task.siteId, task.mediaId, task.localPath.orEmpty())
    }

    /** Repairs damaged pages without widening a saved selective download. */
    suspend fun repair(id: String): DownloadItem = lock.withLock {
        pages.checkDownloadsAllowed()
        val task = queue.getTask(id) ?: error("下载任务不存在")
        check(!queue.isActive(id)) { "请先暂停当前任务再修复" }
        val layout = pages.downloadLayout()
        val item = task.toGalleryMediaItem()
        val selection = task.selectedPages.distinct().sorted()
        val quality = GalleryDownloadQuality.fromValue(task.quality)
        val audit = pages.auditWriteTarget(task.siteId, task.mediaId, layout, quality)
            ?: return@withLock enqueueRepair(item, selection.takeIf { it.isNotEmpty() })
        val damaged = (audit.missingPages + audit.corruptPages).distinct().sorted()
        if (selection.isEmpty() && !audit.isComplete && damaged.isNotEmpty()) {
            return@withLock enqueueRepair(item, damaged)
        }
        val valid = audit.validPages.toSet()
        if (!selection.all { it in valid }) return@withLock enqueueRepair(item, selection)
        markRepairedComplete(task, audit, layout, selection)
    }

    private suspend fun markRepairedComplete(
        task: DownloadItem,
        audit: GalleryAudit,
        layout: StorageLayout,
        selection: List<Int>,
    ): DownloadItem {
        val requestedPages = selection.ifEmpty { audit.validPages }
        pages.commitDownload(task.siteId, task.mediaId, layout, requestedPages.toSet(), GalleryDownloadQuality.fromValue(task.quality))
        storage.saveGallerySidecar(task, audit, layout, clockMs(), completedPages = requestedPages.size)
        return queue.save(
            task.copy(
                status = DownloadStatus.COMPLETED,
                progressFraction = 1f,
                completedUnits = requestedPages.size,
                totalUnits = if (selection.isEmpty()) audit.totalPages else selection.size,
                downloadedBytes = audit.totalBytes,
                selectedPages = selection,
                errorCategory = null,
                errorMessage = null,
                retryAtEpochMs = null,
                storageLocation = layout.location,
                localPath = layout.root.absolutePath,
                updatedAt = clockMs(),
            ),
        )
    }

    suspend fun <T> withWritersStopped(block: suspend () -> T): T = lock.withLock {
        queue.stopWriters()
        block()
    }
}
