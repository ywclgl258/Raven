package com.raven.app.feature.library

import com.raven.app.core.common.EffectiveWorkTags
import com.raven.app.core.common.NaturalSortComparator
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.WorkTagSnapshot
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import java.util.Locale

internal data class FavoriteTagIndex(
    val options: List<FavoriteTagOption>,
    val tagsByKey: Map<String, List<TagRef>>,
)

internal fun favoriteKey(item: FavoriteItem): String = "${item.siteId.value}:${item.targetId}"

/**
 * Lazy-list item key. Modes that can repeat a work across sections (folders/tags/authors) need a
 * section-scoped key; the remaining modes keep the bare composite key so scroll-by-key callers and
 * UI tests stay stable.
 */
internal fun favoriteItemKey(section: FavoriteSection, item: FavoriteItem, mode: FavoriteGroupMode): String =
    if (mode == FavoriteGroupMode.FOLDER || mode == FavoriteGroupMode.TAG || mode == FavoriteGroupMode.AUTHOR)
        "${section.key}_${item.compositeKey}" else item.compositeKey

/**
 * Effective tags for a favorite: cached tags (author namespace stripped) + effective authors
 * (override wins over the site-provided authors).
 */
internal fun effectiveTags(
    item: FavoriteItem,
    cachedTags: Map<String, List<TagRef>>,
    tagOverrides: Map<String, List<TagRef>>,
    authorOverrides: Map<String, List<TagRef>>,
    siteAuthors: Map<String, List<TagRef>>,
): List<TagRef> {
    val key = favoriteKey(item)
    val snapshotTags = WorkTagSnapshot.tagsFromExtra(item.extra)
    val cached = tagOverrides[key]?.takeIf { it.isNotEmpty() }
        ?: cachedTags[key].orEmpty().ifEmpty { snapshotTags }
    val authors = EffectiveWorkTags.effectiveAuthorTags(
        siteAuthors = effectiveSiteAuthors(item, siteAuthors, key),
        override = authorOverrides[key],
    )
    return EffectiveWorkTags.searchableTags(cached, authors)
}

/** Effective author display labels for a work (override wins; empty when unknown). */
internal fun effectiveAuthorLabels(
    item: FavoriteItem,
    authorOverrides: Map<String, List<TagRef>>,
    siteAuthors: Map<String, List<TagRef>>,
): List<String> {
    val key = favoriteKey(item)
    return EffectiveWorkTags.effectiveAuthorTags(
        siteAuthors = effectiveSiteAuthors(item, siteAuthors, key),
        override = authorOverrides[key],
    ).map { it.label.ifBlank { it.slug } }.distinct()
}

private class RawFavoriteTagIndex(
    val options: List<FavoriteTagOption>,
    val keptIndices: List<IntArray>,
)

internal fun buildFavoriteTagIndex(
    items: List<FavoriteItem>,
    cachedTags: Map<String, List<TagRef>>,
    tagOverrides: Map<String, List<TagRef>>,
    siteAuthors: Map<String, List<TagRef>>,
    authorOverrides: Map<String, List<TagRef>>,
): FavoriteTagIndex {
    if (items.isEmpty()) return FavoriteTagIndex(emptyList(), emptyMap())
    val rawTagsPerItem = items.map { item ->
        effectiveTags(item, cachedTags, tagOverrides, authorOverrides, siteAuthors)
    }
    val rawIndex = checkNotNull(
        RustParsers.request(733, {
            text("FAVORITE_TAG_INDEX")
            int(rawTagsPerItem.size)
            rawTagsPerItem.forEach { tags ->
                int(tags.size)
                tags.forEach { tag ->
                    text(tag.namespace)
                    text(tag.slug)
                    text(tag.label)
                    flag(EffectiveWorkTags.isAuthorTag(tag))
                }
            }
        }) {
            val optCount = count(Int.SIZE_BYTES * 3)
            val options = List(optCount) {
                FavoriteTagOption(key = text(), label = text(), count = int())
            }
            val itemCount = count(Int.SIZE_BYTES)
            require(itemCount == rawTagsPerItem.size)
            val kept = List(itemCount) { itemIdx -> indices(rawTagsPerItem[itemIdx].size) }
            RawFavoriteTagIndex(options, kept)
        },
    ) { "Rust favorite tag index (op 733) unavailable" }
    val tagsByKey = HashMap<String, List<TagRef>>(items.size)
    items.forEachIndexed { idx, item ->
        val rawTags = rawTagsPerItem[idx]
        tagsByKey[item.compositeKey] = rawIndex.keptIndices[idx].map { rawTags[it] }
    }
    return FavoriteTagIndex(options = rawIndex.options, tagsByKey = tagsByKey)
}

/** Local search text including effective tags/authors (author override respected). */
private fun effectiveSiteAuthors(
    item: FavoriteItem,
    siteAuthors: Map<String, List<TagRef>>,
    key: String,
): List<TagRef> = siteAuthors[key].orEmpty().ifEmpty { WorkTagSnapshot.authorsFromExtra(item.extra) }

internal fun favoriteSearchText(
    item: FavoriteItem,
    cachedTags: Map<String, List<TagRef>>,
    tagOverrides: Map<String, List<TagRef>>,
    authorOverrides: Map<String, List<TagRef>>,
    siteAuthors: Map<String, List<TagRef>>,
    siteLabel: String,
): String = buildString {
    append(item.title).append(' ').append(item.targetId).append(' ').append(siteLabel).append(' ')
    append(item.siteId.value).append(' ').append(item.url)
    effectiveTags(item, cachedTags, tagOverrides, authorOverrides, siteAuthors).forEach {
        append(' ').append(it.slug).append(' ').append(it.label)
    }
}.lowercase(Locale.ROOT)

