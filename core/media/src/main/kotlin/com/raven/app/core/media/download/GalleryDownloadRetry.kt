package com.raven.app.core.media.download

import android.content.Context
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class GalleryRetryWait(val failure: ClassifiedDownloadFailure) : Exception(failure.message)

/** Shares the existing in-process backoff and WorkManager wakeup with the gallery worker. */
internal class GalleryDownloadRetry(
    private val context: Context?,
    private val queue: GalleryDownloadQueue,
    private val applicationScope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val clockMs: () -> Long,
    private val canRun: () -> Boolean,
    private val startForeground: () -> Boolean,
) {
    suspend fun <T> retryTransient(taskId: String, stage: DownloadStage, action: suspend () -> T): T {
        for (attempt in 1..DownloadErrorClassifier.MAX_ATTEMPTS) {
            try {
                return action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                waitBeforeRetry(taskId, stage, attempt, error)
            }
        }
        error("Unreachable retry loop termination")
    }

    private suspend fun waitBeforeRetry(taskId: String, stage: DownloadStage, attempt: Int, error: Exception) {
        val now = clockMs()
        val failure = DownloadErrorClassifier.classify(error, stage, now)
            .also { DownloadFailureLedger.record(it.category) }
        if (!failure.retryable) throw error
        // Long Retry-After deadlines go to WorkManager, including on the last inline attempt.
        val autoDelay = DownloadErrorClassifier.automaticDelayMs(failure, now) ?: throw GalleryRetryWait(failure)
        if (attempt == DownloadErrorClassifier.MAX_ATTEMPTS) throw error
        val waitMs = if (failure.retryAtEpochMs != null) autoDelay else DownloadErrorClassifier.backoffMs(attempt)
        queue.updateDownloading(taskId) { current ->
            current.copy(
                errorCategory = failure.category,
                errorMessage = "${failure.message}；将自动重试 ${attempt + 1} / ${DownloadErrorClassifier.MAX_ATTEMPTS}",
                updatedAt = clockMs(),
            )
        }
        delay(waitMs)
    }

    suspend fun schedule(task: DownloadItem) {
        val targetRetryAt = task.retryAtEpochMs ?: return
        val delayMs = (targetRetryAt - clockMs()).coerceAtLeast(0L)
        val timer = applicationScope.launch(dispatchers.io, start = CoroutineStart.LAZY) {
            delay(delayMs)
            val requeued = queue.updateIf(
                id = task.id,
                predicate = { it.status == DownloadStatus.RETRY_WAIT && it.retryAtEpochMs == targetRetryAt },
            ) { it.requeued(clockMs()) }
            if (requeued && canRun()) startForeground()
        }
        try {
            if (!queue.registerRetryTimer(task.id, targetRetryAt, timer)) {
                timer.cancel()
                return
            }
            context?.let { appContext ->
                withDownloadFallback("GalleryDownloadEngine", "Unable to schedule gallery retry wakeup", Unit) {
                    GalleryRetryWakeupWorker.schedule(appContext, task.id, delayMs)
                }
            }
            timer.start()
        } catch (failure: Exception) {
            timer.cancel()
            throw failure
        }
    }
}
