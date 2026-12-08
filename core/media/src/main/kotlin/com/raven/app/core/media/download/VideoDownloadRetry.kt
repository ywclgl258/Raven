@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download

import android.content.Context
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.SiteRegistry
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Refreshes expired streams while preserving the method, quality and existing cache identity. */
internal class VideoDownloadRetry(
    private val context: Context,
    private val manager: () -> DownloadManager,
    private val storage: StorageRootManager,
    private val caches: DownloadCaches,
    private val repository: DownloadStateRepository,
    private val metadata: VideoDownloadMetadata,
    private val requests: VideoDownloadRequests,
    private val generationGuard: DeletionGenerationGuard,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val clockMs: () -> Long,
    private val notificationPrivacyProvider: () -> Boolean,
) {
    private val refreshedOnce = ConcurrentHashMap.newKeySet<String>()
    private val refreshJobs = ConcurrentHashMap<String, Job>()

    fun clear(id: String) {
        refreshedOnce.remove(id)
        refreshJobs.remove(id)?.cancel()
    }

    fun onFailed(download: Download, finalException: Exception?) {
        val id = download.request.id
        val meta = metadata.decode(download)
        val failureDetail = finalException?.let {
            DownloadErrorClassifier.classify(it, DownloadStage.DOWNLOADING_PAGE, clockMs())
                .also { failure -> DownloadFailureLedger.record(failure.category) }
                .message
        } ?: "视频下载失败"
        val job = synchronized(generationGuard) {
            if (generationGuard.isRemoving(id)) return
            if (refreshJobs.containsKey(id)) return
            if (refreshedOnce.add(id)) {
                val generation = generationGuard.currentGeneration(id)
                val refresh = scope.launch(dispatchers.io, start = CoroutineStart.LAZY) {
                    val submitted = withDownloadFallback("VideoDownloadEngine", "Unable to refresh a failed video stream", false) {
                        val stream = meta?.let { refreshStream(it) }
                        ensureActive()
                        if (meta == null || stream == null) return@withDownloadFallback false
                        requests.submit(meta, stream, expectedGeneration = generation)
                        true
                    }
                    ensureActive()
                    if (!submitted && !generationGuard.isStale(id, generation)) notifyFailure(id, meta, failureDetail)
                }
                refreshJobs[id] = refresh
                refresh.invokeOnCompletion { refreshJobs.remove(id, refresh) }
                refresh
            } else {
                null
            }
        }
        if (job != null) job.start() else if (!generationGuard.isRemoving(id)) notifyFailure(id, meta, failureDetail)
    }

    suspend fun retry(id: String): Boolean = withContext(dispatchers.io) {
        storage.checkDownloadsAllowed()
        val generation = generationGuard.currentGeneration(id)
        refreshJobs[id]?.join()
        if (requests.isSubmitted(id) || generationGuard.isRemoving(id)) return@withContext false
        val index = manager().downloadIndex
        val current = index.getDownload(id)
        if (!isRetryableState(current?.state)) return@withContext false
        val meta = current?.let(metadata::decode) ?: recoverVideoDownloadMeta(id, storage, repository)
            ?: error("无法读取视频下载元数据")
        val freshStream = refreshStream(meta) ?: error(
            if (meta.isSiteDownload == null) "原清晰度 ${meta.quality} 暂不可用"
            else "所选下载方式暂不可用（${meta.quality}）",
        )
        val recheckState = index.getDownload(id)?.state
        if (!isRetryableState(recheckState) || requests.isSubmitted(id) || generationGuard.isStale(id, generation)) {
            return@withContext false
        }
        if (recheckState == Download.STATE_COMPLETED) {
            // Re-adding a terminal request restarts Media3 without triggering a delete of its Room row.
            caches.discardDamagedSpans(id)
        }
        refreshedOnce.remove(id)
        withContext(dispatchers.main) submit@{
            if (generationGuard.isStale(id, generation) || requests.isSubmitted(id)) return@submit false
            requests.submit(meta, freshStream, expectedGeneration = generation)
            true
        }
    }

    private fun isRetryableState(state: Int?): Boolean =
        state == null || state == Download.STATE_FAILED || state == Download.STATE_COMPLETED

    private suspend fun refreshStream(meta: VideoDownloadMeta): VideoStream? {
        val source = siteRegistryProvider().get(meta.siteId)?.videoSource ?: return null
        return selectVideoDownloadRetryStream(source.refreshDownloadStreams(meta.url), meta.quality, meta.isSiteDownload)
    }

    private fun notifyFailure(id: String, meta: VideoDownloadMeta?, detail: String) {
        DownloadNotifications.notifyDownloadFailed(
            context, id, meta?.title.orEmpty(), isVideo = true,
            errorDetail = detail, privacySensitive = notificationPrivacyProvider(),
        )
    }
}
