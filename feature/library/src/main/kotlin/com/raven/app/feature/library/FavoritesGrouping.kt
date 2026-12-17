package com.raven.app.feature.library

import com.raven.app.core.common.EffectiveWorkTags
import com.raven.app.core.common.NaturalSortComparator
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

internal fun buildFavoriteTagIndex(
    items: List<FavoriteItem>,
    cachedTags: Map<String, List<TagRef>>,
    tagOverrides: Map<String, List<TagRef>>,
    siteAuthors: Map<String, List<TagRef>>,
    authorOverrides: Map<String, List<TagRef>>,
): FavoriteTagIndex {
    val metadata = LinkedHashMap<String, TagRef>()
    val counts = HashMap<String, Int>()
    val tagsByKey = HashMap<String, List<TagRef>>(items.size)
    for (item in items) {
        val tags = effectiveTags(item, cachedTags, tagOverrides, authorOverrides, siteAuthors)
            .filterNot(EffectiveWorkTags::isAuthorTag)
            .distinctBy { "${it.namespace}:${it.slug.lowercase(Locale.ROOT)}" }
        tagsByKey[item.compositeKey] = tags
        tags.forEach { tag ->
            val key = "${tag.namespace}:${tag.slug.lowercase(Locale.ROOT)}"
            metadata.putIfAbsent(key, tag)
            counts[key] = (counts[key] ?: 0) + 1
        }
    }
    val options = metadata.map { (key, tag) ->
        FavoriteTagOption(key = key, label = tag.label.ifBlank { tag.slug }, count = counts[key] ?: 0)
    }.sortedWith(compareByDescending<FavoriteTagOption> { it.count }.thenBy { it.label })
    return FavoriteTagIndex(options = options, tagsByKey = tagsByKey)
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

private fun folderSections(
    items: List<FavoriteItem>,
    folders: List<FavoriteFolderSummary>,
    foldersByKey: Map<String, Set<String>>,
): List<FavoriteSection> {
    val byFolder = HashMap<String, MutableList<FavoriteItem>>()
    val ungrouped = mutableListOf<FavoriteItem>()
    items.forEach { item ->
        val ids = foldersByKey[item.compositeKey].orEmpty()
        if (ids.isEmpty()) ungrouped += item else ids.forEach { byFolder.getOrPut(it) { mutableListOf() } += item }
    }
    val named = folders.sortedBy { it.position }.map { folder ->
        FavoriteSection(
            key = "FOLDER:${folder.id}",
            title = folder.name,
            items = byFolder[folder.id].orEmpty(),
            folderId = folder.id,
        )
    }
    return if (ungrouped.isEmpty()) named
    else named + FavoriteSection("FOLDER:ungrouped", "未分组", "尚未归入文件夹", ungrouped)
}

private fun tagSections(items: List<FavoriteItem>, tagIndex: FavoriteTagIndex): List<FavoriteSection> {
    val byTag = LinkedHashMap<String, MutableList<FavoriteItem>>()
    val untagged = mutableListOf<FavoriteItem>()
    items.forEach { item ->
        val tags = tagIndex.tagsByKey[item.compositeKey].orEmpty()
        if (tags.isEmpty()) untagged += item
        else tags.forEach { tag ->
            byTag.getOrPut("${tag.namespace}:${tag.slug.lowercase(Locale.ROOT)}") { mutableListOf() } += item
        }
    }
    val order = tagIndex.options.mapIndexed { i, opt -> opt.key to i }.toMap()
    val named = byTag.entries.sortedBy { order[it.key] ?: Int.MAX_VALUE }.map { (key, list) ->
        val label = tagIndex.options.firstOrNull { it.key == key }?.label ?: key
        FavoriteSection("TAG:$key", label, "同一作品可出现在多个标签下", list)
    }
    return if (untagged.isEmpty()) named else named + FavoriteSection("TAG:untagged", "未标记", "这些收藏还没有可用标签", untagged)
}

private fun authorSections(
    items: List<FavoriteItem>,
    authorOverrides: Map<String, List<TagRef>>,
    siteAuthors: Map<String, List<TagRef>>,
): List<FavoriteSection> {
    val byAuthor = LinkedHashMap<String, MutableList<FavoriteItem>>()
    val unknown = mutableListOf<FavoriteItem>()
    items.forEach { item ->
        val labels = effectiveAuthorLabels(item, authorOverrides, siteAuthors)
        if (labels.isEmpty()) unknown += item
        else labels.forEach { byAuthor.getOrPut(it) { mutableListOf() } += item }
    }
    val named = byAuthor.entries.sortedBy { it.key.lowercase(Locale.ROOT) }.map { (author, list) ->
        FavoriteSection("AUTHOR:$author", author, "作者", list)
    }
    return if (unknown.isEmpty()) named else named + FavoriteSection("AUTHOR:unknown", "未指定作者", "可手动为该作品设置作者", unknown)
}
