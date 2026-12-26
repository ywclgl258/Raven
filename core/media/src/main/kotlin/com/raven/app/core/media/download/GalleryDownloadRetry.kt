package com.raven.app.core.media.download

import android.content.Context
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.model.DownloadItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    suspend fun <T> retryTransient(
        taskId: String,
        stage: DownloadStage,
        onRateLimited: (Long) -> Unit = {},
        action: suspend () -> T,
    ): T = retryDownload(file = false, stage, clockMs, onRetry = { retry ->
        if (retry.rateLimited) onRateLimited(retry.waitMs)
        queue.updateDownloading(taskId) { current ->
            current.copy(
                errorCategory = retry.failure.category,
                errorMessage = retry.message,
                updatedAt = clockMs(),
            )
        }
        delay(retry.waitMs)
    }) { action() }

    /** Return a due row to the caller before WorkManager reports foreground startup success. */
    suspend fun schedule(task: DownloadItem): Boolean {
        val targetRetryAt = task.retryAtEpochMs ?: return false
        val due = GalleryStep.RetryDue(targetRetryAt)
        fun DownloadItem.timer() = scheduleDownload(
            ScheduleEvent.TIMER, clockMs(), active = false, online = canRun(), writable = true,
            expectedDeadline = targetRetryAt,
        )
        val first = task.timer()
        if (first.action == ScheduleAction.QUEUE) return queue.requeue(task.id, due)
        if (first.action != ScheduleAction.WAIT) return false
        val timer = applicationScope.launch(dispatchers.io, start = CoroutineStart.LAZY) {
            var plan = first
            while (plan.action == ScheduleAction.WAIT) {
                delay(plan.waitMs)
                plan = queue.getTask(task.id)?.timer() ?: return@launch
            }
            if (plan.action == ScheduleAction.QUEUE && queue.requeue(task.id, due) && canRun()) {
                startForeground()
            }
        }
        try {
            if (!queue.registerRetryTimer(task.id, targetRetryAt, timer)) {
                timer.cancel()
                return false
            }
            context?.let { appContext ->
                withDownloadFallback("GalleryDownloadEngine", "Unable to schedule gallery retry wakeup", Unit) {
                    GalleryRetryWakeupWorker.schedule(appContext, task.id, first.waitMs)
                }
            }
            timer.start()
        } catch (failure: Exception) {
            timer.cancel()
            throw failure
        }
        return false
    }
}
