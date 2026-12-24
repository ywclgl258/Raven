package com.raven.app.core.database.domain

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SeriesCatalogIntegrity
import com.raven.app.core.model.workId
import com.raven.app.core.model.workTitle

internal data class SeriesCatalogDelta(
    val integrity: SeriesCatalogIntegrity,
    val added: List<MediaItem>,
    val baseline: List<String>,
)

/** Call after re-reading the follow in the transaction. Never use the request's stale snapshot. */
internal fun seriesCatalogDelta(stored: List<String>, chapters: List<MediaItem>): SeriesCatalogDelta {
    if (chapters.isEmpty()) return SeriesCatalogDelta(SeriesCatalogIntegrity.EMPTY, emptyList(), stored)
    // Keep both snapshots together so missing anchors are assessed globally.
    return checkNotNull(RustParsers.largeRequest(80, {
        strings(stored)
        int(chapters.size)
        chapters.forEach { text(it.id) }
    }) {
        val integrity = when (int()) {
            0 -> SeriesCatalogIntegrity.COMPLETE
            1 -> SeriesCatalogIntegrity.REORDERED
            2 -> SeriesCatalogIntegrity.TRUNCATED
            3 -> SeriesCatalogIntegrity.EMPTY
            else -> throw IllegalArgumentException("Invalid series catalog state")
        }
        if (integrity != SeriesCatalogIntegrity.COMPLETE) {
            return@largeRequest SeriesCatalogDelta(integrity, emptyList(), stored)
        }
        val known = indices(stored.size)
        val added = indices(chapters.size).map(chapters::get)
        val baseline = buildList<String>(known.size + added.size) {
            known.forEach { add(stored[it]) }
            added.forEach { add(it.id) }
        }
        SeriesCatalogDelta(integrity, added, baseline)
    }) { "Rust op 80 unavailable" }
}

internal fun uniqueChapterIds(ids: List<String>): List<String> {
    if (ids.size < 2) return ids
    // The repository chunks SQL parameters only after global deduplication.
    return checkNotNull(RustParsers.largeRequest(82, { strings(ids) }) {
        val positions = indices(ids.size)
        if (positions.size == ids.size) ids else positions.map(ids::get)
    }) { "Rust op 82 unavailable" }
}

internal fun seriesSchedule(
    previousLastCheckedAt: Long?,
    previousAvgIntervalMs: Long?,
    discoveredCount: Int,
    nowMs: Long,
): Pair<Long?, Long> = checkNotNull(RustParsers.request(81, {
    int(if (previousLastCheckedAt == null) 0 else 1)
    previousLastCheckedAt?.let(::long)
    int(if (previousAvgIntervalMs == null) 0 else 1)
    previousAvgIntervalMs?.let(::long)
    int(discoveredCount)
    long(nowMs)
}) {
    val average = if (int() == 0) null else long()
    average to long()
}) { "Rust series schedule (op 81) unavailable" }

/** Visibility has already been applied by the caller. The native reducer only gets identifiers,
 * timestamps and presence flags. Descriptive fields are resolved from the visible rows here. */
internal fun List<ReadingProgress>.readingHistoryByWork(): List<ReadingProgress> {
    if (isEmpty()) return emptyList()
    // Merge all visible rows together to preserve inherited metadata.
    val rows = this
    return checkNotNull(RustParsers.largeRequest(83, {
        int(rows.size)
        for (row in rows) {
            val work = row.workId
            text(row.siteId.value)
            text(work)
            text(row.mediaId)
            long(row.updatedAt)
            var flags = 0
            if (row.seriesId == null) flags = flags or 1
            if (row.seriesTitle != null) flags = flags or 2
            if (row.seriesUrl != null) flags = flags or 4
            if (row.workTitle != work) flags = flags or 8
            if (row.coverUrl.isNotBlank()) flags = flags or 16
            int(flags)
        }
    }) {
        buildList<ReadingProgress> {
            while (hasRemaining()) {
                val latest = rows[int().also { require(it in rows.indices) }]
                val work = latest.workId
                val setSeries = int() != 0
                fun source(index: Int): ReadingProgress? {
                    if (index == -1) return null
                    require(index in rows.indices)
                    return rows[index].also { require(it.siteId == latest.siteId && it.workId == work) }
                }
                val title = source(int())?.workTitle
                val url = source(int())?.let { it.seriesUrl ?: it.url }
                val cover = requireNotNull(source(int())).coverUrl
                val id = if (setSeries) work else latest.seriesId
                add(
                    if (latest.seriesId == id && latest.seriesTitle == title && latest.seriesUrl == url && latest.coverUrl == cover) {
                        latest
                    } else {
                        latest.copy(seriesId = id, seriesTitle = title, seriesUrl = url, coverUrl = cover)
                    },
                )
            }
        }
    }) { "Rust op 83 unavailable" }
}
