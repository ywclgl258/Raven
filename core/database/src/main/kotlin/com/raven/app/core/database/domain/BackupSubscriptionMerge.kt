package com.raven.app.core.database.domain

import com.raven.app.core.database.domain.BackupMerger.MAX_SUBSCRIPTIONS_PER_SITE
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.SavedSearch
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.TagSubscription
import com.raven.app.core.model.UpdateInboxItem

private val subscriptionOrder = compareBy<TagSubscription> { it.siteId.value }
    .thenBy { it.sortOrder }
    .thenBy { it.createdAt }

internal fun mergeTagSubscriptions(local: List<TagSubscription>, incoming: List<TagSubscription>): List<TagSubscription> {
    val bySite = linkedMapOf<String, LinkedHashMap<String, TagSubscription>>()
    fun siteMap(siteId: String) = bySite.getOrPut(siteId) { linkedMapOf() }

    for (sub in local.sortedWith(subscriptionOrder)) {
        if (sub.slug.isBlank()) continue
        val key = "${sub.slug}:${sub.scope.name}"
        siteMap(sub.siteId.value).putIfAbsent(key, sub)
    }
    for (sub in incoming.sortedWith(subscriptionOrder)) {
        if (sub.slug.isBlank()) continue
        val key = "${sub.slug}:${sub.scope.name}"
        val map = siteMap(sub.siteId.value)
        val existing = map[key]
        map[key] = if (existing == null) {
            sub
        } else {
            val preferredLabel = if (existing.label.isBlank() || existing.label == existing.slug) {
                sub.label.ifBlank { existing.slug }
            } else {
                existing.label
            }
            existing.copy(
                label = preferredLabel,
                url = existing.url.ifBlank { sub.url },
                createdAt = minPositive(existing.createdAt, sub.createdAt),
                lastCheckedAt = maxOf(existing.lastCheckedAt ?: 0L, sub.lastCheckedAt ?: 0L).takeIf { it > 0L },
                avgUpdateIntervalMs = existing.avgUpdateIntervalMs ?: sub.avgUpdateIntervalMs,
                nextCheckAfterMs = existing.nextCheckAfterMs ?: sub.nextCheckAfterMs,
            )
        }
    }
    return bySite.values.flatMap { siteSubs ->
        siteSubs.values
            .take(MAX_SUBSCRIPTIONS_PER_SITE)
            .mapIndexed { index, sub -> sub.copy(sortOrder = index) }
    }
}

internal fun mergeSeriesFollows(local: List<SeriesFollow>, incoming: List<SeriesFollow>): List<SeriesFollow> {
    val byKey = linkedMapOf<String, SeriesFollow>()
    for (follow in local) {
        if (follow.seriesId.isBlank()) continue
        byKey["${follow.siteId.value}:${follow.seriesId}"] = follow
    }
    for (follow in incoming) {
        if (follow.seriesId.isBlank()) continue
        val key = "${follow.siteId.value}:${follow.seriesId}"
        val existing = byKey[key]
        byKey[key] = if (existing == null) {
            follow
        } else {
            existing.copy(
                title = existing.title.ifBlank { follow.title },
                url = existing.url.ifBlank { follow.url },
                coverUrl = existing.coverUrl.ifBlank { follow.coverUrl },
                createdAt = minPositive(existing.createdAt, follow.createdAt),
                lastCheckedAt = maxOf(existing.lastCheckedAt ?: 0L, follow.lastCheckedAt ?: 0L).takeIf { it > 0L },
                seenChapterIds = (existing.seenChapterIds + follow.seenChapterIds).distinct(),
                autoDownload = existing.autoDownload || follow.autoDownload,
                avgUpdateIntervalMs = existing.avgUpdateIntervalMs ?: follow.avgUpdateIntervalMs,
                nextCheckAfterMs = existing.nextCheckAfterMs ?: follow.nextCheckAfterMs,
            )
        }
    }
    return byKey.values
        .groupBy { it.siteId.value }
        .values
        .flatMap { follows -> follows.take(MAX_SUBSCRIPTIONS_PER_SITE) }
        .map { follow ->
            // The validator bounds seen chapter IDs separately from the number of follows.
            val seen = follow.seenChapterIds
            val limit = RavenBackupPayload.MAX_INBOX_ITEMS
            if (seen.size > limit) follow.copy(seenChapterIds = seen.take(limit)) else follow
        }
}

internal fun mergeSavedSearches(local: List<SavedSearch>, incoming: List<SavedSearch>): List<SavedSearch> {
    val byId = linkedMapOf<String, SavedSearch>()
    for (search in local) {
        if (search.id.isNotBlank()) byId[search.id] = search
    }
    for (search in incoming) {
        if (search.id.isBlank()) continue
        val prev = byId[search.id]
        byId[search.id] = if (prev == null) {
            search
        } else {
            val prevStamp = prev.lastCheckedAt ?: prev.createdAt
            val nextStamp = search.lastCheckedAt ?: search.createdAt
            val winner = if (nextStamp >= prevStamp) search else prev
            val latestCheck = listOfNotNull(prev.lastCheckedAt, search.lastCheckedAt).maxOrNull()
            winner.copy(
                createdAt = minPositive(prev.createdAt, search.createdAt),
                lastCheckedAt = latestCheck,
            )
        }
    }
    val merged = byId.values.sortedByDescending { it.createdAt }
    return keepLocalFirst(merged, local, RavenBackupPayload.MAX_SAVED_SEARCHES) { it.id }
}

internal fun mergeUpdateInbox(local: List<UpdateInboxItem>, incoming: List<UpdateInboxItem>): List<UpdateInboxItem> {
    val byComposite = linkedMapOf<String, UpdateInboxItem>()
    fun accept(entry: UpdateInboxItem, preferOnTie: Boolean) {
        if (entry.sourceId.isBlank() || entry.item.id.isBlank()) return
        val key = "${entry.sourceKind.name}:${entry.sourceId}:${entry.item.compositeKey}"
        val prev = byComposite[key]
        if (prev == null) {
            byComposite[key] = entry
            return
        }
        val winner = if (entry.discoveredAt.isNewerThan(prev.discoveredAt, preferOnTie)) entry else prev
        byComposite[key] = winner.copy(isRead = prev.isRead || entry.isRead)
    }
    local.forEach { accept(it, preferOnTie = false) }
    incoming.forEach { accept(it, preferOnTie = true) }

    val usedIds = mutableSetOf<String>()
    return byComposite.values
        .sortedByDescending { it.discoveredAt }
        .take(RavenBackupPayload.MAX_INBOX_ITEMS)
        .map { entry ->
            val safeId = entry.id.uniqueBackupId(usedIds)
            if (safeId == entry.id) entry else entry.copy(id = safeId)
        }
}
