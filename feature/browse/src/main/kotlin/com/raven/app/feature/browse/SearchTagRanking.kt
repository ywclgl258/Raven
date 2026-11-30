package com.raven.app.feature.browse

import com.raven.app.core.common.ContentFilter
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef

/**
 * Ranks the trending tags of the discovery sidebar from a site's work list, honoring per-item cached
 * tags, bilingual blocked-term synonyms, and the Chinese tag-translation preference.
 */
internal fun buildTrendingTags(
    siteId: SiteId,
    works: List<MediaItem>,
    cachedTagsByKey: Map<String, List<TagRef>>,
    blockedTerms: List<String>,
    translateTags: Boolean,
    tagDictionary: TagDictionary,
    blockedTermsEnabled: Boolean = true,
): List<SearchTrendingTag> {
    val counts = LinkedHashMap<String, Int>()
    val labels = LinkedHashMap<String, String>()
    val namespaces = LinkedHashMap<String, String>()

    val blockedTokenSet: Set<String> = if (!blockedTermsEnabled || blockedTerms.isEmpty()) {
        emptySet()
    } else {
        buildSet {
            blockedTerms.forEach { raw ->
                val norm = ContentFilter.normalizeTerm(raw)
                if (norm.isNotEmpty()) {
                    add(norm)
                    add(ContentFilter.canonicalizeForMatching(norm))
                    tagDictionary.expandSynonyms(norm).forEach { syn ->
                        add(ContentFilter.normalizeTerm(syn))
                        add(ContentFilter.canonicalizeForMatching(syn))
                    }
                }
            }
        }
    }

    fun isBlockedTag(slug: String, label: String, ns: String): Boolean {
        if (blockedTokenSet.isEmpty()) return false
        val slugNorm = ContentFilter.normalizeTerm(slug)
        val slugBare = ContentFilter.canonicalizeForMatching(slug)
        val labelNorm = ContentFilter.normalizeTerm(label)
        if (slugNorm in blockedTokenSet || slugBare in blockedTokenSet || labelNorm in blockedTokenSet) {
            return true
        }
        val translated = tagDictionary.translate(slug, ns)
            ?: tagDictionary.translate(label, ns)
        if (translated != null && ContentFilter.normalizeTerm(translated) in blockedTokenSet) {
            return true
        }
        return false
    }

    fun recordTag(slugRaw: String, labelRaw: String, nsRaw: String, weight: Int) {
        val slug = slugRaw.trim()
        if (slug.isEmpty()) return
        val key = slug.lowercase()
        if (isBlockedTag(slug, labelRaw, nsRaw)) return
        counts[key] = (counts[key] ?: 0) + weight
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
    if (counts.size < SearchViewModel.MAX_TRENDING_TAGS) {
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
            val rawLabel = labels[key] ?: key
            val localized = if (translateTags) {
                tagDictionary.translate(key, ns)
                    ?: tagDictionary.translate(rawLabel, ns)
                    ?: rawLabel
            } else {
                key
            }
            SearchTrendingTag(
                slug = key,
                localizedName = localized,
                count = entry.value,
                rank = idx + 1,
            )
        }
}
