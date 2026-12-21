@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download

import android.content.Context
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import com.raven.app.core.media.MediaEffect.*
import com.raven.app.core.media.MediaEvent
import com.raven.app.core.media.driveMedia
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.SiteRegistry
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Refreshes expired streams while preserving the method, quality and existing cache identity. */
internal class VideoDownloadRetry(
    private val context: Context,
    private val manager: () -> DownloadManager,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val notificationPrivacyProvider: () -> Boolean,
    private val deps: VideoDownloadRetryDeps,
) {
    private val refreshedOnce = ConcurrentHashMap.newKeySet<String>()
    private val refreshJobs = ConcurrentHashMap<String, Job>()

    fun clear(id: String) {
        refreshedOnce.remove(id)
        refreshJobs.remove(id)?.cancel()
    }

    fun onFailed(download: Download, finalException: Exception?) {
        val id = download.request.id
        val meta = deps.metadata.decode(download)
        val failureDetail = finalException?.let {
            DownloadErrorClassifier.classify(it, DownloadStage.DOWNLOADING_PAGE, deps.clockMs())
                .also { failure -> DownloadFailureLedger.record(failure.category) }
                .message
        } ?: "视频下载失败"
        var notify = false
        var retry = false
        val job = synchronized(deps.generationGuard) {
            val state = (if (deps.generationGuard.isRemoving(id)) 1 else 0) or
                (if (refreshJobs.containsKey(id)) 2 else 0) or
                (if (id in refreshedOnce) 4 else 0)
            driveMedia(MediaEvent.AUTO_REFRESH, state) { effect ->
                when (effect) {
                    REFRESH_STREAM -> retry = refreshedOnce.add(id)
                    NOTIFY_FAILURE -> notify = true
                    else -> error("Unexpected automatic video retry operation $effect")
                }
            }
            if (retry) {
                val generation = deps.generationGuard.currentGeneration(id)
                val refresh = deps.scope.launch(deps.dispatchers.io, start = CoroutineStart.LAZY) {
                    val submitted = withDownloadFallback("VideoDownloadEngine", "Unable to refresh a failed video stream", false) {
                        val stream = meta?.let { refreshStream(it) }
                        ensureActive()
                        if (meta == null || stream == null) return@withDownloadFallback false
                        deps.requests.submit(meta, stream, expectedGeneration = generation)
                        true
                    }
                    ensureActive()
                    if (!submitted && !deps.generationGuard.isStale(id, generation)) notifyFailure(id, meta, failureDetail)
                }
                refreshJobs[id] = refresh
                refresh.invokeOnCompletion { refreshJobs.remove(id, refresh) }
                refresh
            } else {
                null
            }
        }
        job?.start()
        if (notify && !deps.generationGuard.isRemoving(id)) notifyFailure(id, meta, failureDetail)
    }

    suspend fun retry(id: String): Boolean = withContext(deps.dispatchers.io) {
        deps.storage.checkDownloadsAllowed()
        val generation = deps.generationGuard.currentGeneration(id)
        refreshJobs[id]?.join()
        if (deps.requests.isSubmitted(id) || deps.generationGuard.isRemoving(id)) return@withContext false
        val index = manager().downloadIndex
        val current = index.getDownload(id)
        if (!retryPlan(current?.state).allowed) return@withContext false
        val meta = current?.let(deps.metadata::decode) ?: recoverVideoDownloadMeta(id, deps.storage, deps.repository)
            ?: error("无法读取视频下载元数据")
        val freshStream = refreshStream(meta) ?: error(
            if (meta.isSiteDownload == null) "原清晰度 ${meta.quality} 暂不可用"
            else "所选下载方式暂不可用（${meta.quality}）",
        )
        val recheckState = index.getDownload(id)?.state
        val retry = retryPlan(recheckState)
        if (!retry.allowed || deps.requests.isSubmitted(id) || deps.generationGuard.isStale(id, generation)) {
            return@withContext false
        }
        if (retry.discardSpans) {
            // Re-adding a terminal request restarts Media3 without triggering a delete of its Room row.
            deps.caches.discardDamagedSpans(id)
        }
        refreshedOnce.remove(id)
        withContext(deps.dispatchers.main) submit@{
            if (deps.generationGuard.isStale(id, generation) || deps.requests.isSubmitted(id)) return@submit false
            deps.requests.submit(meta, freshStream, expectedGeneration = generation)
            true
        }
    }

    private data class RetryPlan(val allowed: Boolean, val discardSpans: Boolean)

    private fun retryPlan(state: Int?): RetryPlan {
        var allowed = false
        var discard = false
        driveMedia(MediaEvent.MANUAL_RETRY, state ?: -1) { effect ->
            when (effect) {
                ALLOW_RETRY -> allowed = true
                DISCARD_SPANS -> discard = true
                else -> error("Unexpected manual video retry operation $effect")
            }
        }
        return RetryPlan(allowed, discard)
    }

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
