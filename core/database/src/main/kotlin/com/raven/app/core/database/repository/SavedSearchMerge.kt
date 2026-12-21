package com.raven.app.core.database.repository

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.entity.SavedSearchEntity
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.UpdateInboxItem

internal data class SavedSearchMerge(
    val search: SavedSearchEntity,
    val entries: List<UpdateInboxItem>,
    val outcome: Pair<Int, Boolean>,
)

private fun SavedSearchEntity.entry(item: MediaItem, discoveredAt: Long, isRead: Boolean): UpdateInboxItem {
    val kind = InboxSourceKind.SAVED_SEARCH
    return UpdateInboxItem(
        id = "${kind.name}:$id:${item.compositeKey}", sourceKind = kind, sourceId = id,
        sourceLabel = name, item = item, discoveredAt = discoveredAt, isRead = isRead,
    )
}

/** Send identities only. Rust returns indices into the current subscription and response. */
internal fun SavedSearchEntity.nativeSearchMerge(
    succeeded: Set<SiteId>,
    known: List<String>,
    dismissed: Set<String>,
    items: List<MediaItem>,
    now: Long,
): SavedSearchMerge? = RustParsers.request(513, {
    long(now)
    flag(lastCheckedAt != null)
    lastCheckedAt?.let { long(it) }
    int(siteIds.size)
    siteIds.forEach { text(it) }
    int(baselinedSiteIds.size)
    baselinedSiteIds.forEach { text(it) }
    int(succeeded.size)
    succeeded.forEach { text(it.value) }
    int(known.size)
    known.forEach { text(it) }
    int(dismissed.size)
    dismissed.forEach { text(it) }
    int(items.size)
    items.forEach {
        text(it.siteId.value)
        text(it.compositeKey)
    }
}) {
    val baseline = indices(siteIds.size)
    require((1 until baseline.size).all { baseline[it] > baseline[it - 1] })
    val checked = long()
    val initial = flag()
    val unread = int()
    val count = count(16).also { require(it <= items.size && unread in 0..it) }
    var previous = -1
    val entries = List(count) {
        val index = int().also { require(it in items.indices && it > previous) }
        previous = index
        val read = flag()
        entry(items[index], long().also { require(it >= 0L) }, read)
    }
    SavedSearchMerge(
        copy(lastCheckedAt = checked, baselinedSiteIds = baseline.map { siteIds[it] }),
        entries,
        unread to initial,
    )
}

internal fun SavedSearchEntity.kotlinSearchMerge(
    succeeded: Set<SiteId>,
    known: List<String>,
    dismissed: Set<String>,
    items: List<MediaItem>,
    now: Long,
): SavedSearchMerge {
    val sites = succeeded.map { it.value }.intersect(siteIds.toSet())
    val knownKeys = known.toMutableSet().apply { addAll(dismissed) }
    val previous = baselinedSiteIds.toMutableSet()
    if (lastCheckedAt != null) knownKeys.mapTo(previous) { it.substringBefore(':') }
    val entries = items.filter { it.siteId.value in sites && knownKeys.add(it.compositeKey) }.mapIndexed { index, item ->
        entry(item, (now.coerceAtLeast(0L) - index).coerceAtLeast(0L), item.siteId.value !in previous)
    }
    return SavedSearchMerge(
        copy(
            lastCheckedAt = maxOf(lastCheckedAt ?: 0L, now),
            baselinedSiteIds = siteIds.filter { it in previous || it in sites },
        ),
        entries,
        entries.count { !it.isRead } to sites.any { it !in previous },
    )
}
