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

// The JNI text frame is bounded. Keep large dictionaries streaming in source order.
private const val TAG_BATCH_SIZE = 1024

private class LayerKey(val index: Int, val bare: String, val namespace: String, val fallback: Boolean)

private fun Map<String, String>.forEachLayerKey(
    scoped: Boolean,
    community: Boolean,
    accept: (key: LayerKey, zh: String) -> Unit,
) {
    entries.asSequence().chunked(TAG_BATCH_SIZE).forEach { batch ->
        val keys = RustParsers.request(71, {
            flag(scoped)
            flag(community)
            strings(CREATOR_NAMESPACES)
            int(batch.size)
            batch.forEach { (raw, _) ->
                text(raw)
                val simplified = ChineseScriptNormalizer.toSimplified(raw)
                text(if (simplified === raw) "" else simplified)
            }
        }) {
            buildList {
                while (hasRemaining()) {
                    val index = int().also { require(it in batch.indices) }
                    val fallback = flag()
                    val bare = text()
                    val namespace = text()
                    require(bare.isNotEmpty() && (scoped || namespace.isEmpty()))
                    add(LayerKey(index, bare, namespace, fallback))
                }
            }
        } ?: batch.mapIndexedNotNull { index, (raw, _) ->
            val (namespace, bare) = if (scoped) TagSlugNormalizer.parseNamespacedKey(raw)
                else "" to TagSlugNormalizer.normalizeBareSlug(raw)
            if (bare.isEmpty()) return@mapIndexedNotNull null
            LayerKey(index, bare, namespace, community && namespace.isNotEmpty() && namespace !in CREATOR_NAMESPACES)
        }
        keys.forEach { key ->
            val zh = batch[key.index].value.trim()
            if (zh.isNotEmpty()) accept(key, zh)
        }
    }
}

internal fun buildCommunityLayer(
    communityBare: Map<String, String>,
    communityNamespaced: Map<String, String>,
): TagLayer {
    val explicitBare = LinkedHashMap<String, String>(communityBare.size)
    val normBare = LinkedHashMap<String, String>(communityBare.size)
    val normNs = LinkedHashMap<String, String>(communityNamespaced.size)

    communityBare.forEachLayerKey(scoped = false, community = true) { key, zh ->
        explicitBare[key.bare] = zh
        normBare[key.bare] = zh
    }
    val explicitBareCount = explicitBare.size
    communityNamespaced.forEachLayerKey(scoped = true, community = true) { key, zh ->
        if (key.namespace.isNotEmpty()) {
            normNs["${key.namespace}:${key.bare}"] = zh
            if (key.fallback) normBare.putIfAbsent(key.bare, zh)
        } else {
            explicitBare[key.bare] = zh
            normBare[key.bare] = zh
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

    customBare.forEachLayerKey(scoped = false, community = false) { key, zh ->
        normBare[key.bare] = zh
    }
    customNamespaced.forEachLayerKey(scoped = true, community = false) { key, zh ->
        if (key.namespace.isNotEmpty()) {
            normNs["${key.namespace}:${key.bare}"] = zh
        } else {
            normBare[key.bare] = zh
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
    fun index(rows: Map<String, String>, scoped: Boolean) {
        rows.entries.asSequence().chunked(TAG_BATCH_SIZE).forEach { batch ->
            val groups = RustParsers.request(72, {
                flag(scoped)
                strings(excludedNamespaces)
                int(batch.size)
                batch.forEach { (slug, zh) ->
                    text(slug)
                    text(ChineseScriptNormalizer.toSimplified(zh))
                }
            }) {
                buildList {
                    while (hasRemaining()) {
                        val zhKey = text()
                        val count = int().also { require(it in 1..batch.size) }
                        add(zhKey to List(count) { text() })
                    }
                }
            }
            if (groups == null) {
                batch.forEach { (slug, zh) ->
                    if (!scoped) add(slug, zh)
                    else if (slug.substringBefore(':', "") !in excludedNamespaces) add(slug.substringAfter(':'), zh)
                }
            } else {
                groups.forEach { (key, values) -> acc.getOrPut(key) { LinkedHashSet(2) }.addAll(values) }
            }
        }
    }
    index(bareMap, scoped = false)
    index(namespacedMap, scoped = true)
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
