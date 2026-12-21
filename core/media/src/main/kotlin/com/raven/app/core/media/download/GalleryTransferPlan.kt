package com.raven.app.core.media.download

import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.reader.GalleryAudit
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus

/** The empty worker list is a rejected selection. A full book uses the natural page range. */
internal data class GalleryTransferPlan(val pages: List<Int>, val workerDelays: List<Long>) {
    companion object {
        private const val STAGGER_MS = 80L
        private val invalid = GalleryTransferPlan(emptyList(), emptyList())

        fun create(total: Int, selection: List<Int>, workers: Int): GalleryTransferPlan =
            native(total, selection, workers) ?: local(total, selection, workers)

        fun native(total: Int, selection: List<Int>, workers: Int): GalleryTransferPlan? =
            RustParsers.request(713, {
                int(total)
                int(workers)
                int(GalleryDownloadEngine.MAX_PAGE_WORKERS)
                long(STAGGER_MS)
                int(selection.size)
                selection.forEach(::int)
            }) {
                if (!flag()) return@request invalid
                require(total > 0)
                val selected = List(count(4)) { int().also { require(it in 1..total) } }
                require(selected.isEmpty() == selection.isEmpty())
                require((1 until selected.size).all { selected[it - 1] < selected[it] })
                val pages = selected.ifEmpty { (1..total).toList() }
                val workerCount = count(8).also { require(it in 1..minOf(pages.size, GalleryDownloadEngine.MAX_PAGE_WORKERS)) }
                GalleryTransferPlan(pages, List(workerCount) { long().also { require(it >= 0L) } })
            }

        fun local(total: Int, selection: List<Int>, workers: Int): GalleryTransferPlan {
            if (total <= 0 || selection.any { it !in 1..total }) return invalid
            val pages = selection.distinct().sorted().ifEmpty { (1..total).toList() }
            val count = workers.coerceIn(1, minOf(pages.size, GalleryDownloadEngine.MAX_PAGE_WORKERS))
            return GalleryTransferPlan(pages, List(count) { it * STAGGER_MS })
        }
    }
}

/** Commands are evaluated against the latest persisted state under the queue lock. */
internal sealed class GalleryStep(val code: Int) {
    data object Claim : GalleryStep(0)
    data class Begin(val total: Int) : GalleryStep(1)
    data class Page(val sessionBytes: Long, val pageBytes: Long) : GalleryStep(2)
    data class Commit(val requested: List<Int>, val audit: GalleryAudit) : GalleryStep(3)
    data class Wait(val failure: ClassifiedDownloadFailure) : GalleryStep(4)
    data class Fail(val failure: ClassifiedDownloadFailure) : GalleryStep(5)
    data object Interrupted : GalleryStep(6)
    data class Pause(val message: String?) : GalleryStep(7)
    data object Resume : GalleryStep(8)
    data object Retry : GalleryStep(9)
    data class RetryDue(val expectedDeadline: Long) : GalleryStep(10)
}

internal data class GalleryChange(val task: DownloadItem?, val sessionBytes: Long = 0L)

internal fun DownloadItem.galleryChange(event: GalleryStep, now: Long): GalleryChange =
    nativeGalleryChange(event, now) ?: localGalleryChange(event, now)

internal fun DownloadItem.nativeGalleryChange(event: GalleryStep, now: Long): GalleryChange? =
    RustParsers.request(714, {
        int(event.code)
        text(status.name)
        int(completedUnits)
        int(totalUnits)
        int(progressFraction.toRawBits())
        long(downloadedBytes)
        when (event) {
            is GalleryStep.Begin -> int(event.total)
            is GalleryStep.Page -> {
                long(event.sessionBytes)
                long(event.pageBytes)
            }
            is GalleryStep.Commit -> {
                flag(selectedPages.isNotEmpty())
                int(event.audit.totalPages)
                long(event.audit.totalBytes)
                int(event.requested.size)
                event.requested.forEach(::int)
                int(event.audit.validPages.size)
                event.audit.validPages.forEach(::int)
            }
            is GalleryStep.RetryDue -> {
                flag(retryAtEpochMs != null)
                retryAtEpochMs?.let(::long)
                long(event.expectedDeadline)
            }
            else -> Unit
        }
    }) {
        if (!flag()) return@request GalleryChange(null)
        val next = DownloadStatus.valueOf(text())
        val done = int()
        val total = int()
        val fraction = Float.fromBits(int())
        val bytes = long()
        val session = long()
        val clearSelection = flag()
        val keepErrors = flag()
        require(!clearSelection || event is GalleryStep.Commit)
        if (event is GalleryStep.Page || event is GalleryStep.Commit || event is GalleryStep.Begin) {
            require(done in 0..total && fraction in 0f..1f)
        }
        GalleryChange(
            withLifecycle(
                next, event, keepErrors, now,
                done = done, total = total, fraction = fraction, bytes = bytes,
                selection = when {
                    clearSelection -> emptyList()
                    event is GalleryStep.Commit -> event.requested
                    else -> selectedPages
                },
            ),
            session,
        )
    }

