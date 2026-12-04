package com.raven.app.core.database.domain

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
    val byKey = linkedMapOf<String, WatchProgress>()
    fun accept(entry: WatchProgress, preferOnTie: Boolean) {
        if (entry.mediaId.isBlank()) return
        val resolved = CompletionPolicy.resolveWatchProgress(entry)
        val prev = byKey[resolved.compositeKey]
        if (prev == null || resolved.updatedAt.isNewerThan(prev.updatedAt, preferOnTie)) {
            byKey[resolved.compositeKey] = resolved
        }
    }
    local.forEach { accept(it, preferOnTie = false) }
    incoming.forEach { accept(it, preferOnTie = true) }
    return byKey.values
        .groupBy { it.siteId }
        .values
        .flatMap { siteList -> siteList.sortedByDescending { it.updatedAt }.take(WatchProgressDao.MAX_PER_SITE) }
        .sortedByDescending { it.updatedAt }
}

internal fun mergeReadingProgress(local: List<ReadingProgress>, incoming: List<ReadingProgress>): List<ReadingProgress> {
    val byKey = linkedMapOf<String, ReadingProgress>()
    fun accept(entry: ReadingProgress, preferOnTie: Boolean) {
        if (entry.mediaId.isBlank()) return
        val resolved = CompletionPolicy.resolveReadingProgress(entry)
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
    val byKey = linkedMapOf<String, SearchHistoryEntry>()
    fun accept(entry: SearchHistoryEntry, preferOnTie: Boolean) {
        val query = entry.query.trim()
        if (query.isEmpty()) return
        val normalized = entry.copy(query = query)
        val key = "${normalized.siteId.value}:${normalized.scope.name}:$query"
        val prev = byKey[key]
        if (prev == null || normalized.searchedAt.isNewerThan(prev.searchedAt, preferOnTie)) {
            byKey[key] = normalized
        }
    }
    local.forEach { accept(it, preferOnTie = false) }
    incoming.forEach { accept(it, preferOnTie = true) }
    return byKey.values
        .groupBy { it.siteId }
        .values
        .flatMap { entries -> entries.sortedByDescending { it.searchedAt }.take(SearchHistoryDao.MAX_PER_SITE) }
        .sortedByDescending { it.searchedAt }
}

internal fun mergePageBookmarks(local: List<PageBookmark>, incoming: List<PageBookmark>): List<PageBookmark> {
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

    val usedIds = mutableSetOf<String>()
    val merged = byComposite.values.sortedByDescending { it.createdAt }.map { mark ->
        val safeId = mark.id.uniqueBackupId(usedIds)
        if (safeId == mark.id) mark else mark.copy(id = safeId)
    }
    return keepLocalFirst(merged, local, RavenBackupPayload.MAX_PAGE_BOOKMARKS) { it.id }
}

/** Time bookmark IDs distinguish multiple labels saved at the same position. */
internal fun mergeTimeBookmarks(local: List<TimeBookmark>, incoming: List<TimeBookmark>): List<TimeBookmark> {
    val byId = linkedMapOf<String, TimeBookmark>()
    val anonymous = mutableListOf<TimeBookmark>()
    fun accept(bookmark: TimeBookmark, preferOnTie: Boolean) {
        if (bookmark.mediaId.isBlank() || bookmark.positionMs < 0L) return
        val id = bookmark.id.trim()
        if (id.isEmpty()) {
            anonymous += bookmark
            return
        }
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

    // Legacy rows without IDs match on media, position and label/group so repeated imports are idempotent.
    for (mark in anonymous) {
        val duplicate = byId.values.any { existing ->
            existing.siteId == mark.siteId &&
                existing.mediaId == mark.mediaId &&
                existing.positionMs == mark.positionMs &&
                existing.label == mark.label &&
                existing.groupName == mark.groupName
        }
        if (!duplicate) {
            val safeId = UUID.randomUUID().toString()
            byId[safeId] = mark.copy(id = safeId)
        }
    }

    val merged = byId.values.sortedByDescending { it.createdAt }
    return keepLocalFirst(merged, local, RavenBackupPayload.MAX_TIME_BOOKMARKS) { it.id }
}
