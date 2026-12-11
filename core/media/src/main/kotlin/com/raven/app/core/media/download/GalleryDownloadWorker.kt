package com.raven.app.core.media.download

import android.content.Context
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.formatByteSize
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.reader.DownloadLinkSession
import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.reader.downloadPageInSession
import com.raven.app.core.media.reader.openDownloadLinkSession
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.raven.app.core.media.reader.commitDownload

/** Runs an exclusive gallery claim through preparation, bounded page transfers, and commit. */
internal class GalleryDownloadWorker(
    private val context: Context?,
    private val pages: GalleryPageRepository,
    private val storage: StorageRootManager,
    private val queue: GalleryDownloadQueue,
    private val retries: GalleryDownloadRetry,
    private val dispatchers: AppDispatchers,
    private val clockMs: () -> Long,
    private val canRun: () -> Boolean,
    private val preferOriginalProvider: suspend (MediaItem) -> Boolean,
    private val concurrencyProvider: suspend (SiteId) -> Int,
    private val notificationPrivacyProvider: () -> Boolean,
) {
    suspend fun execute(task: DownloadItem, layout: StorageLayout) {
        var stage = DownloadStage.PREPARING
        try {
            if (!queue.isClaimed(task.id, currentCoroutineContext()[Job], canRun)) return
            currentCoroutineContext().ensureActive()
            val item = task.toGalleryMediaItem()
            val quality = GalleryDownloadQuality.fromValue(task.quality)
            val detail = retries.retryTransient(task.id, stage) { pages.prepareDownload(item, layout, quality) }
            val requestedPages = task.selectedPages.distinct().sorted().ifEmpty { (1..detail.pageCount).toList() }
            check(requestedPages.isNotEmpty() && requestedPages.all { it in 1..detail.pageCount }) {
                "所选页码超出本图集范围 (1..${detail.pageCount})"
            }
            val preferOriginal = quality?.preferOriginal ?: withDownloadFallback(
                "GalleryDownloadEngine", "Unable to read image preference", false,
            ) { preferOriginalProvider(item) }
            resetProgress(task.id, requestedPages.size)
            val workerCount = concurrencyProvider(task.siteId).coerceIn(1, GalleryDownloadEngine.MAX_PAGE_WORKERS)
                .coerceAtMost(requestedPages.size)

            val linkSession = pages.openDownloadLinkSession(item, layout)
            stage = DownloadStage.DOWNLOADING_PAGE
            try {
                downloadPages(task.id, detail, layout, requestedPages, preferOriginal, quality, workerCount, linkSession)
            } finally {
                withContext(NonCancellable + dispatchers.io) {
                    withDownloadFallback("GalleryDownloadEngine", "Unable to save gallery page index", Unit) {
                        linkSession.flush()
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            stage = DownloadStage.COMMITTING
            val audit = pages.commitDownload(task.siteId, task.mediaId, layout, requestedPages.toSet(), quality)
            if (audit.isComplete) {
                withDownloadFallback("GalleryDownloadEngine", "Unable to save gallery recovery index", Unit) {
                    storage.saveGallerySidecar(task, audit, layout, clockMs())
                }
            }
            complete(task, requestedPages, audit)
        } catch (wait: GalleryRetryWait) {
            waitForRetry(task.id, wait.failure)
        } catch (cancelled: CancellationException) {
            restoreQueueAfterCancellation(task.id)
            throw cancelled
        } catch (error: Exception) {
            fail(task, stage, error)
        }
    }

    private suspend fun resetProgress(id: String, total: Int) {
        queue.updateDownloading(id) {
            it.copy(completedUnits = 0, totalUnits = total, progressFraction = 0f, updatedAt = clockMs())
        }
    }

    private suspend fun downloadPages(
        id: String,
        detail: GalleryDetail,
        layout: StorageLayout,
        requestedPages: List<Int>,
        preferOriginal: Boolean,
        quality: GalleryDownloadQuality?,
        workerCount: Int,
        linkSession: DownloadLinkSession,
    ) = coroutineScope {
        val nextIndex = AtomicInteger(0)
        val progressLock = Mutex()
        var completed = 0
        var bytes = 0L
        val total = requestedPages.size
        suspend fun recordPage(pageBytes: Long) = progressLock.withLock {
            completed += 1
            bytes += pageBytes
            queue.updateDownloading(id) { current ->
                current.copy(
                    completedUnits = completed.coerceAtMost(total),
                    totalUnits = total,
                    progressFraction = (completed.toFloat() / total).coerceIn(0f, 1f),
                    downloadedBytes = maxOf(current.downloadedBytes, bytes),
                    errorCategory = null,
                    errorMessage = null,
                    updatedAt = clockMs(),
                )
            }
        }
        List(workerCount) { workerIndex ->
            async {
                if (workerIndex > 0) delay(workerIndex * WORKER_STAGGER_DELAY_MS)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val pageIndex = requestedPages.getOrNull(nextIndex.getAndIncrement()) ?: break
                    val (_, pageBytes) = retries.retryTransient(id, DownloadStage.DOWNLOADING_PAGE) {
                        pages.downloadPageInSession(detail, pageIndex, layout, preferOriginal, quality, linkSession)
                    }
                    recordPage(pageBytes)
                }
            }
        }.awaitAll()
    }

    private suspend fun complete(task: DownloadItem, requestedPages: List<Int>, audit: GalleryAudit) {
        // If the last missing pages were repaired, the completed task represents the full book.
        val selective = task.selectedPages.isNotEmpty() && !audit.isComplete
        val valid = audit.validPages.toSet()
        val completed = if (selective) requestedPages.count { it in valid } else valid.size
        val total = if (selective) requestedPages.size else audit.totalPages
        val changed = queue.updateDownloading(task.id) { current ->
            current.copy(
                status = DownloadStatus.COMPLETED,
                progressFraction = if (total > 0) (completed.toFloat() / total).coerceIn(0f, 1f) else 1f,
                completedUnits = completed,
                totalUnits = total,
                downloadedBytes = audit.totalBytes,
                selectedPages = if (audit.isComplete) emptyList() else requestedPages,
                errorCategory = null,
                errorMessage = null,
                retryAtEpochMs = null,
                updatedAt = clockMs(),
            )
        }
        if (!changed) return
        val summary = "$completed 页"
        val notificationDetail = if (audit.totalBytes > 0L) {
            "$summary · ${formatByteSize(audit.totalBytes)}"
        } else {
            summary
        }
        DownloadNotifications.notifyDownloadCompleted(
            context, task.id, task.title, isVideo = false,
            detail = notificationDetail, privacySensitive = notificationPrivacyProvider(),
        )
    }

    private suspend fun waitForRetry(id: String, failure: ClassifiedDownloadFailure) {
        val updated = queue.updateDownloading(id) { current ->
            current.copy(
                status = DownloadStatus.RETRY_WAIT,
                errorCategory = failure.category,
                errorMessage = failure.message,
                retryAtEpochMs = failure.retryAtEpochMs,
                updatedAt = clockMs(),
            )
        }
        if (updated) queue.getTask(id)?.takeIf { it.status == DownloadStatus.RETRY_WAIT }?.let { retries.schedule(it) }
    }

    private suspend fun restoreQueueAfterCancellation(id: String) = withContext(NonCancellable + dispatchers.io) {
        withDownloadFallback("GalleryDownloadEngine", "Unable to requeue a cancelled gallery download", Unit) {
            queue.updateDownloading(id) { current -> current.copy(status = DownloadStatus.QUEUED, updatedAt = clockMs()) }
        }
    }

    private suspend fun fail(task: DownloadItem, stage: DownloadStage, error: Exception) {
        val failure = DownloadErrorClassifier.classify(error, stage, clockMs())
            .also { DownloadFailureLedger.record(it.category) }
        if (failure.category == DownloadErrorCategory.UNKNOWN) {
            RavenLog.w("GalleryDownloadEngine", "Gallery download failed during $stage", error)
        }
        val changed = queue.updateDownloading(task.id) { current ->
            current.copy(
                status = DownloadStatus.FAILED,
                errorCategory = failure.category,
                errorMessage = failure.message,
                retryAtEpochMs = null,
                updatedAt = clockMs(),
            )
        }
        if (!changed) return
        DownloadNotifications.notifyDownloadFailed(
            context, task.id, task.title, isVideo = false,
            errorDetail = failure.message, privacySensitive = notificationPrivacyProvider(),
        )
    }

    private companion object {
        const val WORKER_STAGGER_DELAY_MS = 80L
    }
}