internal fun buildFavoriteSections(
    items: List<FavoriteItem>,
    groupMode: FavoriteGroupMode,
    folders: List<FavoriteFolderSummary>,
    foldersByKey: Map<String, Set<String>>,
    tagIndex: FavoriteTagIndex,
    authorOverrides: Map<String, List<TagRef>>,
    siteAuthors: Map<String, List<TagRef>>,
    siteRegistry: SiteRegistry,
    collapsedKeys: Set<String>,
): List<FavoriteSection> {
    val sections = when (groupMode) {
        FavoriteGroupMode.NONE -> listOf(FavoriteSection("NONE:all", "全部收藏", items = items))
        FavoriteGroupMode.FOLDER -> folderSections(items, folders, foldersByKey)
        FavoriteGroupMode.TAG -> tagSections(items, tagIndex)
        FavoriteGroupMode.AUTHOR -> authorSections(items, authorOverrides, siteAuthors)
        FavoriteGroupMode.SITE -> items.groupBy { it.siteId }.entries
            .sortedWith { l, r -> NaturalSortComparator.compare(siteRegistry.displayNameFor(l.key), siteRegistry.displayNameFor(r.key)) }
            .map { (siteId, list) -> FavoriteSection("SITE:${siteId.value}", siteRegistry.displayNameFor(siteId), "站点", list) }
        FavoriteGroupMode.KIND -> FavoriteKind.entries.filter(FavoriteKind::isMediaWork).mapNotNull { kind ->
            val list = items.filter { it.kind == kind }
            if (list.isEmpty()) null else FavoriteSection("KIND:${kind.name}", kind.displayLabel(), "内容类型", list)
        }
    }
    return sections.map { it.copy(isCollapsed = it.key in collapsedKeys) }
}

private fun bucketFavorites(
    items: List<FavoriteItem>,
    itemKeys: List<List<String>>,
    predefined: List<Pair<String, Int>>,
    sortMode: Int,
    includeEmpty: Boolean,
    ungroupedKey: String,
): List<Pair<String, List<FavoriteItem>>> = checkNotNull(
    RustParsers.request(733, {
        text("FAVORITE_BUCKET_GROUPS")
        int(items.size)
        itemKeys.forEach(::strings)
        int(predefined.size)
        predefined.forEach { (key, pos) ->
            text(key)
            int(pos)
        }
        int(sortMode)
        flag(includeEmpty)
        text(ungroupedKey)
    }) {
        val sectionCount = count(Int.SIZE_BYTES * 2)
        List(sectionCount) {
            val key = text()
            val bucket = indices(items.size).map { items[it] }
            key to bucket
        }
    },
) { "Rust favorite bucket grouping (op 733) unavailable" }

private fun folderSections(
    items: List<FavoriteItem>,
    folders: List<FavoriteFolderSummary>,
    foldersByKey: Map<String, Set<String>>,
): List<FavoriteSection> {
    val byId = folders.associateBy { it.id }
    val itemKeys = items.map { foldersByKey[it.compositeKey].orEmpty().toList() }
    val predefined = folders.map { it.id to it.position }
    return bucketFavorites(
        items = items,
        itemKeys = itemKeys,
        predefined = predefined,
        sortMode = 0,
        includeEmpty = true,
        ungroupedKey = "FOLDER:ungrouped",
    ).map { (key, list) ->
        if (key == "FOLDER:ungrouped") {
            FavoriteSection("FOLDER:ungrouped", "未分组", "尚未归入文件夹", list)
        } else {
            val folder = byId[key]
            FavoriteSection(
                key = "FOLDER:$key",
                title = folder?.name ?: key,
                items = list,
                folderId = folder?.id ?: key,
            )
        }
    }
}

private fun tagSections(items: List<FavoriteItem>, tagIndex: FavoriteTagIndex): List<FavoriteSection> {
    val itemKeys = items.map { item ->
        tagIndex.tagsByKey[item.compositeKey].orEmpty()
            .map { "${it.namespace}:${it.slug.lowercase(Locale.ROOT)}" }
    }
    val predefined = tagIndex.options.mapIndexed { i, opt -> opt.key to i }
    val labels = tagIndex.options.associate { it.key to it.label }
    return bucketFavorites(
        items = items,
        itemKeys = itemKeys,
        predefined = predefined,
        sortMode = 0,
        includeEmpty = false,
        ungroupedKey = "TAG:untagged",
    ).map { (key, list) ->
        if (key == "TAG:untagged") {
            FavoriteSection("TAG:untagged", "未标记", "这些收藏还没有可用标签", list)
        } else {
            FavoriteSection("TAG:$key", labels[key] ?: key, "同一作品可出现在多个标签下", list)
        }
    }
}

private fun authorSections(
    items: List<FavoriteItem>,
    authorOverrides: Map<String, List<TagRef>>,
    siteAuthors: Map<String, List<TagRef>>,
): List<FavoriteSection> {
    val itemKeys = items.map { effectiveAuthorLabels(it, authorOverrides, siteAuthors) }
    return bucketFavorites(
        items = items,
        itemKeys = itemKeys,
        predefined = emptyList(),
        sortMode = 1,
        includeEmpty = false,
        ungroupedKey = "AUTHOR:unknown",
    ).map { (key, list) ->
        if (key == "AUTHOR:unknown") {
            FavoriteSection("AUTHOR:unknown", "未指定作者", "可手动为该作品设置作者", list)
        } else {
            FavoriteSection("AUTHOR:$key", key, "作者", list)
        }
    }
}
