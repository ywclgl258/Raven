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
    val ranked = checkNotNull(nativeTrendingTags(works, cachedTagsByKey, siteCache, fallback)) {
        "Rust trending tag ranking (op 26) unavailable"
    }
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
