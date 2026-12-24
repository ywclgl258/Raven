package com.raven.app.core.database.repository

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.GalleryPriorityRow
import com.raven.app.core.database.domain.MAX_DATABASE_PACKET_BYTES
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus

/** A consistent Room snapshot. Decode tag JSON only for rows that the caller needs. */
class GalleryQueueSnapshot internal constructor(
    val runnableCount: Int,
    private val notification: DownloadItemEntity?,
    private val candidate: DownloadItemEntity?,
    private val waiting: List<DownloadItemEntity>,
) {
    val primary: DownloadItem? get() = notification?.toDomain()
    val next: DownloadItem? get() = candidate?.toDomain()
    val retries: List<DownloadItem> get() = waiting.map { it.toDomain() }
}

private val DownloadStatus.queueCode: Int
    get() = when (this) {
        DownloadStatus.QUEUED -> 1
        DownloadStatus.DOWNLOADING -> 2
        DownloadStatus.PAUSED -> 3
        DownloadStatus.RETRY_WAIT -> 4
        DownloadStatus.COMPLETED -> 5
        DownloadStatus.FAILED -> 6
        DownloadStatus.CANCELLED -> 7
    }

private val DownloadItemEntity.runnable: Boolean
    get() = status == DownloadStatus.DOWNLOADING || status == DownloadStatus.QUEUED

private val DownloadItemEntity.reorderable: Boolean
    get() = status != DownloadStatus.COMPLETED && status != DownloadStatus.CANCELLED

private val queueOrder = compareByDescending<DownloadItemEntity> { it.priority }.thenBy { it.createdAt }

private fun RustParsers.Packet.queueRows(rows: List<DownloadItemEntity>, includeErrors: Boolean) {
    int(rows.size)
    rows.forEach { row ->
        int(row.status.queueCode)
        int(row.priority)
        long(row.createdAt)
        if (includeErrors) flag(row.errorCategory == DownloadErrorCategory.STORAGE)
    }
}

internal fun List<DownloadItemEntity>.gallerySnapshot(): GalleryQueueSnapshot {
    if (isEmpty()) return GalleryQueueSnapshot(0, null, null, emptyList())
    val rows = this
    if (4L + 20L * rows.size > MAX_DATABASE_PACKET_BYTES) return oversizedSnapshot()
    return checkNotNull(RustParsers.request(250, { queueRows(rows, includeErrors = true) }) {
        fun optionalRow() = int().let { index ->
            require(index == -1 || index in rows.indices)
            rows.getOrNull(index)
        }
        val count = int().also { require(it in 0..rows.size) }
        val primary = optionalRow()
        val next = optionalRow()
        require(if (count == 0) next == null else next?.runnable == true)
        require(primary == null || primary.status == DownloadStatus.DOWNLOADING || primary.errorCategory == DownloadErrorCategory.STORAGE)
        val retry = indices(rows.size)
        require((1 until retry.size).all { retry[it - 1] < retry[it] })
        val waiting = retry.map { index -> rows[index].also { require(it.status == DownloadStatus.RETRY_WAIT) } }
        GalleryQueueSnapshot(count, primary, next, waiting)
    }) { "Rust download snapshot (op 250) unavailable" }
}

private fun List<DownloadItemEntity>.oversizedSnapshot(): GalleryQueueSnapshot =
    GalleryQueueSnapshot(
        runnableCount = count { it.runnable },
        notification = firstOrNull { it.status == DownloadStatus.DOWNLOADING }
            ?: firstOrNull { it.errorCategory == DownloadErrorCategory.STORAGE },
        candidate = asSequence().filter { it.runnable }.minWithOrNull(queueOrder),
        waiting = filter { it.status == DownloadStatus.RETRY_WAIT },
    )

/** The SQL projection is already in scheduler order and excludes terminal rows. */
internal fun List<GalleryPriorityRow>.nativePriorityChanges(id: String, delta: Int): Map<String, Int>? {
    val target = indexOfFirst { it.id == id }
    if (target < 0 || delta == 0) return emptyMap()
    val rows = this
    if (12L + 4L * rows.size > MAX_DATABASE_PACKET_BYTES) return null
    return checkNotNull(RustParsers.request(511, {
        int(target)
        int(delta)
        int(rows.size)
        rows.forEach { int(it.priority) }
    }) {
        buildMap<String, Int> {
            var last = rows.size + 1
            while (hasRemaining()) {
                val index = int().also { require(it in rows.indices) }
                val priority = int().also { require(it in 1 until last) }
                val row = rows[index]
                require(row.priority != priority && put(row.id, priority) == null)
                last = priority
            }
        }
    }) { "Rust priority changes (op 511) unavailable" }
}

/** The private task ID stays local. Equal scheduling keys retain the database row order. */
internal fun List<DownloadItemEntity>.galleryPriorities(id: String, delta: Int): Map<String, Int> {
    val rows = this
    val target = indexOfFirst { it.id == id }
    if (target < 0 || delta == 0 || !rows[target].reorderable) return emptyMap()
    val ordered = if (12L + 16L * rows.size > MAX_DATABASE_PACKET_BYTES) {
        val sorted = filter { it.reorderable }.sortedWith(queueOrder).toMutableList()
        val from = sorted.indexOfFirst { it.id == id }
        val to = from + delta
        if (to !in sorted.indices) return emptyMap()
        sorted.add(to, sorted.removeAt(from))
        sorted
    } else {
        checkNotNull(RustParsers.request(251, {
            int(target)
            int(delta)
            queueRows(rows, includeErrors = false)
        }) {
            val order = indices(rows.size)
            if (order.isEmpty()) return@request emptyList<DownloadItemEntity>()
            require(order.size == rows.count { it.reorderable })
            val seen = BooleanArray(rows.size)
            order.map { index ->
                require(!seen[index] && rows[index].reorderable)
                seen[index] = true
                rows[index]
            }
        }) { "Rust download reorder (op 251) unavailable" }
    }
    return buildMap {
        ordered.forEachIndexed { index, row ->
            val priority = ordered.size - index
            if (priority != row.priority) put(row.id, priority)
        }
    }
}
