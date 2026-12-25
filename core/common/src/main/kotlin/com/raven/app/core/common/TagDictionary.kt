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
 *
 * The 40,000+ row `COMMUNITY_EHTAG` layer can also live in the resident Rust index
 * (ops 76..=79). Then the JVM copy is dropped and every community lookup goes native.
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

    /** Community rows held by the resident Rust index; zero while the JVM layer is used. */
    @Volatile
    internal var nativeCommunityCount: Int = 0

    val builtInSize: Int get() = builtInOriginalMap.size

    val size: Int get() =
        builtInOriginalMap.size + communityLayer.count + customLayer.count + nativeCommunityCount

    /** True when the community layer answers from the resident Rust index. */
    internal val nativeCommunityActive: Boolean get() = nativeCommunityCount > 0

    /**
     * Snapshot of the layers that live on the JVM heap. The resident index keeps the
     * community rows out of that heap, so they are not part of this snapshot.
     */
    fun allEntries(): Map<String, String> = allEntriesSnapshot()

    /**
     * Atomically replaces only the `COMMUNITY_EHTAG` dynamic layer without touching `USER_CUSTOM`.
     * This is the pure Kotlin fallback; it gives the community layer back to the JVM.
     */
    fun updateCommunityLayer(
        communityBare: Map<String, String> = emptyMap(),
        communityNamespaced: Map<String, String> = emptyMap(),
    ) {
        nativeCommunityCount = 0
        communityLayer = buildCommunityLayer(communityBare, communityNamespaced)
    }

    /**
     * Hands the `COMMUNITY_EHTAG` layer to the resident Rust index and releases the JVM
     * copy that held 40,000+ tag rows. [count] is the number of resident rows.
     */
    fun markCommunityLayerNative(count: Int) {
        nativeCommunityCount = count
        communityLayer = TagLayer.EMPTY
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
        nativeCommunityCount = 0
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
        val collector = SuggestionCollector(nsFilter, needle, needleRaw, maxOf(limit * 8, 64), limit)

        // Scan highest-priority source first so dedupe preserves Custom > Built-in > Community
        collector.consider(custom.suggestions)
        collector.consider(builtInSuggestions)

        if (nativeCommunityActive) {
            // The resident index already ranks and buckets the community rows.
            NativeTagDictionary.suggest(rawQuery, limit * 8)?.let { resident ->
                collector.consider(resident.map { it.toIndexEntry() })
            }
            return collector.drain()
        }

        val primaryChar = needle.first()
        community.prefixBuckets[primaryChar]?.let { collector.consider(it) }
        val rawFirst = needleRaw.firstOrNull()
        if (rawFirst != null && rawFirst != primaryChar) {
            community.prefixBuckets[rawFirst]?.let { collector.consider(it) }
        }
        if (collector.needsCommunityContainsScan()) {
            collector.consider(community.suggestions, containsOnly = true)
        }
        return collector.drain()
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

private enum class SuggestionMatch { EXACT, SLUG_PREFIX, ZH_PREFIX, CONTAINS, NONE }

/**
 * Bucketed suggestion accumulator: classification, de-duplication and draining are separate small
 * functions so each ranking rule stays readable instead of one deeply nested scan (AGENTS.md §2.1).
 */
private class SuggestionCollector(
    private val nsFilter: String,
    private val needle: String,
    private val needleRaw: String,
    private val containsCap: Int,
    private val limit: Int,
) {
    private val exact = ArrayList<SuggestionIndexEntry>()
    private val slugPrefix = ArrayList<SuggestionIndexEntry>()
    private val zhPrefix = ArrayList<SuggestionIndexEntry>()
    private val contains = ArrayList<SuggestionIndexEntry>()
    private val seenBare = HashSet<String>()

    /** Community full scan is only worth it when the higher buckets cannot fill the page. */
    fun needsCommunityContainsScan(): Boolean =
        exact.size + slugPrefix.size + zhPrefix.size < limit && contains.size < containsCap

    fun consider(list: List<SuggestionIndexEntry>, containsOnly: Boolean = false) {
        for (entry in list) {
            if (nsFilter.isNotEmpty() && entry.namespace != nsFilter) continue
            if (containsOnly) addContainsOnly(entry) else addRanked(entry)
        }
    }

    fun drain(): List<TagSuggestion> {
        val comparator = compareBy<SuggestionIndexEntry>(
            { sourceRankOf(it.source) },
            { it.displaySlug.length },
            { it.displaySlugLower },
        )
        exact.sortWith(comparator)
        slugPrefix.sortWith(comparator)
        zhPrefix.sortWith(comparator)
        contains.sortWith(comparator)

        val out = ArrayList<TagSuggestion>(limit)
        for (bucket in listOf(exact, slugPrefix, zhPrefix, contains)) {
            for (item in bucket) {
                if (out.size >= limit) return out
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
        return out
    }

    private fun addContainsOnly(entry: SuggestionIndexEntry) {
        if (contains.size >= containsCap) return
        if (!containsMatch(entry)) return
        if (seenBare.add(dedupeKey(entry))) contains.add(entry)
    }

    private fun addRanked(entry: SuggestionIndexEntry) {
        val match = rankOf(entry)
        if (match == SuggestionMatch.NONE) return
        if (!seenBare.add(dedupeKey(entry))) return
        when (match) {
            SuggestionMatch.EXACT -> exact.add(entry)
            SuggestionMatch.SLUG_PREFIX -> slugPrefix.add(entry)
            SuggestionMatch.ZH_PREFIX -> zhPrefix.add(entry)
            SuggestionMatch.CONTAINS -> contains.add(entry)
            SuggestionMatch.NONE -> Unit
        }
    }

    private fun rankOf(entry: SuggestionIndexEntry): SuggestionMatch {
        if (isExact(entry)) return SuggestionMatch.EXACT
        if (isSlugPrefix(entry)) return SuggestionMatch.SLUG_PREFIX
        if (entry.localizedNameLower.startsWith(needle)) return SuggestionMatch.ZH_PREFIX
        if (contains.size < containsCap && containsMatch(entry)) return SuggestionMatch.CONTAINS
        return SuggestionMatch.NONE
    }

    private fun isExact(entry: SuggestionIndexEntry): Boolean =
        entry.normalizedBare == needle ||
            entry.displaySlugLower == needleRaw ||
            entry.localizedNameLower == needle

    private fun isSlugPrefix(entry: SuggestionIndexEntry): Boolean =
        entry.normalizedBare.startsWith(needle) || entry.displaySlugLower.startsWith(needleRaw)

    private fun containsMatch(entry: SuggestionIndexEntry): Boolean =
        entry.normalizedBare.contains(needle) ||
            entry.displaySlugLower.contains(needleRaw) ||
            entry.localizedNameLower.contains(needle)

    private fun dedupeKey(entry: SuggestionIndexEntry): String =
        if (nsFilter.isNotEmpty()) "${entry.namespace}:${entry.normalizedBare}" else entry.normalizedBare
}
