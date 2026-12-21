package com.raven.app.core.media.download

import android.content.Context
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.DownloadItem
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
        val waitMs = retryDelay(failure, now, attempt) ?: throw error
        queue.updateDownloading(taskId) { current ->
            current.copy(
                errorCategory = failure.category,
                errorMessage = "${failure.message}；将自动重试 ${attempt + 1} / ${DownloadErrorClassifier.MAX_ATTEMPTS}",
                updatedAt = clockMs(),
            )
        }
        delay(waitMs)
    }

    private fun retryDelay(failure: ClassifiedDownloadFailure, now: Long, attempt: Int): Long? {
        RustParsers.request(703, {
            int(attempt)
            int(DownloadErrorClassifier.MAX_ATTEMPTS)
            flag(failure.retryable)
            long(now)
            long(DownloadErrorClassifier.MAX_AUTO_WAIT_MS)
            flag(failure.retryAtEpochMs != null)
            failure.retryAtEpochMs?.let(::long)
        }) { long() }?.let { decision ->
            if (decision == -2L) throw GalleryRetryWait(failure)
            return decision.takeIf { it in 0L..DownloadErrorClassifier.MAX_AUTO_WAIT_MS }
        }
        if (!failure.retryable) return null
        val autoDelay = DownloadErrorClassifier.automaticDelayMs(failure, now) ?: throw GalleryRetryWait(failure)
        if (attempt == DownloadErrorClassifier.MAX_ATTEMPTS) return null
        return if (failure.retryAtEpochMs != null) autoDelay else DownloadErrorClassifier.backoffMs(attempt)
    }

    suspend fun schedule(task: DownloadItem) {
        val targetRetryAt = task.retryAtEpochMs ?: return
        val delayMs = (targetRetryAt - clockMs()).coerceAtLeast(0L)
        val timer = applicationScope.launch(dispatchers.io, start = CoroutineStart.LAZY) {
            delay(delayMs)
            val requeued = queue.transition(task.id, GalleryStep.RetryDue(targetRetryAt))
            if (requeued != null && canRun()) startForeground()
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
