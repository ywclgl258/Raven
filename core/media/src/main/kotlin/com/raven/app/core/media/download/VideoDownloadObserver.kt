@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download

import android.content.Context
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.scheduler.Requirements
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.formatByteSize
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.MediaEffect.*
import com.raven.app.core.media.MediaEvent
import com.raven.app.core.media.driveMedia
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Media3 callbacks and snapshot polling for download progress and terminal notifications. */
internal class VideoDownloadObserver(
    private val context: Context,
    private val metadata: VideoDownloadMetadata,
    private val queue: VideoDownloadQueue,
    private val requests: VideoDownloadRequests,
    private val retries: VideoDownloadRetry,
    private val removal: VideoDownloadRemoval,
    private val projection: VideoDownloadProjection,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val notificationPrivacyProvider: () -> Boolean,
) : DownloadManager.Listener {
    private data class ProgressSnapshot(val state: Int, val bytes: Long, val contentLength: Long, val percentDeci: Int)

    private val lastProjected = ConcurrentHashMap<String, ProgressSnapshot>()
    private var pollJob: Job? = null
    private val _changes = MutableStateFlow(0L)
    val changes = _changes.asStateFlow()

    override fun onInitialized(downloadManager: DownloadManager) {
        dispatch(MediaEvent.DOWNLOAD_INIT, downloadManager.currentDownloads.size, downloadManager)
    }

    override fun onDownloadsPausedChanged(downloadManager: DownloadManager, downloadsPaused: Boolean) {
        dispatch(MediaEvent.DOWNLOAD_PAUSED, if (downloadsPaused) 1 else 0, downloadManager)
    }

    override fun onRequirementsStateChanged(downloadManager: DownloadManager, requirements: Requirements, notMetRequirements: Int) {
        dispatch(MediaEvent.DOWNLOAD_REQUIREMENTS, notMetRequirements, downloadManager)
    }

    override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) {
        dispatch(MediaEvent.DOWNLOAD_REMOVED, download.state, downloadManager, download)
    }

    override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
        dispatch(MediaEvent.DOWNLOAD_CHANGED, download.state, downloadManager, download, finalException)
    }

    private fun dispatch(
        event: MediaEvent,
        state: Int,
        manager: DownloadManager,
        download: Download? = null,
        failure: Exception? = null,
    ) {
        driveMedia(event, state) { effect ->
            when (effect) {
                ADOPT_WAITING -> queue.adoptWaitingDownloads(manager)
                ACK_REQUEST -> requests.acknowledge(checkNotNull(download).request.id)
                ACK_QUEUE -> queue.acknowledge(checkNotNull(download))
                POLL -> requestProgressPolling(manager)
                CLEAR_SNAPSHOT -> lastProjected.remove(checkNotNull(download).request.id)
                ON_FAILED -> retries.onFailed(checkNotNull(download), failure)
                CLEAR_RETRY -> retries.clear(checkNotNull(download).request.id)
                NOTIFY_COMPLETE -> notifyCompletion(checkNotNull(download))
                FORGET -> queue.forget(checkNotNull(download).request.id)
                ON_REMOVED -> removal.onDownloadRemoved(checkNotNull(download).request.id)
                SIGNAL -> signalChange()
                SCHEDULE -> queue.schedule()
                PROJECT_ALL, PROJECT -> scope.launch(dispatchers.io) {
                    withDownloadFallback("VideoDownloadEngine", "Unable to project video downloads", Unit) {
                        if (effect == PROJECT_ALL) projection.projectAll()
                        else projection.project(checkNotNull(download), failure)
                    }
                    dispatch(MediaEvent.PROJECTED, 0, manager)
                }
                else -> error("Unexpected download observer operation $effect")
            }
        }
    }

    private fun notifyCompletion(download: Download) {
        val meta = metadata.decode(download) ?: return
        val bytes = download.bytesDownloaded.takeIf { it > 0L }?.let(::formatByteSize)
        val detail = listOfNotNull(meta.quality.takeIf { it.isNotBlank() }, bytes).joinToString(" · ")
        DownloadNotifications.notifyDownloadCompleted(
            context, download.request.id, meta.title, isVideo = true,
            detail = detail.ifBlank { null }, privacySensitive = notificationPrivacyProvider(),
        )
    }

    private fun requestProgressPolling(manager: DownloadManager) {
        scope.launch(dispatchers.main) {
            if (pollJob?.isActive == true) return@launch
            pollJob = scope.launch(dispatchers.main) {
                try {
                    pollProgress(manager)
                } finally {
                    pollJob = null
                }
            }
        }
    }

    private suspend fun pollProgress(manager: DownloadManager) {
        var projectionFailed = false
        while (true) {
            val current = manager.currentDownloads.toList()
            if (current.isEmpty()) break
            val changed = current.mapNotNull { download ->
                val snapshot = download.progressSnapshot()
                if (lastProjected.put(download.request.id, snapshot) == snapshot) null else download to snapshot
            }
            if (changed.isNotEmpty()) {
                val failure = withContext(dispatchers.io) { projectChangedProgress(changed) }
                if (failure != null && !projectionFailed) {
                    RavenLog.w("VideoDownloadEngine", "Unable to project video download progress", failure)
                }
                projectionFailed = failure != null
                signalChange()
            }
            if (current.none(Download::keepsProgressPolling)) break
            delay(VideoDownloadEngine.PROGRESS_POLL_INTERVAL_MS)
        }
    }

    private suspend fun projectChangedProgress(changed: List<Pair<Download, ProgressSnapshot>>): Exception? {
        var firstFailure: Exception? = null
        for ((download, snapshot) in changed) {
            try {
                projection.project(download, finalException = null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // Give a temporarily unreadable snapshot another chance at the normal poll interval.
                lastProjected.remove(download.request.id, snapshot)
                if (firstFailure == null) firstFailure = failure
            }
        }
        return firstFailure
    }

    private fun Download.progressSnapshot(): ProgressSnapshot {
        val percent = percentDownloaded
        val percentDeci = if (percent >= 0f && percent.isFinite()) (percent * 10f).roundToInt() else -1
        return ProgressSnapshot(state, bytesDownloaded, contentLength, percentDeci)
    }

    private fun signalChange() {
        _changes.update { it + 1 }
    }
}
