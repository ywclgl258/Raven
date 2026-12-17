@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download

import android.content.Context
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.playback.HlsDownloadSupport
import com.raven.app.core.media.playback.MediaTransportDataSourceFactory
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.MediaTransportHook
import com.raven.app.core.sitespi.SiteRegistry
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Media3-backed MP4 and HLS downloader with a reactive offline library projection. */
class VideoDownloadEngine(
    context: Context,
    private val downloadCaches: DownloadCaches,
    private val transportFactory: MediaTransportDataSourceFactory,
    private val storageRootManager: StorageRootManager,
    downloadStateRepository: DownloadStateRepository,
    private val siteRegistryProvider: () -> SiteRegistry,
    private val applicationScope: CoroutineScope,
    private val dispatchers: AppDispatchers = DefaultAppDispatchers(),
    clockMs: () -> Long = System::currentTimeMillis,
    private val notificationPrivacyProvider: () -> Boolean = { false },
) {
    private val appContext = context.applicationContext

    /** Named daemon pool owned by this engine; [shutdown] releases it for tests and process teardown. */
    private val downloaderExecutor = Executors.newFixedThreadPool(DOWNLOADER_THREAD_COUNT) { work ->
        Thread(work, "raven-video-download").apply { isDaemon = true }
    }
    private val projectionLock = Mutex()
    val generationGuard = DeletionGenerationGuard()
    private val mutationLock = Mutex()
    private val metadata = VideoDownloadMetadata(transportFactory)
    private val projection = VideoDownloadProjection(
        { manager }, downloadStateRepository, storageRootManager, downloadCaches,
        metadata, generationGuard, projectionLock, mutationLock, clockMs,
    )
    private val requests = VideoDownloadRequests(
        appContext, { manager }, storageRootManager, metadata, projection,
        generationGuard, applicationScope, dispatchers, clockMs,
    )
    private val queue = VideoDownloadQueue(
        { manager }, downloadStateRepository, storageRootManager, metadata,
        generationGuard, projectionLock, applicationScope, dispatchers,
    )
    private val retry = VideoDownloadRetry(
        context = appContext,
        manager = { manager },
        siteRegistryProvider = siteRegistryProvider,
        notificationPrivacyProvider = notificationPrivacyProvider,
        deps = VideoDownloadRetryDeps(
            storage = storageRootManager,
            caches = downloadCaches,
            repository = downloadStateRepository,
            metadata = metadata,
            requests = requests,
            generationGuard = generationGuard,
            scope = applicationScope,
            dispatchers = dispatchers,
            clockMs = clockMs,
        ),
    )
    private val removal = VideoDownloadRemoval(
        appContext, { manager }, downloadStateRepository, storageRootManager, downloadCaches,
        requests, retry, generationGuard, mutationLock, applicationScope, dispatchers,
    )
    private val observer = VideoDownloadObserver(
        appContext, metadata, queue, requests, retry, removal, projection,
        applicationScope, dispatchers, notificationPrivacyProvider,
    )
    val changes: StateFlow<Long> = observer.changes

    internal fun isNotificationPrivacySensitive(): Boolean = notificationPrivacyProvider()

    val manager: DownloadManager by lazy {
        val downloaderFactory = HlsDownloadSupport.createDownloaderFactory(
            cache = downloadCaches.downloadCache(),
            upstreamFactoryProvider = { request ->
                val siteId = parseVideoDownloadSiteId(request.id)
                val headers = metadata.decode(request.data)?.headers.orEmpty()
                transportFactory.createFactory(siteId = siteId, extraHeaders = headers)
            },
            hookProvider = { request ->
                parseVideoDownloadSiteId(request.id)?.let { siteRegistryProvider().get(it)?.mediaTransportHook }
                    ?: MediaTransportHook.None
            },
            executor = downloaderExecutor,
        )
        DownloadManager(appContext, DefaultDownloadIndex(downloadCaches.databaseProvider), downloaderFactory).apply {
            maxParallelDownloads = MAX_PARALLEL_DOWNLOADS
            minRetryCount = MIN_RETRY_COUNT
            addListener(observer)
        }
    }

    fun setRequirements(requirements: Requirements) {
        applicationScope.launch(dispatchers.main) { manager.requirements = requirements }
    }

    fun pauseAllForTimeout() = pauseAll()

    fun pauseAll() {
        applicationScope.launch(dispatchers.main) { manager.pauseDownloads() }
    }

    suspend fun pauseAllAndWait() = withContext(dispatchers.main) { manager.pauseDownloads() }

    suspend fun awaitWriteQuiescence(timeoutMs: Long = 5_000L) {
        val idle = withTimeoutOrNull(timeoutMs) {
            withContext(dispatchers.main) {
                // An idle manager has acknowledged pause and has no active cache writers.
                while (!manager.isIdle) delay(100L)
            }
        }
        check(idle != null) { "视频下载尚未停止写入，请稍后重试迁移" }
    }

    fun resumeAll() {
        storageRootManager.checkDownloadsAllowed()
        applicationScope.launch(dispatchers.main) { manager.resumeDownloads() }
    }

    fun enqueue(
        item: MediaItem,
        stream: VideoStream,
        groupName: String = "",
        priority: Int = 0,
        authors: List<AuthorRef> = emptyList(),
        description: String = "",
    ): String = requests.enqueue(item, stream, groupName, priority, authors, description)

    suspend fun setPaused(id: String, paused: Boolean) = withContext(dispatchers.main) {
        if (!paused) storageRootManager.checkDownloadsAllowed()
        val stopReason = if (paused) STOP_REASON_MANUAL_PAUSE else STOP_REASON_WAITING_TURN
        DownloadService.sendSetStopReason(appContext, VideoDownloadService::class.java, id, stopReason, false)
        if (!paused) DownloadService.sendResumeDownloads(appContext, VideoDownloadService::class.java, false)
    }

    suspend fun retryFailed(id: String): Boolean = retry.retry(id)

    suspend fun remove(id: String, sourceRoot: String = "") = removal.remove(id, sourceRoot)

    suspend fun movePriority(id: String, delta: Int) = queue.reorder(id) { it - delta }

    suspend fun prioritize(id: String) = queue.reorder(id) { 0 }

    fun listDownloads(): List<Download> = projection.listDownloads()

    fun decodeMeta(download: Download): VideoDownloadMeta? = metadata.decode(download)

    fun isCached(cacheKey: String, sourceRoot: String = ""): Boolean = downloadCaches.isCached(cacheKey, sourceRoot)

    internal fun removalGeneration(): Long = generationGuard.globalGeneration()

    internal suspend fun <T> withMutationLock(block: suspend () -> T): T = mutationLock.withLock { block() }

    suspend fun projectAllToRepository() = withContext(dispatchers.io) { projection.projectAll() }

    fun shutdown() {
        downloaderExecutor.shutdown()
    }

    companion object {
        const val MAX_PARALLEL_DOWNLOADS: Int = 2
        const val MIN_RETRY_COUNT: Int = 3
        private const val DOWNLOADER_THREAD_COUNT: Int = 3
        const val STOP_REASON_MANUAL_PAUSE: Int = 1
        internal const val STOP_REASON_WAITING_TURN: Int = 2
        const val PROGRESS_POLL_INTERVAL_MS: Long = 500L

        fun mapMedia3State(download: Download): DownloadStatus = when (download.state) {
            Download.STATE_COMPLETED -> DownloadStatus.COMPLETED
            Download.STATE_DOWNLOADING -> DownloadStatus.DOWNLOADING
            Download.STATE_FAILED -> DownloadStatus.FAILED
            Download.STATE_STOPPED -> if (download.isWaitingForTurn()) DownloadStatus.QUEUED else DownloadStatus.PAUSED
            Download.STATE_REMOVING -> DownloadStatus.CANCELLED
            else -> DownloadStatus.QUEUED
        }
    }
}
