package com.raven.app.core.common

/**
 * Translation / synonym lookup logic for [TagDictionary], split out to keep the public class small.
 *
 * The community tier answers from the resident Rust index when it is loaded (ops 77..=79)
 * and from the pure Kotlin layer otherwise. Both keep the same priority order:
 * `USER_CUSTOM` > `COMMUNITY_EHTAG` > `BUILTIN` > compound-word splitter.
 */
internal fun TagDictionary.translateInternal(rawSlug: String, namespace: String? = null): String? {
    val (embeddedNs, bareRaw) = TagSlugNormalizer.splitNamespace(rawSlug)
    val bare = TagSlugNormalizer.normalizeBareSlug(bareRaw)
    if (bare.isEmpty()) return null
    val effectiveNs = TagSlugNormalizer.normalizeNamespace(namespace).ifEmpty { embeddedNs }
    val custom = customLayer
    val community = communityLayer

    // Tier 1: User custom overrides (namespaced -> bare -> singular/plural).
    lookupLayerEntry(custom, bare, effectiveNs)?.let { return it.second }
    // Tier 2: Community EhTagTranslation (resident index or JVM layer).
    if (nativeCommunityActive) {
        nativeCommunityTranslation(rawSlug, effectiveNs)?.let { return it }
    } else {
        lookupLayerEntry(community, bare, effectiveNs)?.let { return it.second }
    }
    // Tier 3: Bundled built-in dictionary.
    lookupWithInflectionEntry(builtInNormalizedMap, bare, "")?.let { return it.second }
    // Tier 4: Compound-word smart splitter.
    return translateCompound(custom, community, bare)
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
    val forward = if (nativeCommunityActive) {
        // The resident index answers with the translation only, so the matched key is the query.
        val zh = lookupLayerEntry(custom, bare, ns)?.second
            ?: nativeCommunityTranslation(term, ns)
            ?: lookupWithInflectionEntry(builtInNormalizedMap, bare, "")?.second
        zh?.let { bare to it }
    } else {
        lookupDirectWithKey(custom, community, builtInNormalizedMap, bare, ns)
    }
    forward?.let { (matchedKey, zh) ->
        if (matchedKey.isNotEmpty() && matchedKey != bare) {
            result.add(matchedKey)
        }
        val zhNorm = TagSlugNormalizer.normalizeChineseKey(zh)
        if (zhNorm.isNotEmpty()) {
            result.add(zhNorm)
            // Backfill peer English synonyms sharing the same Chinese translation (e.g. futa <-> futanari)
            custom.reverseZhToEn[zhNorm]?.forEach(result::add)
            builtInReverseZhToEn[zhNorm]?.forEach(result::add)
            communityReverseSlugs(zhNorm).forEach(result::add)
        }
    }

    // Reverse lookup (Chinese -> English) across Custom -> Built-in -> Community
    val zhKey = TagSlugNormalizer.normalizeChineseKey(bare)
    if (zhKey != bare && zhKey.isNotEmpty()) {
        result.add(zhKey)
    }
    custom.reverseZhToEn[zhKey]?.forEach(result::add)
    builtInReverseZhToEn[zhKey]?.forEach(result::add)
    communityReverseSlugs(zhKey).forEach(result::add)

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
    collect(communityReverseSlugs(zhKey))
    return matches.toList()
}

/** Community reverse rows, from the resident index or from the JVM layer. */
private fun TagDictionary.communityReverseSlugs(zhKey: String): List<String> =
    if (nativeCommunityActive) {
        NativeTagDictionary.canonicalEnglishSlugs(zhKey).orEmpty()
    } else {
        communityLayer.reverseZhToEn[zhKey].orEmpty()
    }

/** One community translation from the resident index, or null when it holds no row. */
private fun TagDictionary.nativeCommunityTranslation(rawSlug: String, namespace: String): String? =
    NativeTagDictionary.translate(listOf(namespace to rawSlug))?.firstOrNull()

/** Tier lookup inside one layer: namespaced first, then bare, each with inflection variants. */
private fun lookupLayerEntry(layer: TagLayer, bare: String, ns: String): Pair<String, String>? {
    if (ns.isNotEmpty()) {
        lookupWithInflectionEntry(layer.namespaced, bare, ns)?.let { return it }
    }
    return lookupWithInflectionEntry(layer.bare, bare, "")
}

private fun lookupDirectWithKey(
    custom: TagLayer,
    community: TagLayer,
    builtInNormalized: Map<String, String>,
    bare: String,
    ns: String,
): Pair<String, String>? {
    // Tier 1: User Custom (namespaced -> bare -> singular/plural)
    lookupLayerEntry(custom, bare, ns)?.let { return it }

    // Tier 2: Community EhTagTranslation (namespaced -> bare -> singular/plural)
    lookupLayerEntry(community, bare, ns)?.let { return it }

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
private fun TagDictionary.translateCompound(
    custom: TagLayer,
    community: TagLayer,
    bare: String,
): String? {
    val tokens = compoundTokens(bare) ?: return null
    val phrases = compoundPhrases(tokens)
    // One resident round trip answers every candidate phrase.
    val resident = residentCommunityTranslations(phrases)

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
            val communityAnswer = if (nativeCommunityActive) {
                resident[phrase]
            } else {
                lookupWithInflectionEntry(community.bare, phrase, "")?.second
            }
            val translated = lookupWithInflectionEntry(custom.bare, phrase, "")?.second
                ?: communityAnswer
                ?: lookupWithInflectionEntry(builtInNormalizedMap, phrase, "")?.second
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

/** Community translations for the compound candidates, answered by the resident index. */
private fun TagDictionary.residentCommunityTranslations(phrases: List<String>): Map<String, String?> {
    if (!nativeCommunityActive) return emptyMap()
    val resident = NativeTagDictionary.translate(phrases.map { "" to it }) ?: return emptyMap()
    val answers = HashMap<String, String?>(phrases.size)
    phrases.forEachIndexed { index, phrase -> answers[phrase] = resident.getOrNull(index) }
    return answers
}

/** Splits a compound slug into tokens, or null when it cannot be a compound. */
private fun compoundTokens(bare: String): List<String>? {
    val tokens = bare.split(' ').filter { it.isNotEmpty() }
    return if (tokens.size in 2..8) tokens else null
}

/** Every candidate phrase of the compound splitter, longest window first. */
private fun compoundPhrases(tokens: List<String>): List<String> {
    val phrases = ArrayList<String>(tokens.size * 3)
    for (start in tokens.indices) {
        for (len in minOf(3, tokens.size - start) downTo 1) {
            phrases.add(
                if (len == 1) {
                    tokens[start]
                } else {
                    tokens.subList(start, start + len).joinToString(" ")
                },
            )
        }
    }
    return phrases
}
