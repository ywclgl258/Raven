@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download

import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.storage.DiskSidecarRecord
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.raven.app.core.media.storage.readSidecar
import com.raven.app.core.media.storage.videoSidecarFile
import com.raven.app.core.media.storage.writeVideoSidecar

/** Mirrors the authoritative Media3 index into Room and persists the recovery sidecars. */
internal class VideoDownloadProjection(
    private val manager: () -> DownloadManager,
    private val repository: DownloadStateRepository,
    private val storage: StorageRootManager,
    private val caches: DownloadCaches,
    private val metadata: VideoDownloadMetadata,
    private val generationGuard: DeletionGenerationGuard,
    private val projectionLock: Mutex,
    private val mutationLock: Mutex,
    private val clockMs: () -> Long,
) {
    fun listDownloads(): List<Download> = buildList {
        manager().downloadIndex.getDownloads().use { cursor ->
            while (cursor.moveToNext()) add(cursor.download)
        }
    }

    suspend fun projectAll() {
        for (download in listDownloads()) {
            withDownloadFallback("VideoDownloadEngine", "Unable to project a video index record", Unit) {
                project(download, finalException = null)
            }
        }
    }

    suspend fun project(download: Download, finalException: Exception?) {
        projectionLock.withLock {
            val id = download.request.id
            val generation = generationGuard.currentGeneration(id)
            if (generationGuard.isStale(id, generation)) return
            val authoritative = manager().downloadIndex.getDownload(id) ?: return
            if (generationGuard.isStale(id, generation)) return
            val meta = metadata.decode(authoritative) ?: return
            val existing = repository.getById(id)
            val status = VideoDownloadEngine.mapMedia3State(authoritative)
            mutationLock.withLock {
                if (generationGuard.isStale(id, generation)) return
                val recoveryError = if (status == DownloadStatus.COMPLETED) saveRecoveryIndex(authoritative, meta) else null
                val item = projectedRecord(authoritative, meta, status, existing, finalException, recoveryError)
                repository.upsert(item)
            }
        }
    }

    suspend fun projectQueued(id: String, meta: VideoDownloadMeta, generation: Long, isSubmitted: () -> Boolean) {
        projectionLock.withLock {
            mutationLock.withLock {
                if (generationGuard.isStale(id, generation) || !isSubmitted()) return
                val existing = repository.getById(id)
                if (existing?.status in PRESERVED_STATUSES) return
                val layout = storage.layout()
                repository.upsert(
                    DownloadItem(
                        id = id,
                        siteId = meta.siteId,
                        mediaId = meta.mediaId,
                        url = meta.url,
                        title = meta.title,
                        coverUrl = meta.coverUrl,
                        kind = DownloadKind.VIDEO,
                        status = DownloadStatus.QUEUED,
                        quality = meta.quality,
                        isSiteDownload = meta.isSiteDownload,
                        tags = meta.tags.ifEmpty { existing?.tags.orEmpty() },
                        groupName = existing?.groupName ?: meta.groupName,
                        priority = existing?.priority ?: meta.priority,
                        storageLocation = layout.location,
                        localPath = layout.root.absolutePath,
                        createdAt = existing?.createdAt ?: meta.createdAt.takeIf { it > 0L } ?: clockMs(),
                        updatedAt = clockMs(),
                    ),
                )
            }
        }
    }

    private fun projectedRecord(
        download: Download,
        meta: VideoDownloadMeta,
        status: DownloadStatus,
        existing: DownloadItem?,
        finalException: Exception?,
        recoveryError: String?,
    ): DownloadItem {
        val isFailed = status == DownloadStatus.FAILED
        val isCompleted = status == DownloadStatus.COMPLETED
        val failure = if (isFailed && finalException != null) {
            DownloadErrorClassifier.classify(finalException, DownloadStage.DOWNLOADING_PAGE, clockMs())
                .also { DownloadFailureLedger.record(it.category) }
        } else {
            null
        }
        val fraction = DownloadProgressPresentation.videoFraction(
            percentDownloaded = download.percentDownloaded,
            bytesDownloaded = download.bytesDownloaded,
            contentLength = download.contentLength,
            isCompleted = isCompleted,
            fallback = if (status == DownloadStatus.DOWNLOADING || status == DownloadStatus.PAUSED) {
                existing?.progressFraction ?: 0f
            } else {
                0f
            },
        )
        val errorCategory = when {
            isFailed -> failure?.category ?: DownloadErrorCategory.NETWORK
            recoveryError != null -> DownloadErrorCategory.STORAGE
            else -> null
        }
        return DownloadItem(
            id = download.request.id,
            siteId = meta.siteId,
            mediaId = meta.mediaId,
            url = meta.url,
            title = meta.title,
            coverUrl = meta.coverUrl,
            kind = DownloadKind.VIDEO,
            status = status,
            quality = meta.quality,
            isSiteDownload = meta.isSiteDownload ?: existing?.isSiteDownload,
            tags = meta.tags.ifEmpty { existing?.tags.orEmpty() },
            groupName = existing?.groupName ?: meta.groupName,
            progressFraction = fraction,
            completedUnits = if (isCompleted) 1 else 0,
            totalUnits = 1,
            downloadedBytes = download.bytesDownloaded.coerceAtLeast(0L),
            totalBytes = download.contentLength.takeIf { it > 0L } ?: existing?.totalBytes,
            errorCategory = errorCategory,
            errorMessage = if (isFailed) failure?.message ?: "视频下载失败" else recoveryError,
            priority = existing?.priority ?: meta.priority,
            storageLocation = existing?.storageLocation ?: storage.activeLocation(),
            localPath = existing?.localPath ?: storage.layout().root.absolutePath,
            createdAt = existing?.createdAt ?: meta.createdAt.takeIf { it > 0L } ?: download.startTimeMs,
            updatedAt = clockMs(),
        )
    }

    private fun saveRecoveryIndex(download: Download, meta: VideoDownloadMeta): String? = try {
        writeCompletedSidecar(download, meta)
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        RavenLog.w("VideoDownloadEngine", "Unable to save video recovery index", failure)
        "下载已完成，但恢复索引保存失败，将在下次启动自动重试"
    }

    private fun writeCompletedSidecar(download: Download, meta: VideoDownloadMeta) {
        val layout = storage.layout()
        val rootPath = layout.root.absolutePath
        // Media3's index survives root changes. Recovery needs complete cache spans in this root.
        if (!caches.isCached(download.request.id, rootPath)) return
        val target = storage.videoSidecarFile(meta.siteId, meta.mediaId, meta.quality, layout)
        val existing = storage.readSidecar(target)
        val record = DiskSidecarRecord(
            kind = DownloadKind.VIDEO,
            siteId = meta.siteId,
            mediaId = meta.mediaId,
            quality = meta.quality,
            cacheKey = download.request.id,
            title = meta.title,
            url = meta.url,
            coverUrl = meta.coverUrl,
            durationSeconds = meta.durationSeconds,
            bytes = download.bytesDownloaded.coerceAtLeast(0L),
            updatedAt = clockMs(),
            status = DownloadStatus.COMPLETED,
            sourceRoot = rootPath,
            isSiteDownload = meta.isSiteDownload,
            tags = meta.tags.ifEmpty { existing?.tags.orEmpty() },
            authors = meta.authors.ifEmpty { existing?.authors.orEmpty() },
            description = meta.description.ifEmpty { existing?.description.orEmpty() },
        )
        val unchanged = existing?.copy(
            updatedAt = record.updatedAt,
            versionCode = record.versionCode,
            sourceRoot = record.sourceRoot,
        ) == record
        if (!unchanged) storage.writeVideoSidecar(record, layout = layout)
    }

    private companion object {
        val PRESERVED_STATUSES = setOf(DownloadStatus.DOWNLOADING, DownloadStatus.COMPLETED, DownloadStatus.PAUSED)
    }
}
