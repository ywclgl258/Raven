package com.raven.app.core.media.download.file

import com.raven.app.core.common.RustParsers
import java.io.File

internal data class FileManifestPlan(val order: List<Int>, val expectedBytes: Long?) {
    companion object {
        fun resolve(old: List<OfflineFileUnit>, units: List<FileUnit>): FileManifestPlan =
            native(old, units) ?: local(old, units)

        fun native(old: List<OfflineFileUnit>, units: List<FileUnit>): FileManifestPlan? = RustParsers.request(721, {
            int(old.size)
            int(old.size + units.size)
            old.forEach { text(it.key) }
            units.forEach {
                text(it.key)
                long(it.expectedBytes ?: 0L)
            }
        }) {
            val total = long().also { require(it >= 0L) }
            val order = indices(old.size + units.size)
            require(order.isNotEmpty())
            val used = BooleanArray(old.size + units.size)
            order.forEach { require(!used[it]); used[it] = true }
            FileManifestPlan(order.toList(), total.takeIf { it > 0 })
        }

        fun local(old: List<OfflineFileUnit>, units: List<FileUnit>): FileManifestPlan {
            val order = linkedMapOf<String, Int>()
            old.forEachIndexed { i, row -> order[row.key] = i }
            units.forEachIndexed { i, row -> order[row.key] = old.size + i }
            val total = units.fold(0L) { sum, row -> sum.addBytes(row.expectedBytes ?: 0L) }
            return FileManifestPlan(order.values.toList(), total.takeIf { it > 0 })
        }
    }
}

internal enum class FileAction { FETCH, FAILED, ADVANCE, COMPLETE, QUEUE }

internal data class FileCheckpoint(
    val action: FileAction,
    val done: Int,
    val bytes: Long,
    val fraction: Float,
)

internal data class FileProbe(val actual: Long, val expected: Long?)

internal data class FileInspection(
    val total: Int,
    val done: Int,
    val bytes: Long,
    val fetched: Boolean,
    val probes: List<FileProbe>,
) {
    fun native(): FileCheckpoint? = RustParsers.request(722, {
        int(total)
        int(done)
        long(bytes)
        flag(fetched)
        int(probes.size)
        probes.forEach {
            long(it.actual)
            flag(it.expected != null)
            it.expected?.let(::long)
        }
    }) {
        val action = when (int()) {
            0 -> FileAction.FETCH
            1 -> FileAction.FAILED
            2 -> FileAction.ADVANCE
            3 -> FileAction.COMPLETE
            else -> throw IllegalArgumentException("Unknown file download action")
        }
        val count = int().also { require(it in done..(done + probes.size)) }
        val written = long().also { require(it >= bytes) }
        val fraction = Float.fromBits(int()).also { require(it in 0f..1f) }
        require(when (action) {
            FileAction.FETCH -> count == done && !fetched
            FileAction.FAILED -> count == done && fetched
            FileAction.ADVANCE -> count > done && count < total
            FileAction.COMPLETE -> count == total
            FileAction.QUEUE -> false
        })
        FileCheckpoint(action, count, written, fraction)
    }

    fun local(): FileCheckpoint {
        val consecutive = probes.takeWhile { it.actual > 0L && (it.expected == null || it.expected == it.actual) }
        val count = done + consecutive.size
        val action = when {
            count == total -> FileAction.COMPLETE
            count > done -> FileAction.ADVANCE
            fetched -> FileAction.FAILED
            else -> FileAction.FETCH
        }
        return FileCheckpoint(action, count, consecutive.fold(bytes) { sum, item -> sum.addBytes(item.actual) }, count.toFloat() / total)
    }
}

private fun Long.addBytes(delta: Long): Long = this + delta.coerceIn(0L, Long.MAX_VALUE - this)

// Bound filesystem work between cancellation points, without limiting the number of units.
internal const val PROBE_WINDOW = 128

internal fun List<FileUnit>.inspectFiles(
    folder: File,
    previous: FileCheckpoint?,
    networkAllowed: Boolean,
): FileCheckpoint {
    val start = previous?.done ?: 0
    val window = subList(start, start + minOf(PROBE_WINDOW, size - start))
    return checkNotNull(RustParsers.request(850, {
        text(folder.absolutePath)
        int(this@inspectFiles.size)
        int(start)
        long(previous?.bytes ?: 0L)
        flag(previous?.action == FileAction.FETCH)
        flag(networkAllowed)
        int(window.size)
        window.forEach {
            text(it.fileName)
            long(it.expectedBytes ?: -1L)
        }
    }) {
        val action = requireNotNull(FileAction.entries.getOrNull(int()))
        val done = int().also { require(it in start..(start + window.size)) }
        val bytes = long().also { require(it >= 0L) }
        val fraction = Float.fromBits(int()).also { require(it in 0f..1f) }
        FileCheckpoint(action, done, bytes, fraction)
    }) { "无法核对下载目录和文件清单" }
}
