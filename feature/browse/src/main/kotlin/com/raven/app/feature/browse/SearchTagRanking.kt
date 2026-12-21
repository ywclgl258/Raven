package com.raven.app.feature.browse

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.TagDisplayText
import com.raven.app.core.common.TagSuggestion
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef

/** Built-in dictionary entries follow E-Hentai slug conventions; only these sites use them natively. */
private val EH_FAMILY_SITES = setOf(SiteId.EHENTAI, SiteId.EXHENTAI)

/**
 * Ranks trending tags from a site's works and cached tags using the tag translation preference.
 */
internal fun buildTrendingTags(
    siteId: SiteId,
    works: List<MediaItem>,
    cachedTagsByKey: Map<String, List<TagRef>>,
    translateTags: Boolean,
    tagDictionary: TagDictionary,
    defaultLanguage: ComicLanguage = ComicLanguage.ALL,
): List<SearchTrendingTag> {
    val fallback = if (defaultLanguage == ComicLanguage.ALL && siteId in EH_FAMILY_SITES) {
        tagDictionary.builtInTagEntries(limit = SearchViewModel.MAX_TRENDING_TAGS)
    } else emptyList()
    val prefix = "${siteId.value}:"
    val siteCache = cachedTagsByKey.mapNotNull { (key, tags) -> tags.takeIf { key.startsWith(prefix) } }
    val ranked = nativeTrendingTags(works, cachedTagsByKey, siteCache, fallback)
        ?: rankTrendingTags(works, cachedTagsByKey, siteCache, fallback)
    return ranked.mapIndexed { index, tag ->
        val localized = if (translateTags) {
            tagDictionary.translate(tag.slug.lowercase(), tag.namespace)
                ?: tagDictionary.translate(tag.label, tag.namespace)
                ?: tag.label
        } else tag.slug
        SearchTrendingTag(tag.slug, TagDisplayText.display(localized), tag.count, index + 1)
    }
}

internal data class RankedTag(val slug: String, val label: String, val namespace: String, val count: Int)

private fun RustParsers.Packet.tag(tag: TagRef) {
    text(tag.slug)
    text(tag.label)
    text(tag.namespace)
}

internal fun nativeTrendingTags(
    works: List<MediaItem>,
    cachedTagsByKey: Map<String, List<TagRef>>,
    siteCache: List<List<TagRef>>,
    fallback: List<TagSuggestion>,
): List<RankedTag>? = RustParsers.request(26, {
    int(SearchViewModel.MAX_TRENDING_TAGS)
    int(works.size)
    works.forEach { item ->
        val cached = cachedTagsByKey[item.compositeKey].orEmpty()
        int(item.tags.size + cached.size)
        item.tags.forEach { tag(it) }
        cached.forEach { tag(it) }
    }
    int(siteCache.size)
    siteCache.forEach { tags ->
        int(tags.size)
        tags.forEach { tag(it) }
    }
    int(fallback.size)
    fallback.forEach {
        text(it.slug)
        text(it.localizedName)
        text(it.namespace)
    }
}) {
    val size = count(4 * Int.SIZE_BYTES)
    require(size <= SearchViewModel.MAX_TRENDING_TAGS)
    List(size) {
        RankedTag(text(), text(), text(), int()).also { require(it.slug.isNotBlank() && it.count > 0) }
    }
}

internal fun rankTrendingTags(
    works: List<MediaItem>,
    cachedTagsByKey: Map<String, List<TagRef>>,
    siteCache: List<List<TagRef>>,
    fallback: List<TagSuggestion>,
): List<RankedTag> {
    val tags = mutableMapOf<String, RankedTag>()
    fun record(tag: TagRef, weight: Int) {
        val slug = tag.slug.trim()
        if (slug.isEmpty()) return
        val key = slug.lowercase()
        val first = tags[key]
        val namespace = tag.namespace.ifBlank { "" }
        tags[key] = if (first == null) {
            RankedTag(slug, tag.label.ifBlank { slug }, namespace, weight)
        } else {
            first.copy(count = first.count + weight, namespace = first.namespace.ifBlank { namespace })
        }
    }
    works.forEachIndexed { index, item ->
        item.tags.forEach { record(it, works.size - index) }
        cachedTagsByKey[item.compositeKey]?.forEach { record(it, works.size - index) }
    }
    siteCache.forEach { group -> group.forEach { record(it, 2) } }
    val limit = SearchViewModel.MAX_TRENDING_TAGS
    val result = tags.entries.sortedWith(
        compareByDescending<Map.Entry<String, RankedTag>> { it.value.count }.thenBy { it.key },
    ).take(limit).mapTo(mutableListOf()) { it.value }
    if (result.size < limit) {
        fallback.forEachIndexed { index, suggestion ->
            if (result.size == limit) return result
            val slug = suggestion.slug.trim()
            if (slug.isNotEmpty() && slug.lowercase() !in tags) {
                val tag = TagRef(slug, suggestion.localizedName, suggestion.namespace)
                record(tag, limit - index)
                result.add(tags.getValue(slug.lowercase()))
            }
        }
    }
    return result
}
