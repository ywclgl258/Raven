package com.raven.app.core.common

import com.raven.app.core.model.TagTranslationSource
import java.util.Locale

/** One searchable autocomplete row across the custom, built-in, and community layers. */
internal data class SuggestionIndexEntry(
    val displaySlug: String,
    val displaySlugLower: String,
    val normalizedBare: String,
    val namespace: String,
    val localizedName: String,
    val localizedNameLower: String,
    val source: TagTranslationSource,
)

/**
 * Immutable snapshot of one dynamic tag layer (community or custom).
 *
 * [prefixBuckets] is populated only for the community layer; custom layers use a linear scan.
 */
internal class TagLayer(
    val bare: Map<String, String>,
    val namespaced: Map<String, String>,
    val reverseZhToEn: Map<String, List<String>>,
    val suggestions: List<SuggestionIndexEntry>,
    val prefixBuckets: Map<Char, List<SuggestionIndexEntry>>,
    val count: Int,
) {
    companion object {
        val EMPTY = TagLayer(
            bare = emptyMap(),
            namespaced = emptyMap(),
            reverseZhToEn = emptyMap(),
            suggestions = emptyList(),
            prefixBuckets = emptyMap(),
            count = 0,
        )
    }
}

/** Creator namespaces carry artist/circle names, not reusable tag translations. */
private val CREATOR_NAMESPACES: Set<String> = setOf("artist", "group", "circle", "studio")

internal fun buildCommunityLayer(
    communityBare: Map<String, String>,
    communityNamespaced: Map<String, String>,
): TagLayer {
    val explicitBare = LinkedHashMap<String, String>(communityBare.size)
    val normBare = LinkedHashMap<String, String>(communityBare.size)
    val normNs = LinkedHashMap<String, String>(communityNamespaced.size)

    communityBare.forEach { (k, v) ->
        val bare = TagSlugNormalizer.normalizeBareSlug(k)
        val zh = v.trim()
        if (bare.isNotEmpty() && zh.isNotEmpty()) {
            explicitBare[bare] = zh
            normBare[bare] = zh
        }
    }
    val explicitBareCount = explicitBare.size
    communityNamespaced.forEach { (k, v) ->
        val (ns, bare) = TagSlugNormalizer.parseNamespacedKey(k)
        val zh = v.trim()
        if (bare.isNotEmpty() && zh.isNotEmpty()) {
            if (ns.isNotEmpty()) {
                normNs["$ns:$bare"] = zh
                // Skip creator names so unrelated slugs (e.g. category:1 "Misc") cannot collide
                // with artist/circle entries such as group:1 "1" during bare fallback lookups.
                if (ns !in CREATOR_NAMESPACES) normBare.putIfAbsent(bare, zh)
            } else {
                explicitBare[bare] = zh
                normBare[bare] = zh
            }
        }
    }

    val suggestions = buildSuggestionIndex(explicitBare, normNs, TagTranslationSource.COMMUNITY_EHTAG)
    return TagLayer(
        bare = normBare,
        namespaced = normNs,
        reverseZhToEn = buildReverseIndex(normBare, normNs, CREATOR_NAMESPACES),
        suggestions = suggestions,
        prefixBuckets = buildPrefixBuckets(suggestions),
        count = explicitBareCount + normNs.size,
    )
}

internal fun buildCustomLayer(
    customBare: Map<String, String>,
    customNamespaced: Map<String, String>,
): TagLayer {
    val normBare = LinkedHashMap<String, String>(customBare.size)
    val normNs = LinkedHashMap<String, String>(customNamespaced.size)

    customBare.forEach { (k, v) ->
        val bare = TagSlugNormalizer.normalizeBareSlug(k)
        val zh = v.trim()
        if (bare.isNotEmpty() && zh.isNotEmpty()) {
            normBare[bare] = zh
        }
    }
    customNamespaced.forEach { (k, v) ->
        val (ns, bare) = TagSlugNormalizer.parseNamespacedKey(k)
        val zh = v.trim()
        if (bare.isNotEmpty() && zh.isNotEmpty()) {
            if (ns.isNotEmpty()) {
                normNs["$ns:$bare"] = zh
            } else {
                normBare[bare] = zh
            }
        }
    }

    return TagLayer(
        bare = normBare,
        namespaced = normNs,
        reverseZhToEn = buildReverseIndex(normBare, normNs),
        suggestions = buildSuggestionIndex(normBare, normNs, TagTranslationSource.USER_CUSTOM),
        prefixBuckets = emptyMap(),
        count = normBare.size + normNs.size,
    )
}

/** Built-in entries keyed by trimmed lowercase slug. */
internal fun buildBuiltInOriginalMap(entries: Map<String, String>): Map<String, String> =
    buildMap(entries.size) {
        entries.forEach { (k, v) ->
            val slug = k.trim().lowercase(Locale.ROOT)
            if (slug.isNotEmpty() && v.isNotBlank()) {
                put(slug, v.trim())
            }
        }
    }

