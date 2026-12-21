package com.raven.app.core.database.domain

import com.raven.app.core.common.RustParsers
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
    if (RustParsers.available && (local.isNotEmpty() || incoming.isNotEmpty())) {
        val first = local.filter { it.slug.isNotBlank() }
        val rows = first + incoming.filter { it.slug.isNotBlank() }
        RustParsers.request(400, {
            val keys = BackupKeys<String>()
            val sites = rows.map { it.siteId.value }.distinct().sorted().withIndex().associate { it.value to it.index }
            int(MAX_SUBSCRIPTIONS_PER_SITE)
            int(first.size)
            int(rows.size)
            int(0)
            rows.forEach { row ->
                int(keys["${row.slug}:${row.scope.name}"])
                int(sites.getValue(row.siteId.value))
                int(row.sortOrder)
                int(presentFields(row.label.takeUnless { it == row.slug }, row.url, row.label))
                long(row.createdAt)
                optionalTimestamp(row.lastCheckedAt)
                optionalTimestamp(row.avgUpdateIntervalMs)
                optionalTimestamp(row.nextCheckAfterMs)
            }
        }) {
            buildList {
                while (hasRemaining()) {
                    val base = source(rows)
                    val label = int().also { require(it == -1 || it in rows.indices) }
                    add(
                        base.copy(
                            label = rows.getOrNull(label)?.label ?: base.slug,
                            url = source(rows).url,
                            sortOrder = int(),
                            createdAt = long(),
                            lastCheckedAt = optionalTimestamp(),
                            avgUpdateIntervalMs = optionalTimestamp(),
                            nextCheckAfterMs = optionalTimestamp(),
                        ),
                    )
                }
            }
        }?.let { return it }
    }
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
    if (RustParsers.available && (local.isNotEmpty() || incoming.isNotEmpty())) {
        val first = local.filter { it.seriesId.isNotBlank() }
        val rows = first + incoming.filter { it.seriesId.isNotBlank() }
        val chapters = ArrayList<String>()
        RustParsers.request(401, {
            val sites = BackupKeys<String>()
            val keys = BackupKeys<String>()
            int(MAX_SUBSCRIPTIONS_PER_SITE)
            int(first.size)
            int(rows.size)
            int(RavenBackupPayload.MAX_INBOX_ITEMS)
            rows.forEach { row ->
                int(keys[row.seriesId])
                int(sites[row.siteId.value])
                int(0)
                int(presentFields(row.title, row.url, row.coverUrl))
                long(row.createdAt)
                optionalTimestamp(row.lastCheckedAt)
                optionalTimestamp(row.avgUpdateIntervalMs)
                optionalTimestamp(row.nextCheckAfterMs)
                flag(row.autoDownload)
                int(row.seenChapterIds.size)
                row.seenChapterIds.forEach { chapter ->
                    int(keys[chapter])
                    chapters.add(chapter)
                }
            }
        }) {
            buildList {
                while (hasRemaining()) {
                    add(
                        source(rows).copy(
                            title = source(rows).title,
                            url = source(rows).url,
                            coverUrl = source(rows).coverUrl,
                            createdAt = long(),
                            lastCheckedAt = optionalTimestamp(),
                            avgUpdateIntervalMs = optionalTimestamp(),
                            nextCheckAfterMs = optionalTimestamp(),
                            autoDownload = flag(),
                            seenChapterIds = indices(chapters.size).map(chapters::get),
                        ),
                    )
                }
            }
        }?.let { return it }
    }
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
    if (RustParsers.available) {
        val first = local.filter { it.id.isNotBlank() }
        val rows = first + incoming.filter { it.id.isNotBlank() }
        RustParsers.request(66, {
            val keys = BackupKeys<String>()
            int(RavenBackupPayload.MAX_SAVED_SEARCHES)
            int(first.size)
            int(rows.size)
            rows.forEach { row ->
                int(keys[row.id])
                long(row.createdAt)
                optionalTimestamp(row.lastCheckedAt)
            }
        }) {
            buildList {
                while (hasRemaining()) {
                    val search = source(rows)
                    add(search.copy(createdAt = long(), lastCheckedAt = optionalTimestamp()))
                }
            }
        }?.let { return it }
    }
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
    if (RustParsers.available) {
        fun valid(row: UpdateInboxItem) = row.sourceId.isNotBlank() && row.item.id.isNotBlank()
        val first = local.filter(::valid)
        val rows = first + incoming.filter(::valid)
        RustParsers.request(61, {
            val keys = BackupKeys<String>()
            int(RavenBackupPayload.MAX_INBOX_ITEMS)
            int(first.size)
            int(rows.size)
            rows.forEach { row ->
                int(keys["${row.sourceKind.name}:${row.sourceId}:${row.item.compositeKey}"])
                long(row.discoveredAt)
                flag(row.isRead)
            }
        }) {
            buildList {
                while (hasRemaining()) add(source(rows).copy(isRead = flag()))
            }
        }?.let { return it.assignInboxIds() }
    }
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

    return byComposite.values
        .sortedByDescending { it.discoveredAt }
        .take(RavenBackupPayload.MAX_INBOX_ITEMS)
        .assignInboxIds()
}

private fun List<UpdateInboxItem>.assignInboxIds(): List<UpdateInboxItem> {
    val usedIds = mutableSetOf<String>()
    return map { entry ->
        val safeId = entry.id.uniqueBackupId(usedIds)
        if (safeId == entry.id) entry else entry.copy(id = safeId)
    }
}
