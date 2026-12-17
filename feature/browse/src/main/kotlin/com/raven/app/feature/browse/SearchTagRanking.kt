package com.raven.app.feature.browse

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.TagDisplayText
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
    val counts = LinkedHashMap<String, Int>()
    val labels = LinkedHashMap<String, String>()
    val namespaces = LinkedHashMap<String, String>()
    val slugs = LinkedHashMap<String, String>()

    fun recordTag(slugRaw: String, labelRaw: String, nsRaw: String, weight: Int) {
        val slug = slugRaw.trim()
        if (slug.isEmpty()) return
        val key = slug.lowercase()
        counts[key] = (counts[key] ?: 0) + weight
        // Never lowercase the emitted slug: some sites' tag slugs are case-sensitive.
        slugs.putIfAbsent(key, slug)
        labels.putIfAbsent(key, labelRaw.ifBlank { slug })
        if (nsRaw.isNotBlank()) namespaces.putIfAbsent(key, nsRaw)
    }

    works.forEachIndexed { idx, item ->
        val rankWeight = (works.size - idx).coerceAtLeast(1)
        item.tags.forEach { tag ->
            recordTag(tag.slug, tag.label, tag.namespace, weight = rankWeight)
        }
        cachedTagsByKey[item.compositeKey]?.forEach { tag ->
            recordTag(tag.slug, tag.label, tag.namespace, weight = rankWeight)
        }
    }

    val sitePrefix = "${siteId.value}:"
    cachedTagsByKey.forEach { (key, tags) ->
        if (key.startsWith(sitePrefix)) {
            tags.forEach { tag ->
                recordTag(tag.slug, tag.label, tag.namespace, weight = 2)
            }
        }
    }

    val observedKeys = counts.keys.toSet()
    // Built-in EH slugs only serve E-Hentai family sites; other sites must not receive them as padding.
    if (
        counts.size < SearchViewModel.MAX_TRENDING_TAGS &&
        defaultLanguage == ComicLanguage.ALL &&
        siteId in EH_FAMILY_SITES
    ) {
        val fallback = tagDictionary.builtInTagEntries(limit = SearchViewModel.MAX_TRENDING_TAGS)
        fallback.forEachIndexed { idx, sug ->
            val weight = (SearchViewModel.MAX_TRENDING_TAGS - idx).coerceAtLeast(1)
            if (sug.slug.lowercase() !in counts) {
                recordTag(sug.slug, sug.localizedName, sug.namespace, weight = weight)
            }
        }
    }

    return counts.entries
        .sortedWith(
            compareByDescending<Map.Entry<String, Int>> { it.key in observedKeys }
                .thenByDescending { it.value }
                .thenBy { it.key },
        )
        .take(SearchViewModel.MAX_TRENDING_TAGS)
        .mapIndexed { idx, entry ->
            val key = entry.key
            val ns = namespaces[key].orEmpty()
            val slug = slugs[key] ?: key
            val rawLabel = labels[key] ?: slug
            val localized = if (translateTags) {
                TagDisplayText.display(
                    tagDictionary.translate(key, ns)
                        ?: tagDictionary.translate(rawLabel, ns)
                        ?: rawLabel,
                )
            } else {
                TagDisplayText.display(slug)
            }
            SearchTrendingTag(
                slug = slug,
                localizedName = localized,
                count = entry.value,
                rank = idx + 1,
            )
        }
}
