package com.raven.app.core.database.domain

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.dao.ReadingProgressDao
import com.raven.app.core.database.dao.SearchHistoryDao
import com.raven.app.core.database.dao.WatchProgressDao
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SearchHistoryEntry
import com.raven.app.core.model.TimeBookmark
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.workId
import java.util.UUID

internal fun mergeWatchProgress(local: List<WatchProgress>, incoming: List<WatchProgress>): List<WatchProgress> {
    fun valid(entries: List<WatchProgress>) = CompletionPolicy.watchRows(entries.filter { it.mediaId.isNotBlank() })
    return mergeRecentBySite(
        valid(local),
        valid(incoming),
        WatchProgressDao.MAX_PER_SITE,
        WatchProgress::siteId,
        WatchProgress::compositeKey,
        WatchProgress::updatedAt,
    )
}

internal fun mergeReadingProgress(local: List<ReadingProgress>, incoming: List<ReadingProgress>): List<ReadingProgress> {
    if (RustParsers.available) {
        val first = local.filter { it.mediaId.isNotBlank() }
        val rows = first + incoming.filter { it.mediaId.isNotBlank() }
        RustParsers.request(68, {
            val keys = BackupKeys<String>()
            val sites = BackupKeys<com.raven.app.core.model.SiteId>()
            // Tie-breaking depends on Kotlin's lexical order. Only ranks leave the VM.
            val ranks = rows.map { it.workId }.distinct().sorted().withIndex().associate { it.value to it.index }
            int(ReadingProgressDao.MAX_PER_SITE)
            int(first.size)
            int(rows.size)
            for (row in rows) {
                int(keys[row.compositeKey])
                int(sites[row.siteId])
                long(row.updatedAt)
                int(ranks.getValue(row.workId))
                int(presentFields(row.seriesId, row.seriesTitle, row.seriesUrl))
            }
        }) {
            fun optionalSource(): ReadingProgress? {
                val index = int()
                require(index == -1 || index in rows.indices)
                return rows.getOrNull(index)
            }
            buildList {
                while (hasRemaining()) {
                    val winner = source(rows)
                    add(
                        if (flag()) winner.copy(
                            seriesId = optionalSource()?.seriesId,
                            seriesTitle = optionalSource()?.seriesTitle,
                            seriesUrl = optionalSource()?.seriesUrl,
                        ) else winner,
                    )
                }
            }
        }?.let { return CompletionPolicy.readingRows(it) }
    }
    val byKey = linkedMapOf<String, ReadingProgress>()
    fun accept(entry: ReadingProgress, preferOnTie: Boolean) {
        if (entry.mediaId.isBlank()) return
        val resolved = CompletionPolicy.normalizeReading(entry)
        val prev = byKey[resolved.compositeKey]
        byKey[resolved.compositeKey] = when {
            prev == null -> resolved
            resolved.updatedAt.isNewerThan(prev.updatedAt, preferOnTie) -> resolved.inheritSeriesMetadata(prev)
            else -> prev.inheritSeriesMetadata(resolved)
        }
    }
    local.forEach { accept(it, preferOnTie = false) }
    incoming.forEach { accept(it, preferOnTie = true) }
    return byKey.values
        .groupBy { it.siteId }
        .values
        .flatMap { siteList ->
            val workLatest = siteList.groupBy { it.workId }
                .mapValues { (_, chapters) -> chapters.maxOf { it.updatedAt } }
            val retainedWorks = workLatest.entries
                .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
                .take(ReadingProgressDao.MAX_PER_SITE)
                .mapTo(mutableSetOf()) { it.key }
            siteList.filter { it.workId in retainedWorks }
        }
        .sortedByDescending { it.updatedAt }
}

private fun ReadingProgress.inheritSeriesMetadata(older: ReadingProgress): ReadingProgress {
    val newerSeriesId = seriesId?.takeIf { it.isNotBlank() }
    val olderSeriesId = older.seriesId?.takeIf { it.isNotBlank() }
    if (newerSeriesId != null && olderSeriesId != null && newerSeriesId != olderSeriesId) return this
    return copy(
        seriesId = newerSeriesId ?: olderSeriesId,
        seriesTitle = seriesTitle?.takeIf { it.isNotBlank() } ?: older.seriesTitle?.takeIf { it.isNotBlank() },
        seriesUrl = seriesUrl?.takeIf { it.isNotBlank() } ?: older.seriesUrl?.takeIf { it.isNotBlank() },
    )
}

internal fun mergeSearchHistory(
    local: List<SearchHistoryEntry>,
    incoming: List<SearchHistoryEntry>,
): List<SearchHistoryEntry> {
    fun normalized(entry: SearchHistoryEntry): SearchHistoryEntry? =
        entry.query.trim().takeIf(String::isNotEmpty)?.let { entry.copy(query = it) }
    return mergeRecentBySite(
        local.mapNotNull(::normalized),
        incoming.mapNotNull(::normalized),
        SearchHistoryDao.MAX_PER_SITE,
        SearchHistoryEntry::siteId,
        { "${it.siteId.value}:${it.scope.name}:${it.query}" },
        SearchHistoryEntry::searchedAt,
    )
}