// Failure text and retry deadlines are local metadata. They never need to cross JNI.
private fun DownloadItem.withLifecycle(
    next: DownloadStatus,
    event: GalleryStep,
    keepErrors: Boolean,
    now: Long,
    done: Int = completedUnits,
    total: Int = totalUnits,
    fraction: Float = progressFraction,
    bytes: Long = downloadedBytes,
    selection: List<Int> = selectedPages,
): DownloadItem {
    val failure = when (event) {
        is GalleryStep.Wait -> event.failure
        is GalleryStep.Fail -> event.failure
        else -> null
    }
    return copy(
        status = next,
        completedUnits = done,
        totalUnits = total,
        progressFraction = fraction,
        downloadedBytes = bytes,
        selectedPages = selection,
        errorCategory = if (keepErrors) errorCategory else failure?.category,
        errorMessage = if (keepErrors) errorMessage else failure?.message ?: (event as? GalleryStep.Pause)?.message,
        retryAtEpochMs = if (keepErrors) retryAtEpochMs else (event as? GalleryStep.Wait)?.failure?.retryAtEpochMs,
        updatedAt = now,
    )
}

internal fun DownloadItem.localGalleryChange(event: GalleryStep, now: Long): GalleryChange {
    val stale = GalleryChange(null)
    val downloading = status == DownloadStatus.DOWNLOADING
    val next = when (event) {
        GalleryStep.Claim -> if (status == DownloadStatus.QUEUED || downloading) DownloadStatus.DOWNLOADING else return stale
        is GalleryStep.Pause -> if (status in ACTIVE_GALLERY_DOWNLOAD_STATUSES) DownloadStatus.PAUSED else return stale
        GalleryStep.Resume -> when (status) {
            DownloadStatus.PAUSED, DownloadStatus.FAILED, DownloadStatus.RETRY_WAIT -> DownloadStatus.QUEUED
            else -> return stale
        }
        GalleryStep.Retry -> when (status) {
            DownloadStatus.FAILED, DownloadStatus.CANCELLED -> DownloadStatus.QUEUED
            else -> return stale
        }
        is GalleryStep.RetryDue -> if (status == DownloadStatus.RETRY_WAIT && retryAtEpochMs == event.expectedDeadline)
            DownloadStatus.QUEUED else return stale
        else -> {
            if (!downloading) return stale
            when (event) {
                is GalleryStep.Wait -> DownloadStatus.RETRY_WAIT
                is GalleryStep.Fail -> DownloadStatus.FAILED
                GalleryStep.Interrupted -> DownloadStatus.QUEUED
                is GalleryStep.Commit -> DownloadStatus.COMPLETED
                else -> DownloadStatus.DOWNLOADING
            }
        }
    }
    var session = 0L
    val updated = when (event) {
        is GalleryStep.Begin -> {
            if (event.total <= 0) return stale
            copy(completedUnits = 0, totalUnits = event.total, progressFraction = 0f)
        }
        is GalleryStep.Page -> {
            if (completedUnits !in 0 until totalUnits) return stale
            val previous = event.sessionBytes.coerceAtLeast(0L)
            session = previous + event.pageBytes.coerceIn(0L, Long.MAX_VALUE - previous)
            copy(
                completedUnits = completedUnits + 1,
                progressFraction = (completedUnits + 1).toFloat() / totalUnits,
                downloadedBytes = maxOf(downloadedBytes, session),
            )
        }
        is GalleryStep.Commit -> {
            val audit = event.audit
            val valid = audit.validPages.toSet()
            if (event.requested.isEmpty() || !valid.containsAll(event.requested) ||
                valid.any { it !in 1..audit.totalPages }
            ) return stale
            val complete = valid.size == audit.totalPages
            val selective = selectedPages.isNotEmpty() && !complete
            val done = if (selective) event.requested.size else valid.size
            val total = if (selective) done else audit.totalPages
            copy(
                progressFraction = (done.toFloat() / total).coerceIn(0f, 1f),
                completedUnits = done, totalUnits = total, downloadedBytes = audit.totalBytes,
                selectedPages = if (complete) emptyList() else event.requested,
            )
        }
        else -> this
    }
    return GalleryChange(
        updated.withLifecycle(next, event, event is GalleryStep.Begin || event == GalleryStep.Interrupted, now),
        session,
    )
}