/** Built-in entries keyed by separator-normalized bare slug. */
internal fun buildNormalizedMap(original: Map<String, String>): Map<String, String> =
    buildMap(original.size) {
        original.forEach { (k, v) ->
            val bare = TagSlugNormalizer.normalizeBareSlug(k)
            if (bare.isNotEmpty()) {
                put(bare, v)
            }
        }
    }

internal fun buildBuiltInSuggestions(original: Map<String, String>): List<SuggestionIndexEntry> =
    original.entries.map { (slug, zh) ->
        SuggestionIndexEntry(
            displaySlug = slug,
            displaySlugLower = slug,
            normalizedBare = TagSlugNormalizer.normalizeBareSlug(slug),
            namespace = "",
            localizedName = zh,
            localizedNameLower = zh.lowercase(Locale.ROOT),
            source = TagTranslationSource.BUILTIN,
        )
    }

internal fun buildReverseIndex(
    bareMap: Map<String, String>,
    namespacedMap: Map<String, String> = emptyMap(),
    excludedNamespaces: Set<String> = emptySet(),
): Map<String, List<String>> {
    if (bareMap.isEmpty() && namespacedMap.isEmpty()) return emptyMap()
    val acc = HashMap<String, LinkedHashSet<String>>()
    fun add(slug: String, zh: String) {
        val zhKey = TagSlugNormalizer.normalizeChineseKey(zh)
        if (zhKey.isEmpty() || slug.isEmpty()) return
        acc.getOrPut(zhKey) { LinkedHashSet(2) }.add(slug)
    }
    bareMap.forEach { (slug, zh) -> add(slug, zh) }
    namespacedMap.forEach { (nsSlug, zh) ->
        if (nsSlug.substringBefore(':', "") in excludedNamespaces) return@forEach
        val bare = nsSlug.substringAfter(':', nsSlug)
        add(bare, zh)
    }
    return acc.mapValues { (_, set) -> set.toList() }
}

internal fun buildSuggestionIndex(
    bareMap: Map<String, String>,
    namespacedMap: Map<String, String>,
    source: TagTranslationSource,
): List<SuggestionIndexEntry> {
    val list = ArrayList<SuggestionIndexEntry>(bareMap.size + namespacedMap.size)
    namespacedMap.forEach { (nsSlug, zh) ->
        val ns = nsSlug.substringBefore(':', "")
        val bare = nsSlug.substringAfter(':', nsSlug)
        list.add(suggestionEntry(bare, ns, zh, source))
    }
    bareMap.forEach { (bare, zh) ->
        list.add(suggestionEntry(bare, "", zh, source))
    }
    return list
}

private fun suggestionEntry(
    bare: String,
    ns: String,
    zh: String,
    source: TagTranslationSource,
): SuggestionIndexEntry = SuggestionIndexEntry(
    displaySlug = bare,
    displaySlugLower = bare,
    normalizedBare = bare,
    namespace = ns,
    localizedName = zh,
    localizedNameLower = zh.lowercase(Locale.ROOT),
    source = source,
)

internal fun buildPrefixBuckets(
    entries: List<SuggestionIndexEntry>,
): Map<Char, List<SuggestionIndexEntry>> {
    if (entries.isEmpty()) return emptyMap()
    val buckets = HashMap<Char, ArrayList<SuggestionIndexEntry>>()
    for (entry in entries) {
        val c1 = entry.normalizedBare.firstOrNull()
        val c2 = entry.displaySlugLower.firstOrNull()
        val c3 = entry.localizedNameLower.firstOrNull()
        if (c1 != null) buckets.getOrPut(c1) { ArrayList() }.add(entry)
        if (c2 != null && c2 != c1) buckets.getOrPut(c2) { ArrayList() }.add(entry)
        if (c3 != null && c3 != c1 && c3 != c2) buckets.getOrPut(c3) { ArrayList() }.add(entry)
    }
    return buckets
}

internal fun TagDictionary.allEntriesSnapshot(): Map<String, String> {
    val community = communityLayer
    val custom = customLayer
    if (community.count == 0 && custom.count == 0) return builtInOriginalMap
    return buildMap(builtInOriginalMap.size + community.bare.size + custom.bare.size) {
        putAll(builtInOriginalMap)
        putAll(community.bare)
        putAll(custom.bare)
    }
}

internal fun TagDictionary.builtInSuggestionPage(limit: Int): List<TagSuggestion> =
    builtInSuggestions.take(limit.coerceAtLeast(0)).map { entry ->
        TagSuggestion(
            slug = entry.displaySlug,
            localizedName = entry.localizedName,
            namespace = entry.namespace,
            source = entry.source,
        )
    }

internal fun sourceRankOf(source: TagTranslationSource): Int = when (source) {
    TagTranslationSource.USER_CUSTOM -> 0
    TagTranslationSource.BUILTIN -> 1
    TagTranslationSource.COMMUNITY_EHTAG -> 2
}
