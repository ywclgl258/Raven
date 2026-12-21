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

internal enum class FileAction { FETCH, FAILED, ADVANCE, COMPLETE }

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
private const val PROBE_WINDOW = 128

internal fun List<FileUnit>.inspectFiles(folder: File, previous: FileCheckpoint?): FileCheckpoint {
    val start = previous?.done ?: 0
    val observations = buildList {
        for (offset in 0 until minOf(PROBE_WINDOW, this@inspectFiles.size - start)) {
            val unit = this@inspectFiles[start + offset]
            val file = File(folder, unit.fileName)
            val length = if (file.isFile) file.length() else 0L
            add(FileProbe(length, unit.expectedBytes))
            if (length == 0L) break
        }
    }
    val inspection = FileInspection(size, start, previous?.bytes ?: 0L, previous?.action == FileAction.FETCH, observations)
    return inspection.native() ?: inspection.local()
}
