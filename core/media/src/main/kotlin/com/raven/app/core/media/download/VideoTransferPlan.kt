@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.download

import androidx.media3.exoplayer.offline.Download
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.DownloadStatus
import kotlin.math.roundToInt

/** A snapshot taken on the Media3 application thread after the repository read. */
internal data class VideoQueueRow(
    val id: String,
    val state: Int,
    val reason: Int,
    val blocked: Boolean,
    val priority: Int,
    val createdAt: Long,
)

internal data class VideoQueueDecision(val found: Boolean, val ids: List<String>)

internal class VideoQueueSnapshot(
    private val rows: List<VideoQueueRow>,
    private val reservations: Int,
    private val maxParallel: Int,
) {
    fun plan(target: String? = null, delta: Int? = null): VideoQueueDecision =
        nativePlan(target, delta) ?: localPlan(target, delta)

    fun nativePlan(target: String? = null, delta: Int? = null): VideoQueueDecision? =
        RustParsers.request(711, {
            int(when {
                target == null -> 0
                delta != null -> 1
                else -> 2
            })
            text(target.orEmpty())
            int(delta ?: 0)
            int(maxParallel)
            int(reservations)
            int(VideoDownloadEngine.STOP_REASON_WAITING_TURN)
            int(rows.size)
            rows.forEach {
                int(it.state)
                int(it.reason)
                flag(it.blocked)
                int(it.priority)
                long(it.createdAt)
                text(it.id)
            }
        }) {
            val found = flag()
            val order = indices(rows.size)
            require(found || order.isEmpty())
            if (target == null) require(found && order.size <= maxParallel)
            val ids = order.map { index ->
                val row = rows[index]
                require(!row.blocked && row.state == Download.STATE_STOPPED &&
                    row.reason == VideoDownloadEngine.STOP_REASON_WAITING_TURN)
                row.id
            }
            require(ids.distinct().size == ids.size)
            VideoQueueDecision(found, ids)
        }

    fun localPlan(target: String? = null, delta: Int? = null): VideoQueueDecision {
        val waiting = rows.filter {
            !it.blocked && it.state == Download.STATE_STOPPED && it.reason == VideoDownloadEngine.STOP_REASON_WAITING_TURN
        }.distinctBy { it.id }.sortedWith(
            compareByDescending<VideoQueueRow> { it.priority }.thenBy { it.createdAt }.thenBy { it.id },
        ).map { it.id }
        if (target == null) {
            val occupied = rows.count { activeTransfer(it.state) } + reservations
            return VideoQueueDecision(true, waiting.take((maxParallel - occupied).coerceAtLeast(0)))
        }
        val from = waiting.indexOf(target)
        if (from < 0) return VideoQueueDecision(false, emptyList())
        val to = if (delta == null) 0 else (from.toLong() - delta).coerceIn(0, waiting.lastIndex.toLong()).toInt()
        if (from == to) return VideoQueueDecision(true, emptyList())
        return VideoQueueDecision(true, waiting.toMutableList().apply { add(to, removeAt(from)) })
    }
}

internal fun activeTransfer(state: Int): Boolean =
    state == Download.STATE_DOWNLOADING || state == Download.STATE_QUEUED || state == Download.STATE_RESTARTING

internal data class VideoTransfer(
    val state: Int,
    val reason: Int,
    val percent: Float,
    val bytes: Long,
    val length: Long,
)

internal fun Download.captureTransfer() = VideoTransfer(state, stopReason, percentDownloaded, bytesDownloaded, contentLength)

internal data class VideoTransferPlan(
    val primary: Int,
    val activeCount: Int,
    val status: DownloadStatus,
    val fraction: Float,
    val downloadedBytes: Long,
    val totalBytes: Long?,
    val displayPercent: Int,
    val barPercent: Int,
)

internal fun List<VideoTransfer>.transferPlan(fallback: Float = 0f, previousTotal: Long? = null): VideoTransferPlan =
    nativeTransferPlan(fallback, previousTotal) ?: localTransferPlan(fallback, previousTotal)

internal fun List<VideoTransfer>.nativeTransferPlan(
    fallback: Float = 0f,
    previousTotal: Long? = null,
): VideoTransferPlan? {
    val transfers = this
    if (transfers.isEmpty()) return null
    return RustParsers.request(712, {
        int(VideoDownloadEngine.STOP_REASON_WAITING_TURN)
        int(fallback.toRawBits())
        flag(previousTotal != null)
        previousTotal?.let(::long)
        int(transfers.size)
        transfers.forEach {
            int(it.state)
            int(it.reason)
            int(it.percent.toRawBits())
            long(it.bytes)
            long(it.length)
        }
    }) {
        VideoTransferPlan(
            primary = int().also { require(it in transfers.indices) },
            activeCount = int().also { require(it in 0..transfers.size) },
            status = DownloadStatus.valueOf(text()),
            fraction = Float.fromBits(int()).also { require(it in 0f..1f) },
            downloadedBytes = long().also { require(it >= 0L) },
            totalBytes = if (flag()) long() else null,
            displayPercent = int().also { require(it in -1..100) },
            barPercent = int().also { require(it in 0..100) },
        )
    }
}

internal fun List<VideoTransfer>.localTransferPlan(
    fallback: Float = 0f,
    previousTotal: Long? = null,
): VideoTransferPlan {
    val primary = indexOfFirst { it.state == Download.STATE_DOWNLOADING }.coerceAtLeast(0)
    val row = this[primary]
    val status = when (row.state) {
        Download.STATE_COMPLETED -> DownloadStatus.COMPLETED
        Download.STATE_DOWNLOADING -> DownloadStatus.DOWNLOADING
        Download.STATE_FAILED -> DownloadStatus.FAILED
        Download.STATE_STOPPED -> if (row.reason == VideoDownloadEngine.STOP_REASON_WAITING_TURN)
            DownloadStatus.QUEUED else DownloadStatus.PAUSED
        Download.STATE_REMOVING -> DownloadStatus.CANCELLED
        else -> DownloadStatus.QUEUED
    }
    val fraction = DownloadProgressPresentation.videoFraction(
        row.percent, row.bytes, row.length, status == DownloadStatus.COMPLETED,
        if (status == DownloadStatus.DOWNLOADING || status == DownloadStatus.PAUSED) fallback else 0f,
    )
    return VideoTransferPlan(
        primary, count { activeTransfer(it.state) }, status, fraction, row.bytes.coerceAtLeast(0L),
        row.length.takeIf { it > 0L } ?: previousTotal,
        DownloadProgressPresentation.displayPercent(row.percent, row.bytes, row.length),
        (fraction * 100f).roundToInt().coerceIn(0, 100),
    )
}
