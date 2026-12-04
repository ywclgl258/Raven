@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download

import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Owns Media3's waiting-turn stop reason, priority ordering and in-flight slot reservations. */
internal class VideoDownloadQueue(
    private val manager: () -> DownloadManager,
    private val repository: DownloadStateRepository,
    private val storage: StorageRootManager,
    private val metadata: VideoDownloadMetadata,
    private val generationGuard: DeletionGenerationGuard,
    private val projectionLock: Mutex,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
) {
    // These sets are confined to the Media3 application thread.
    private val releasingIds = mutableSetOf<String>()
    private val importingIds = mutableSetOf<String>()

    fun adoptWaitingDownloads(downloadManager: DownloadManager) {
        // Preserve the stop reasons of explicitly paused or active transfers from older versions.
        downloadManager.currentDownloads.filter { it.state == Download.STATE_QUEUED }.forEach {
            importingIds.add(it.request.id)
            downloadManager.setStopReason(it.request.id, VideoDownloadEngine.STOP_REASON_WAITING_TURN)
        }
        if (storage.canWriteDownloads) downloadManager.resumeDownloads()
    }

    fun acknowledge(download: Download) {
        val id = download.request.id
        if (!download.isWaitingForTurn()) releasingIds.remove(id)
        if (download.state != Download.STATE_QUEUED) importingIds.remove(id)
    }

    fun forget(id: String) {
        releasingIds.remove(id)
        importingIds.remove(id)
    }

    suspend fun reorder(id: String, destination: (Int) -> Int) = withContext(dispatchers.main) {
        projectionLock.withLock {
            val queue = orderedWaitingDownloads().toMutableList()
            val from = queue.indexOfFirst { it.request.id == id }
            check(from >= 0) { "该视频已离开等待队列，无法调整顺序" }
            val to = destination(from).coerceIn(queue.indices)
            if (to != from) {
                queue.add(to, queue.removeAt(from))
                val priorities = queue.mapIndexed { index, download -> download.request.id to queue.size - index }.toMap()
                withContext(dispatchers.io) { repository.updatePriorities(priorities) }
            }
        }
        schedule()
    }

    fun schedule() {
        scope.launch(dispatchers.main) {
            withDownloadFallback("VideoDownloadEngine", "Unable to schedule the video queue", Unit) {
                dispatchWaitingDownloads()
            }
        }
    }

    private suspend fun dispatchWaitingDownloads() = projectionLock.withLock {
        val downloads = manager()
        if (!canDispatch(downloads)) return@withLock
        val waiting = orderedWaitingDownloads()
        if (!canDispatch(downloads)) return@withLock
        val occupied = downloads.currentDownloads.count(Download::keepsProgressPolling) + releasingIds.size
        waiting.take((VideoDownloadEngine.MAX_PARALLEL_DOWNLOADS - occupied).coerceAtLeast(0)).forEach { download ->
            val id = download.request.id
            // Reserve the slot until Media3 acknowledges the asynchronous stop-reason change.
            releasingIds.add(id)
            try {
                downloads.setStopReason(id, Download.STOP_REASON_NONE)
            } catch (failure: Exception) {
                releasingIds.remove(id)
                throw failure
            }
        }
    }

    private suspend fun orderedWaitingDownloads(): List<Download> {
        val rows = withContext(dispatchers.io) {
            repository.observeByStatus(DownloadStatus.QUEUED).first().associateBy { it.id }
        }
        return manager().currentDownloads
            .filter { it.isWaitingForTurn() && it.request.id !in releasingIds && !generationGuard.isRemoving(it.request.id) }
            .sortedWith(
                compareByDescending<Download> { rows[it.request.id]?.priority ?: metadata.decode(it)?.priority ?: 0 }
                    .thenBy { rows[it.request.id]?.createdAt ?: it.startTimeMs }
                    .thenBy { it.request.id },
            )
    }

    private fun canDispatch(downloads: DownloadManager): Boolean = downloads.isInitialized && !downloads.downloadsPaused &&
        importingIds.isEmpty() && downloads.notMetRequirements == 0 && storage.canWriteDownloads
}

internal fun Download.isWaitingForTurn(): Boolean =
    state == Download.STATE_STOPPED && stopReason == VideoDownloadEngine.STOP_REASON_WAITING_TURN

internal fun Download.keepsProgressPolling(): Boolean =
    state == Download.STATE_DOWNLOADING || state == Download.STATE_QUEUED || state == Download.STATE_RESTARTING
