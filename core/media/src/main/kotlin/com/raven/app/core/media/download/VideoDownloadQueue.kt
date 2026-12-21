@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download

import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.media.MediaEffect.*
import com.raven.app.core.media.MediaEvent
import com.raven.app.core.media.driveMedia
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
        downloadManager.currentDownloads.forEach {
            dispatch(MediaEvent.IMPORT_DOWNLOAD, it.request.id, it.state, downloadManager)
        }
        if (storage.canWriteDownloads) downloadManager.resumeDownloads()
    }

    fun acknowledge(download: Download) {
        // An explicit user pause is distinct from a stop while waiting for a slot.
        val state = if (download.state == Download.STATE_STOPPED && !download.isWaitingForTurn()) -1 else download.state
        dispatch(MediaEvent.ACKNOWLEDGE_DOWNLOAD, download.request.id, state)
    }

    fun forget(id: String) = dispatch(MediaEvent.FORGET_DOWNLOAD, id)

    private fun dispatch(event: MediaEvent, id: String, state: Int = 0, downloads: DownloadManager? = null) {
        driveMedia(event, state) { effect ->
            when (effect) {
                RESERVE_IMPORT -> importingIds.add(id)
                WAIT_FOR_TURN -> checkNotNull(downloads).setStopReason(id, VideoDownloadEngine.STOP_REASON_WAITING_TURN)
                CLEAR_IMPORT -> importingIds.remove(id)
                RESERVE_SLOT -> releasingIds.add(id)
                RELEASE_SLOT -> checkNotNull(downloads).setStopReason(id, Download.STOP_REASON_NONE)
                CLEAR_SLOT -> releasingIds.remove(id)
                else -> error("Unexpected Media3 queue operation $effect")
            }
        }
    }

    suspend fun reorder(id: String, delta: Int?) = withContext(dispatchers.main) {
        projectionLock.withLock {
            val result = queueSnapshot().plan(id, delta)
            check(result.found) { "该视频已离开等待队列，无法调整顺序" }
            if (result.ids.isNotEmpty()) {
                val priorities = result.ids.mapIndexed { index, key -> key to result.ids.size - index }.toMap()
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
        val snapshot = queueSnapshot()
        if (!canDispatch(downloads)) return@withLock
        snapshot.plan().ids.forEach { id ->
            // Reserve the slot until Media3 acknowledges the asynchronous stop-reason change.
            dispatch(MediaEvent.RESERVE_DOWNLOAD, id, downloads = downloads)
        }
    }

    private suspend fun queueSnapshot(): VideoQueueSnapshot {
        val rows = withContext(dispatchers.io) {
            repository.observeByStatus(DownloadStatus.QUEUED).first().associateBy { it.id }
        }
        val transfers = manager().currentDownloads.map { download ->
            val id = download.request.id
            val row = rows[id]
            val blocked = id in releasingIds || generationGuard.isRemoving(id)
            val priority = row?.priority ?: if (!blocked && download.isWaitingForTurn()) {
                metadata.decode(download)?.priority
            } else null
            VideoQueueRow(
                id, download.state, download.stopReason, blocked,
                priority ?: 0, row?.createdAt ?: download.startTimeMs,
            )
        }
        return VideoQueueSnapshot(transfers, releasingIds.size, VideoDownloadEngine.MAX_PARALLEL_DOWNLOADS)
    }

    private fun canDispatch(downloads: DownloadManager): Boolean {
        val state = (if (downloads.isInitialized) 1 else 0) or
            (if (downloads.downloadsPaused) 2 else 0) or
            (if (importingIds.isNotEmpty()) 4 else 0) or
            (if (downloads.notMetRequirements != 0) 8 else 0) or
            (if (storage.canWriteDownloads) 16 else 0)
        var allowed = false
        driveMedia(MediaEvent.RECHECK_QUEUE, state) { effect ->
            check(effect == ALLOW_DISPATCH)
            allowed = true
        }
        return allowed
    }
}

internal fun Download.isWaitingForTurn(): Boolean =
    state == Download.STATE_STOPPED && stopReason == VideoDownloadEngine.STOP_REASON_WAITING_TURN

internal fun Download.keepsProgressPolling(): Boolean =
    activeTransfer(state)