internal fun mergePageBookmarks(local: List<PageBookmark>, incoming: List<PageBookmark>): List<PageBookmark> {
    val resolved = nativeBookmarks(
        local, incoming,
        valid = { it.mediaId.isNotBlank() && it.page >= 1 },
        key = { "${it.siteId.value}:${it.mediaId}:${it.page}" },
        createdAt = PageBookmark::createdAt,
        fields = { presentFields(it.note, it.coverUrl) },
        extent = { it.totalPages.toLong() },
    ) { winner, note, cover, _, total ->
        winner.copy(note = note.note, coverUrl = cover.coverUrl, totalPages = total.toInt())
    } ?: resolvePageBookmarks(local, incoming)
    val usedIds = mutableSetOf<String>()
    val merged = resolved.sortedByDescending { it.createdAt }.map { mark ->
        val safeId = mark.id.uniqueBackupId(usedIds)
        if (safeId == mark.id) mark else mark.copy(id = safeId)
    }
    return keepLocalFirst(merged, local, RavenBackupPayload.MAX_PAGE_BOOKMARKS) { it.id }
}

private fun resolvePageBookmarks(local: List<PageBookmark>, incoming: List<PageBookmark>): List<PageBookmark> {
    val byComposite = linkedMapOf<String, PageBookmark>()
    fun accept(bookmark: PageBookmark, preferOnTie: Boolean) {
        if (bookmark.mediaId.isBlank() || bookmark.page < 1) return
        val key = "${bookmark.siteId.value}:${bookmark.mediaId}:${bookmark.page}"
        val prev = byComposite[key]
        if (prev == null) {
            byComposite[key] = bookmark
            return
        }
        val preferNew = bookmark.createdAt.isNewerThan(prev.createdAt, preferOnTie)
        val winner = if (preferNew) bookmark else prev
        val other = if (preferNew) prev else bookmark
        byComposite[key] = winner.copy(
            note = winner.note.ifBlank { other.note },
            coverUrl = winner.coverUrl.ifBlank { other.coverUrl },
            totalPages = maxOf(winner.totalPages, other.totalPages),
        )
    }
    local.forEach { accept(it, preferOnTie = false) }
    incoming.forEach { accept(it, preferOnTie = true) }

    return byComposite.values.toList()
}

/** Time bookmark IDs distinguish multiple labels saved at the same position. */
internal fun mergeTimeBookmarks(local: List<TimeBookmark>, incoming: List<TimeBookmark>): List<TimeBookmark> {
    val resolved = nativeBookmarks(
        local, incoming,
        valid = { it.mediaId.isNotBlank() && it.positionMs >= 0 && it.id.isNotBlank() },
        key = { it.id.trim() },
        createdAt = TimeBookmark::createdAt,
        fields = { presentFields(it.label, it.groupName, it.coverUrl) },
        extent = TimeBookmark::durationMs,
    ) { winner, label, group, cover, duration ->
        winner.copy(label = label.label, groupName = group.groupName, coverUrl = cover.coverUrl, durationMs = duration)
    } ?: resolveNamedTimeBookmarks(local, incoming)

    // Legacy bookmarks have no id. Compare their portable identity once, including
    // newly imported anonymous rows, instead of rescanning every retained bookmark.
    val anonymous = (local.asSequence() + incoming.asSequence()).filter {
        it.mediaId.isNotBlank() && it.positionMs >= 0L && it.id.isBlank()
    }.toList()
    if (RustParsers.available && anonymous.isNotEmpty()) {
        val rows = resolved + anonymous
        RustParsers.request(406, {
            val keys = BackupKeys<LegacyBookmark>()
            val localIds = local.mapTo(hashSetOf()) { it.id }
            int(RavenBackupPayload.MAX_TIME_BOOKMARKS)
            int(resolved.size)
            int(rows.size)
            rows.forEach { row ->
                int(keys[LegacyBookmark(row)])
                long(row.createdAt)
                flag(row.id.isNotBlank() && row.id in localIds)
            }
        }) {
            indices(rows.size).map { index ->
                val row = rows[index]
                if (index < resolved.size) row else row.copy(id = UUID.randomUUID().toString())
            }
        }?.let { return it }
    }
    val seen by lazy(LazyThreadSafetyMode.NONE) { resolved.mapTo(hashSetOf(), ::LegacyBookmark) }
    val extra = anonymous.filter { seen.add(LegacyBookmark(it)) }.map { it.copy(id = UUID.randomUUID().toString()) }
    val merged = (resolved + extra).sortedByDescending { it.createdAt }
    return keepLocalFirst(merged, local, RavenBackupPayload.MAX_TIME_BOOKMARKS) { it.id }
}

private data class LegacyBookmark(
    val site: String, val media: String, val positionMs: Long, val label: String, val group: String,
) {
    constructor(row: TimeBookmark) : this(row.siteId.value, row.mediaId, row.positionMs, row.label, row.groupName)
}

private fun resolveNamedTimeBookmarks(local: List<TimeBookmark>, incoming: List<TimeBookmark>): List<TimeBookmark> {
    val byId = linkedMapOf<String, TimeBookmark>()
    fun accept(bookmark: TimeBookmark, preferOnTie: Boolean) {
        if (bookmark.mediaId.isBlank() || bookmark.positionMs < 0L) return
        val id = bookmark.id.trim()
        if (id.isEmpty()) return
        val prev = byId[id]
        if (prev == null) {
            byId[id] = bookmark
            return
        }
        // Label edits refresh createdAt, so a stale backup cannot overwrite the edited label.
        val preferNew = bookmark.createdAt.isNewerThan(prev.createdAt, preferOnTie)
        val winner = if (preferNew) bookmark else prev
        val other = if (preferNew) prev else bookmark
        byId[id] = winner.copy(
            label = winner.label.ifBlank { other.label },
            groupName = winner.groupName.ifBlank { other.groupName },
            coverUrl = winner.coverUrl.ifBlank { other.coverUrl },
            durationMs = maxOf(winner.durationMs, other.durationMs),
        )
    }
    local.forEach { accept(it, preferOnTie = false) }
    incoming.forEach { accept(it, preferOnTie = true) }

    return byId.values.toList()
}
