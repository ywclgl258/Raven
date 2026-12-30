package com.raven.app.core.media.download

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.DownloadItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class ScheduleEvent { RESUME, RETRY, RECOVER, WAKE, CHECK, TIMER, PAUSE, INTERRUPT, CLAIM, CONTINUE, PUBLISHED }

internal enum class ScheduleAction { IGNORE, QUEUE, START, WAIT, JOIN, RETRY_LATER, PAUSE, CLAIM, NOTIFY }

internal data class DownloadSchedule(val action: ScheduleAction, val waitMs: Long)

internal fun DownloadItem.scheduleDownload(
    event: ScheduleEvent,
    now: Long,
    active: Boolean,
    online: Boolean,
    writable: Boolean,
    expectedDeadline: Long? = null,
    owner: DownloadItem? = null,
): DownloadSchedule = checkNotNull(RustParsers.request(858, {
    if (owner != null) {
        require(owner.id == id)
        text("FILE_RUN")
        text(owner.kind.name)
        long(owner.createdAt)
        long(createdAt)
        flag(expectedDeadline != null)
        expectedDeadline?.let(::long)
    }
    text(event.name)
    text(kind.name)
    text(status.name)
    long(now)
    flag(retryAtEpochMs != null)
    retryAtEpochMs?.let(::long)
    flag(active)
    flag(online)
    flag(writable)
    if (owner == null && event == ScheduleEvent.TIMER) long(requireNotNull(expectedDeadline))
}) {
    val action = ScheduleAction.valueOf(text())
    DownloadSchedule(action, if (action == ScheduleAction.WAIT) long().also { require(it > 0) } else 0L)
}) { "Rust download scheduling (op 858) unavailable" }

internal sealed interface DownloadRetry {
    data class Stop(val failure: ClassifiedDownloadFailure) : DownloadRetry
    data class Defer(val failure: ClassifiedDownloadFailure) : DownloadRetry
    data class Inline(
        val failure: ClassifiedDownloadFailure,
        val attempt: Int,
        val waitMs: Long,
        val rateLimited: Boolean,
    ) : DownloadRetry {
        val message: String get() = "${failure.message}；将自动重试 $attempt / ${DownloadErrorClassifier.MAX_ATTEMPTS}"
    }
}

/** Only a failed transfer needs a native transition. The host owns the suspending operation. */
internal suspend inline fun <T> retryDownload(
    file: Boolean,
    stage: DownloadStage,
    clockMs: () -> Long,
    onRetry: (DownloadRetry.Inline) -> Unit,
    transfer: () -> T,
): T {
    var attempt = 1
    while (true) {
        currentCoroutineContext().ensureActive()
        try {
            return transfer()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            val retry = DownloadErrorClassifier.facts(error, stage).retry(file, clockMs(), attempt)
            DownloadFailureLedger.record(retry.failure.category)
            onRetry(retry)
            attempt = retry.attempt
        }
    }
}
