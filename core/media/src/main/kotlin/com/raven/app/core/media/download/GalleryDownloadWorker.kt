package com.raven.app.core.media.download

import android.content.Context
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.formatByteSize
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.download.GalleryOperation.*
import com.raven.app.core.media.reader.DownloadLinkSession
import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.reader.downloadPageInSession
import com.raven.app.core.media.reader.openDownloadLinkSession
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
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
        val transfer = Transfer(task, layout)
        var operation = CLAIM
        var result = GalleryOutcome.OK
        try {
            while (operation != DONE) {
                result = transfer.perform(operation, result)
                operation = operation.next(result)
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                transfer.terminate(operation, GalleryOutcome.CANCELLED, cancelled)
            }
            throw cancelled
        } catch (wait: DownloadRetryWait) {
            transfer.terminate(operation, GalleryOutcome.WAIT, wait)
        } catch (error: Exception) {
            transfer.terminate(operation, GalleryOutcome.ERROR, error)
        }
    }

    /** Only this coroutine owns the live repository/session handles between native transitions. */
    private inner class Transfer(val task: DownloadItem, val layout: StorageLayout) {
        private val item by lazy(LazyThreadSafetyMode.NONE) { task.toGalleryMediaItem() }
        private val quality = GalleryDownloadQuality.fromValue(task.quality)
        private var stage = DownloadStage.PREPARING
        private lateinit var detail: GalleryDetail
        private lateinit var plan: GalleryTransferPlan
        private lateinit var links: DownloadLinkSession
        private lateinit var audit: GalleryAudit
        private lateinit var completed: DownloadItem
        private var preferOriginal = false

        suspend fun perform(operation: GalleryOperation, previous: GalleryOutcome): GalleryOutcome {
            when (operation) {
                CLAIM -> if (!queue.isClaimed(task.id, currentCoroutineContext()[Job], canRun)) return GalleryOutcome.STALE
                PREPARE -> {
                    currentCoroutineContext().ensureActive()
                    detail = retries.retryTransient(task.id, stage) { pages.prepareDownload(item, layout, quality) }
                    plan = GalleryTransferPlan.create(detail.pageCount, task.selectedPages, concurrencyProvider(task.siteId))
                    check(plan.pages.isNotEmpty()) { "所选页码超出本图集范围 (1..${detail.pageCount})" }
                    preferOriginal = quality?.preferOriginal ?: withDownloadFallback(
                        "GalleryDownloadEngine", "Unable to read image preference", false,
                    ) { preferOriginalProvider(item) }
                }
                BEGIN -> {
                    if (queue.transition(task.id, GalleryStep.Begin(plan.pages.size)) == null) return GalleryOutcome.STALE
                    links = pages.openDownloadLinkSession(item, layout)
                    stage = DownloadStage.DOWNLOADING_PAGE
                }
                TRANSFER -> {
                    val saved = downloadPages(task.id, detail, layout, plan, preferOriginal, quality, links)
                    if (!saved) return GalleryOutcome.STALE
                }
                FLUSH -> {
                    withContext(NonCancellable + dispatchers.io) {
                        withDownloadFallback("GalleryDownloadEngine", "Unable to save gallery page index", Unit) {
                            links.flush()
                        }
                    }
                    return previous
                }
                COMMIT -> {
                    currentCoroutineContext().ensureActive()
                    stage = DownloadStage.COMMITTING
                    audit = pages.commitDownload(task.siteId, task.mediaId, layout, plan.pages.toSet(), quality)
                    if (!audit.isComplete) return GalleryOutcome.PARTIAL
                }
                RECOVERY -> withDownloadFallback("GalleryDownloadEngine", "Unable to save gallery recovery index", Unit) {
                    storage.saveGallerySidecar(task, audit, layout, clockMs())
                }
                COMPLETE -> {
                    completed = queue.transition(task.id, GalleryStep.Commit(plan.pages, audit))?.task ?: return GalleryOutcome.STALE
                }
                NOTIFY -> notifyCompletion(completed, audit)
                else -> error("Unexpected gallery worker operation $operation")
            }
            return GalleryOutcome.OK
        }

        suspend fun terminate(operation: GalleryOperation, result: GalleryOutcome, cause: Exception) {
            var next = operation.next(result)
            if (next == FLUSH) {
                perform(next, result)
                next = next.next(result)
            }
            when (next) {
                REQUEUE -> restoreQueueAfterCancellation(task.id)
                RETRY -> waitForRetry(task.id, (cause as DownloadRetryWait).failure)
                FAIL -> fail(task, stage, cause)
                else -> error("Unexpected gallery termination $next")
            }
        }
    }

    private suspend fun downloadPages(
        id: String,
        detail: GalleryDetail,
        layout: StorageLayout,
        plan: GalleryTransferPlan,
        preferOriginal: Boolean,
        quality: GalleryDownloadQuality?,
        linkSession: DownloadLinkSession,
    ) = coroutineScope {
        val schedule = GalleryPageSchedule(plan)
        val progressLock = Mutex()
        var sessionBytes = 0L
        plan.workerDelays.mapIndexed { worker, delayMs ->
            async {
                if (delayMs > 0) delay(delayMs)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val (index, pageBytes) = retries.retryTransient(
                        id, DownloadStage.DOWNLOADING_PAGE,
                        onRateLimited = { wait -> schedule.rateLimited(worker, wait) },
                    ) {
                        val index = schedule.next(worker) ?: return@retryTransient null
                        val (_, size) = pages.downloadPageInSession(
                            detail, plan.pages[index], layout, preferOriginal, quality, linkSession,
                        )
                        index to size
                    } ?: break
                    progressLock.withLock {
                        currentCoroutineContext().ensureActive()
                        val saved = queue.transition(id, GalleryStep.Page(sessionBytes, pageBytes))
                        schedule.saved(worker, index, saved != null)
                        if (saved != null) sessionBytes = saved.sessionBytes
                    }
                }
            }
        }.awaitAll()
        schedule.complete
    }

    private fun notifyCompletion(completed: DownloadItem, audit: GalleryAudit) {
        val summary = "${completed.completedUnits} 页"
        val notificationDetail = if (audit.totalBytes > 0L) {
            "$summary · ${formatByteSize(audit.totalBytes)}"
        } else {
            summary
        }
        DownloadNotifications.notifyDownloadCompleted(
            context, completed.id, completed.title, isVideo = false,
            detail = notificationDetail, privacySensitive = notificationPrivacyProvider(),
        )
    }

    private suspend fun waitForRetry(id: String, failure: ClassifiedDownloadFailure) {
        DownloadFailureLedger.record(failure.category)
        val waiting = queue.transition(id, GalleryStep.Wait(failure))?.task ?: return
        retries.schedule(waiting)
    }

    private suspend fun restoreQueueAfterCancellation(id: String) = withContext(NonCancellable + dispatchers.io) {
        withDownloadFallback("GalleryDownloadEngine", "Unable to requeue a cancelled gallery download", Unit) {
            queue.transition(id, GalleryStep.Interrupted)
        }
    }

    private suspend fun fail(task: DownloadItem, stage: DownloadStage, error: Exception) {
        val failure = DownloadErrorClassifier.classify(error, stage, clockMs())
            .also { DownloadFailureLedger.record(it.category) }
        if (failure.category == DownloadErrorCategory.UNKNOWN) {
            RavenLog.w("GalleryDownloadEngine", "Gallery download failed during $stage", error)
        }
        if (queue.transition(task.id, GalleryStep.Fail(failure)) == null) return
        DownloadNotifications.notifyDownloadFailed(
            context, task.id, task.title, isVideo = false,
            errorDetail = failure.message, privacySensitive = notificationPrivacyProvider(),
        )
    }
}
