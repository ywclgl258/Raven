package com.raven.app.core.common

import com.raven.app.core.model.TagTranslationSource
import java.util.Locale
import kotlinx.serialization.json.Json

data class TagSuggestion(
    val slug: String,
    val localizedName: String,
    val namespace: String = "",
    val source: TagTranslationSource = TagTranslationSource.BUILTIN,
)

/**
 * Four-tier automatic Chinese tag localization engine:
 * 1. User custom overrides (`USER_CUSTOM`)
 * 2. Community EhTagTranslation pack (`COMMUNITY_EHTAG`, 40,000+ tags persisted in Room)
 * 3. Bundled built-in dictionary (`/raven/tag-names.json`, 165 entries)
 * 4. Compound-word smart splitter for multi-word English tags (e.g. `black latex stockings`)
 *
 * Dynamic layers live in an atomically swapped `@Volatile` immutable snapshot for lock-free O(1)
 * lookups across Compose, search, and recommendations. Layer construction lives in
 * `TagDictionaryLayers.kt`; translation/synonym logic lives in `TagDictionaryLookup.kt`.
 */
class TagDictionary(
    entries: Map<String, String>,
) {
    internal val builtInOriginalMap: Map<String, String> = buildBuiltInOriginalMap(entries)
    internal val builtInNormalizedMap: Map<String, String> = buildNormalizedMap(builtInOriginalMap)
    internal val builtInReverseZhToEn: Map<String, List<String>> = buildReverseIndex(builtInNormalizedMap)
    internal val builtInSuggestions: List<SuggestionIndexEntry> = buildBuiltInSuggestions(builtInOriginalMap)

    @Volatile
    internal var communityLayer: TagLayer = TagLayer.EMPTY

    @Volatile
    internal var customLayer: TagLayer = TagLayer.EMPTY

    val builtInSize: Int get() = builtInOriginalMap.size

    val size: Int get() = builtInOriginalMap.size + communityLayer.count + customLayer.count

    fun allEntries(): Map<String, String> = allEntriesSnapshot()

    /**
     * Atomically replaces only the `COMMUNITY_EHTAG` dynamic layer without touching `USER_CUSTOM`.
     */
    fun updateCommunityLayer(
        communityBare: Map<String, String> = emptyMap(),
        communityNamespaced: Map<String, String> = emptyMap(),
    ) {
        communityLayer = buildCommunityLayer(communityBare, communityNamespaced)
    }

    /**
     * Atomically replaces only the `USER_CUSTOM` dynamic layer without rebuilding 40,000+ community tags.
     */
    fun updateCustomLayer(
        customBare: Map<String, String> = emptyMap(),
        customNamespaced: Map<String, String> = emptyMap(),
    ) {
        customLayer = buildCustomLayer(customBare, customNamespaced)
    }

    /**
     * Replaces both dynamic runtime layers hydrated from Room (`COMMUNITY_EHTAG` + `USER_CUSTOM`).
     * Namespaced map keys may be supplied as `"namespace:rawSlug"` (e.g. `"female:big_breasts"`).
     */
    fun updateDynamicLayers(
        communityBare: Map<String, String> = emptyMap(),
        communityNamespaced: Map<String, String> = emptyMap(),
        customBare: Map<String, String> = emptyMap(),
        customNamespaced: Map<String, String> = emptyMap(),
    ) {
        updateCommunityLayer(communityBare, communityNamespaced)
        updateCustomLayer(customBare, customNamespaced)
    }

    /** Clears all dynamic community & custom layers (primarily for deterministic unit tests). */
    fun resetDynamicLayers() {
        communityLayer = TagLayer.EMPTY
        customLayer = TagLayer.EMPTY
    }

    /**
     * Translates a tag slug (optionally carrying `-` exclusion prefix or `namespace:`)
     * through the 4-tier priority chain:
     * 1. User Custom -> 2. Community EhTagTranslation -> 3. Built-in 165 -> 4. Compound-Word Splitter.
     */
    fun translate(rawSlug: String, namespace: String? = null): String? = translateInternal(rawSlug, namespace)

    fun displayLabel(rawSlug: String, fallbackLabel: String = rawSlug, namespace: String? = null): String =
        translate(rawSlug, namespace) ?: fallbackLabel

    /** See `expandSynonymsInternal` for the bidirectional expansion contract. */
    fun expandSynonyms(term: String): Set<String> = expandSynonymsInternal(term)

    /** See `canonicalEnglishSlugsInternal` for the Chinese -> canonical English mapping contract. */
    fun canonicalEnglishSlugs(term: String): List<String> = canonicalEnglishSlugsInternal(term)

    /** Returns curated built-in tag entries for search discovery fallback. */
    fun builtInTagEntries(limit: Int = 12): List<TagSuggestion> = builtInSuggestionPage(limit)

    /**
     * Alias for [suggest] with default limit 12 for tag dictionary & search autocomplete sheets.
     */
    fun suggestions(query: String, limit: Int = 12): List<TagSuggestion> = suggest(query, limit)

    /**
     * Returns prefix-first tag suggestions across Custom + Built-in + Community layers matching
     * either English slug or Chinese translation. Prefix-bucketed for fast 40,000+ tag autocomplete.
     */
    fun suggest(rawQuery: String, limit: Int = 8): List<TagSuggestion> {
        if (rawQuery.isBlank() || limit <= 0) return emptyList()
        val (nsFilter, bareRaw) = TagSlugNormalizer.splitNamespace(rawQuery)
        val needle = TagSlugNormalizer.normalizeBareSlug(bareRaw)
        val needleRaw = bareRaw.trim().lowercase(Locale.ROOT)
        if (needle.isEmpty()) return emptyList()

        val custom = customLayer
        val community = communityLayer
        val exact = ArrayList<SuggestionIndexEntry>()
        val slugPrefix = ArrayList<SuggestionIndexEntry>()
        val zhPrefix = ArrayList<SuggestionIndexEntry>()
        val contains = ArrayList<SuggestionIndexEntry>()
        val containsCap = maxOf(limit * 8, 64)
        val seenBare = HashSet<String>()

        fun consider(list: List<SuggestionIndexEntry>, containsOnly: Boolean = false) {
            for (entry in list) {
                if (nsFilter.isNotEmpty() && entry.namespace != nsFilter) {
                    continue
                }
                if (containsOnly) {
                    if (contains.size >= containsCap) return
                    val isContains = entry.normalizedBare.contains(needle) ||
                        entry.displaySlugLower.contains(needleRaw) ||
                        entry.localizedNameLower.contains(needle)
                    if (!isContains) continue
                    val dedupeKey = if (nsFilter.isNotEmpty()) "${entry.namespace}:${entry.normalizedBare}" else entry.normalizedBare
                    if (seenBare.add(dedupeKey)) {
                        contains.add(entry)
                    }
                    continue
                }

                val isExact = entry.normalizedBare == needle ||
                    entry.displaySlugLower == needleRaw ||
                    entry.localizedNameLower == needle
                val isSlugPrefix = !isExact && (
                    entry.normalizedBare.startsWith(needle) ||
                        entry.displaySlugLower.startsWith(needleRaw)
                    )
                val isZhPrefix = !isExact && !isSlugPrefix && entry.localizedNameLower.startsWith(needle)
                val isContains = !isExact && !isSlugPrefix && !isZhPrefix &&
                    contains.size < containsCap && (
                    entry.normalizedBare.contains(needle) ||
                        entry.displaySlugLower.contains(needleRaw) ||
                        entry.localizedNameLower.contains(needle)
                    )

                if (!isExact && !isSlugPrefix && !isZhPrefix && !isContains) continue

                val dedupeKey = if (nsFilter.isNotEmpty()) "${entry.namespace}:${entry.normalizedBare}" else entry.normalizedBare
                if (!seenBare.add(dedupeKey)) continue

                when {
                    isExact -> exact.add(entry)
                    isSlugPrefix -> slugPrefix.add(entry)
                    isZhPrefix -> zhPrefix.add(entry)
                    else -> contains.add(entry)
                }
            }
        }

        // Scan highest-priority source first so dedupe preserves Custom > Built-in > Community
        consider(custom.suggestions)
        consider(builtInSuggestions)

        val primaryChar = needle.first()
        community.prefixBuckets[primaryChar]?.let { consider(it) }
        val rawFirst = needleRaw.firstOrNull()
        if (rawFirst != null && rawFirst != primaryChar) {
            community.prefixBuckets[rawFirst]?.let { consider(it) }
        }
        if (exact.size + slugPrefix.size + zhPrefix.size < limit && contains.size < containsCap) {
            consider(community.suggestions, containsOnly = true)
        }

        val entryComparator = compareBy<SuggestionIndexEntry>(
            { sourceRankOf(it.source) },
            { it.displaySlug.length },
            { it.displaySlugLower },
        )
        exact.sortWith(entryComparator)
        slugPrefix.sortWith(entryComparator)
        zhPrefix.sortWith(entryComparator)
        contains.sortWith(entryComparator)

        val out = ArrayList<TagSuggestion>(limit)
        fun drain(bucket: List<SuggestionIndexEntry>) {
            for (item in bucket) {
                if (out.size >= limit) return
                out.add(
                    TagSuggestion(
                        slug = item.displaySlug,
                        localizedName = item.localizedName,
                        namespace = item.namespace,
                        source = item.source,
                    ),
                )
            }
        }
        drain(exact)
        drain(slugPrefix)
        drain(zhPrefix)
        drain(contains)
        return out
    }

    companion object {
        private const val RESOURCE_PATH = "/raven/tag-names.json"

        val default: TagDictionary by lazy { loadFromClasspath() }

        fun loadFromClasspath(classLoader: ClassLoader? = TagDictionary::class.java.classLoader): TagDictionary {
            val stream = TagDictionary::class.java.getResourceAsStream(RESOURCE_PATH)
                ?: classLoader?.getResourceAsStream(RESOURCE_PATH.removePrefix("/"))
                ?: return TagDictionary(emptyMap())
            val raw = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val parsed = Json.decodeFromString<Map<String, String>>(raw)
            return TagDictionary(parsed)
        }

        fun normalizeNamespace(raw: String?): String = TagSlugNormalizer.normalizeNamespace(raw)

        /**
         * Splits optional leading `-` exclusion and `namespace:` prefix.
         * Returns `(normalizedNamespace, barePart)`.
         */
        fun splitNamespace(raw: String): Pair<String, String> = TagSlugNormalizer.splitNamespace(raw)

        /**
         * Normalizes a bare tag slug: strips leading `-`, converts `_` and `-` to single space,
         * collapses whitespace, and lowercases.
         */
        fun normalizeBareSlug(raw: String): String = TagSlugNormalizer.normalizeBareSlug(raw)
    }
}
