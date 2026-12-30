package com.raven.app.core.database.domain

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.model.SmartShelfEntry
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.SmartShelfRule
import com.raven.app.core.model.TagRef

internal const val DAY_MS: Long = 24L * 60L * 60L * 1000L

internal fun RustParsers.Packet.shelfFilter(
    shelf: SmartShelf,
    spec: SmartShelfFilterSpec,
    now: Long,
    limit: Int,
): Boolean {
    long(now)
    int(limit)
    text(if (spec.isEmpty) shelf.rule.name else "")
    strings(if (spec.isEmpty) listOfNotNull(shelf.siteIdFilter?.value) else spec.siteIds)
    strings(if (spec.isEmpty) listOfNotNull(shelf.mediaKindFilter?.name) else spec.mediaKinds)
    int(if (spec.offlineOnly) 1 else 0)
    text(spec.completedState)
    int(spec.updatedWithinDays)
    val include = spec.includeTags.map(::tagKey).filter { it.second.isNotBlank() }
    val exclude = spec.excludeTags.map(::tagKey).filter { it.second.isNotBlank() }
    for (tags in listOf(include, exclude)) {
        int(tags.size)
        for ((namespace, name) in tags) {
            text(namespace)
            text(name)
        }
    }
    return include.isNotEmpty() || exclude.isNotEmpty()
}

internal fun rustShelf(
    shelf: SmartShelf,
    spec: SmartShelfFilterSpec,
    catalog: List<SmartShelfEntry>,
    now: Long,
    limit: Int,
): Pair<Int, List<SmartShelfEntry>>? = RustParsers.request(20, {
    val needsTags = shelfFilter(shelf, spec, now, limit)
    int(catalog.size)
    for (entry in catalog) {
        text(entry.siteId.value)
        text(entry.kind.name)
        long(entry.addedAt)
        long(entry.lastActivityAt)
        int(if (entry.isOffline) 1 else 0)
        int(if (entry.started) 1 else 0)
        int(if (entry.completed) 1 else 0)
        val tags = if (needsTags) entry.tags else emptyList()
        int(tags.size * 2)
        for (tag in tags) {
            for (raw in listOf(tag.slug, tag.label)) {
                val (namespace, name) = tagKey(raw)
                text(namespace.ifBlank { tag.namespace.trim().lowercase() })
                text(name)
            }
        }
    }
}) {
    val total = int()
    require(total in 0..catalog.size)
    val order = indices(catalog.size)
    require(order.size == minOf(limit, total))
    total to order.map(catalog::get)
}

internal fun matchingEntries(
    smartShelf: SmartShelf,
    spec: SmartShelfFilterSpec,
    catalog: List<SmartShelfEntry>,
    now: Long,
): Sequence<SmartShelfEntry> {
    if (spec.isEmpty) {
        return catalog.asSequence().filter { entry ->
            (smartShelf.siteIdFilter == null || entry.siteId == smartShelf.siteIdFilter) &&
                (smartShelf.mediaKindFilter == null || entry.kind == smartShelf.mediaKindFilter) &&
                matchesRule(smartShelf.rule, entry, now)
        }
    }
    val siteIds = spec.siteIds.toSet()
    val mediaKinds = spec.mediaKinds.toSet()
    val includedTags = spec.includeTags.map(::tagKey).filter { it.second.isNotBlank() }
    val excludedTags = spec.excludeTags.map(::tagKey).filter { it.second.isNotBlank() }
    val earliestUpdate = now - spec.updatedWithinDays * DAY_MS
    return catalog.asSequence()
        .filter { siteIds.isEmpty() || it.siteId.value in siteIds }
        .filter { mediaKinds.isEmpty() || it.kind.name in mediaKinds }
        .filter { !spec.offlineOnly || it.isOffline }
        .filter { matchesCompletion(spec.completedState, it) }
        .filter { spec.updatedWithinDays == 0 || it.lastActivityAt > 0L && it.lastActivityAt >= earliestUpdate }
        .filter { matchesTags(it.tags, includedTags, excludedTags) }
}

internal fun matchesCompletion(state: String, entry: SmartShelfEntry): Boolean = when (state) {
    "COMPLETED" -> entry.completed
    "UNFINISHED" -> !entry.completed
    else -> true
}

internal fun matchesTags(
    tags: List<TagRef>,
    included: List<Pair<String, String>>,
    excluded: List<Pair<String, String>>,
): Boolean {
    if (included.isEmpty() && excluded.isEmpty()) return true
    val keys = buildSet {
        for (tag in tags) {
            for (raw in listOf(tag.slug, tag.label)) {
                val (namespace, name) = tagKey(raw)
                if (name.isBlank()) continue
                add("" to name)
                add(namespace.ifBlank { tag.namespace.trim().lowercase() } to name)
            }
        }
    }
    return keys.containsAll(included) && excluded.none(keys::contains)
}

internal fun tagKey(raw: String): Pair<String, String> {
    val (namespace, name) = TagDictionary.splitNamespace(raw)
    return namespace to TagDictionary.normalizeBareSlug(name)
}

internal fun matchesRule(rule: SmartShelfRule, entry: SmartShelfEntry, now: Long): Boolean = when (rule) {
    SmartShelfRule.UNFINISHED -> entry.started && !entry.completed
    SmartShelfRule.OFFLINE_UNSEEN -> entry.isOffline && !entry.started
    SmartShelfRule.RECENT -> entry.addedAt > 0L && (now - entry.addedAt) <= SmartShelfEvaluator.RECENT_WINDOW_MS
}

internal fun FavoriteKind.toMediaKindOrNull(): MediaKind? = when (this) {
    FavoriteKind.VIDEO -> MediaKind.VIDEO
    FavoriteKind.COMIC -> MediaKind.COMIC
    FavoriteKind.PHOTO -> MediaKind.PHOTO
    FavoriteKind.AUDIO -> MediaKind.AUDIO
    FavoriteKind.NOVEL -> MediaKind.NOVEL
    FavoriteKind.TAG, FavoriteKind.AUTHOR, FavoriteKind.CHARACTER -> null
}

internal fun DownloadKind.toMediaKind(): MediaKind = when (this) {
    DownloadKind.VIDEO -> MediaKind.VIDEO
    DownloadKind.COMIC -> MediaKind.COMIC
    DownloadKind.PHOTO -> MediaKind.PHOTO
    DownloadKind.AUDIO -> MediaKind.AUDIO
    DownloadKind.NOVEL -> MediaKind.NOVEL
}
