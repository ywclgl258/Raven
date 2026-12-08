package com.raven.app.core.common

/**
 * Translation / synonym lookup logic for [TagDictionary], split out to keep the public class small.
 */
internal fun TagDictionary.translateInternal(rawSlug: String, namespace: String? = null): String? {
    val (embeddedNs, bareRaw) = TagSlugNormalizer.splitNamespace(rawSlug)
    val bare = TagSlugNormalizer.normalizeBareSlug(bareRaw)
    if (bare.isEmpty()) return null
    val effectiveNs = TagSlugNormalizer.normalizeNamespace(namespace).ifEmpty { embeddedNs }
    val custom = customLayer
    val community = communityLayer

    lookupDirect(custom, community, builtInNormalizedMap, bare, effectiveNs)?.let { return it }
    return translateCompound(custom, community, builtInNormalizedMap, bare)
}

/**
 * Expands a tag into normalized bilingual English <-> Chinese equivalents
 * (e.g. `"触手"` -> `{"触手", "tentacles"}`, `"female:stockings"` -> `{"female:stockings", "stockings", "丝袜"}`).
 * Performs bidirectional expansion so singular/plural inflections (`tentacle` <-> `tentacles`)
 * and shared-translation English synonyms (`futa` <-> `futanari`) match consistently.
 */
internal fun TagDictionary.expandSynonymsInternal(term: String): Set<String> {
    val (ns, bareRaw) = TagSlugNormalizer.splitNamespace(term)
    val bare = TagSlugNormalizer.normalizeBareSlug(bareRaw)
    if (bare.isEmpty()) return emptySet()

    val custom = customLayer
    val community = communityLayer
    val result = LinkedHashSet<String>(6)
    if (ns.isNotEmpty()) {
        result.add("$ns:$bare")
    }
    result.add(bare)

    // Forward lookup (English -> Chinese) using exact/inflection layers only (no compound noise)
    lookupDirectWithKey(custom, community, builtInNormalizedMap, bare, ns)?.let { (matchedKey, zh) ->
        if (matchedKey.isNotEmpty() && matchedKey != bare) {
            result.add(matchedKey)
        }
        val zhNorm = TagSlugNormalizer.normalizeChineseKey(zh)
        if (zhNorm.isNotEmpty()) {
            result.add(zhNorm)
            // Backfill peer English synonyms sharing the same Chinese translation (e.g. futa <-> futanari)
            custom.reverseZhToEn[zhNorm]?.forEach(result::add)
            builtInReverseZhToEn[zhNorm]?.forEach(result::add)
            community.reverseZhToEn[zhNorm]?.forEach(result::add)
        }
    }

    // Reverse lookup (Chinese -> English) across Custom -> Built-in -> Community
    val zhKey = TagSlugNormalizer.normalizeChineseKey(bare)
    if (zhKey != bare && zhKey.isNotEmpty()) {
        result.add(zhKey)
    }
    custom.reverseZhToEn[zhKey]?.forEach(result::add)
    builtInReverseZhToEn[zhKey]?.forEach(result::add)
    community.reverseZhToEn[zhKey]?.forEach(result::add)

    return result
}

/**
 * Maps a Chinese tag to canonical English slugs for original site search. If [term] is already
 * English/ASCII, returns its normalized canonical form.
 */
internal fun TagDictionary.canonicalEnglishSlugsInternal(term: String): List<String> {
    val (ns, bareRaw) = TagSlugNormalizer.splitNamespace(term)
    val bare = TagSlugNormalizer.normalizeBareSlug(bareRaw)
    if (bare.isEmpty()) return emptyList()

    if (!TagSlugNormalizer.containsCjk(bare)) {
        val formatted = if (ns.isNotEmpty()) "$ns:$bare" else bare
        return listOf(formatted)
    }

    val custom = customLayer
    val community = communityLayer
    val zhKey = TagSlugNormalizer.normalizeChineseKey(bare)
    val matches = LinkedHashSet<String>()
    fun collect(list: List<String>?) {
        list?.forEach { en ->
            if (en.isNotBlank() && !TagSlugNormalizer.containsCjk(en)) {
                matches.add(if (ns.isNotEmpty()) "$ns:$en" else en)
            }
        }
    }
    collect(custom.reverseZhToEn[zhKey])
    collect(builtInReverseZhToEn[zhKey])
    collect(community.reverseZhToEn[zhKey])
    return matches.toList()
}

private fun lookupDirect(
    custom: TagLayer,
    community: TagLayer,
    builtInNormalized: Map<String, String>,
    bare: String,
    ns: String,
): String? = lookupDirectWithKey(custom, community, builtInNormalized, bare, ns)?.second

private fun lookupDirectWithKey(
    custom: TagLayer,
    community: TagLayer,
    builtInNormalized: Map<String, String>,
    bare: String,
    ns: String,
): Pair<String, String>? {
    // Tier 1: User Custom (namespaced -> bare -> singular/plural)
    if (ns.isNotEmpty()) {
        lookupWithInflectionEntry(custom.namespaced, bare, ns)?.let { return it }
    }
    lookupWithInflectionEntry(custom.bare, bare, "")?.let { return it }

    // Tier 2: Community EhTagTranslation (namespaced -> bare -> singular/plural)
    if (ns.isNotEmpty()) {
        lookupWithInflectionEntry(community.namespaced, bare, ns)?.let { return it }
    }
    lookupWithInflectionEntry(community.bare, bare, "")?.let { return it }

    // Tier 3: Built-in (bare -> singular/plural)
    lookupWithInflectionEntry(builtInNormalized, bare, "")?.let { return it }

    return null
}

private fun lookupWithInflectionEntry(
    map: Map<String, String>,
    bare: String,
    ns: String,
): Pair<String, String>? {
    if (map.isEmpty()) return null
    fun key(candidate: String): String = if (ns.isNotEmpty()) "$ns:$candidate" else candidate

    map[key(bare)]?.let { return bare to it }

    for (variant in TagSlugNormalizer.singularCandidates(bare)) {
        map[key(variant)]?.let { return variant to it }
    }
    for (variant in TagSlugNormalizer.pluralCandidates(bare)) {
        map[key(variant)]?.let { return variant to it }
    }
    return null
}

/**
 * Tier 4: Greedily matches longest known 3/2/1-word phrases across Tiers 1..3.
 * Succeeds only when at least 2 segments translate AND at least 50% of tokens are covered.
 */
private fun translateCompound(
    custom: TagLayer,
    community: TagLayer,
    builtInNormalized: Map<String, String>,
    bare: String,
): String? {
    val tokens = bare.split(' ').filter { it.isNotEmpty() }
    if (tokens.size !in 2..8) return null

    val parts = ArrayList<String>(tokens.size)
    var matchedSegments = 0
    var translatedTokenCount = 0
    var idx = 0
    while (idx < tokens.size) {
        val maxWindow = minOf(3, tokens.size - idx)
        var matched = false
        for (len in maxWindow downTo 1) {
            val phrase = if (len == 1) {
                tokens[idx]
            } else {
                tokens.subList(idx, idx + len).joinToString(" ")
            }
            val translated = lookupDirect(custom, community, builtInNormalized, phrase, "")
            if (translated != null) {
                parts.add(translated)
                matchedSegments++
                translatedTokenCount += len
                idx += len
                matched = true
                break
            }
        }
        if (!matched) {
            parts.add(tokens[idx])
            idx++
        }
    }

    if (matchedSegments < 2 || translatedTokenCount * 2 < tokens.size) {
        return null
    }
    return parts.joinToString(" ")
}
