package com.raven.app.core.common

import com.raven.app.core.model.AdvancedSearchFilters

/**
 * Injects the user's blocked terms into a feed request's server-side `excludeTags`.
 *
 * Home / Explore / site-feed listings used to send the raw request, so sites that omit tags from
 * listing payloads returned blocked works and the client had no tag to filter on. Feeding the
 * terms into `excludeTags` lets each plugin drop them server-side (e.g. nhentai `-tag:"..."`)
 * while the existing client-side [ContentFilter] pass still covers plugins that filter locally.
 */
object BlockedTermExcludeInjection {
    const val MAX_SERVER_EXCLUDE_BLOCKED_TERMS: Int = 16
    const val DEFAULT_MAX_SLUGS_PER_TERM: Int = 2

    private val SEPARATOR_REGEX = Regex("[_\\-\\s]+")

    private fun canonicalDedupKey(raw: String): String {
        val (ns, bareRaw) = TagDictionary.splitNamespace(raw)
        val bare = TagDictionary.normalizeBareSlug(bareRaw)
        return if (ns.isNotEmpty()) "$ns:$bare" else bare
    }

    /**
     * Produces canonical space-separated slugs (e.g. `"big breasts"`, `"female:big breasts"`)
     * so each site plugin formats them according to its own search grammar (E-Hentai quotes + `$`,
     * nhentai `-tag:"..."`, Hitomi underscores, R34V quotes) without hyphen-poisoning multi-word tags.
     *
     * When [retainUnmappedTerms] is `true`, CJK terms missing from [tagDictionary] are preserved
     * verbatim for CJK-native search endpoints.
     */
    fun merge(
        existingExcludeTags: List<String>,
        effectiveBlockedTerms: Collection<String>,
        tagDictionary: TagDictionary,
        maxTerms: Int = MAX_SERVER_EXCLUDE_BLOCKED_TERMS,
        retainUnmappedTerms: Boolean = false,
        maxSlugsPerTerm: Int = DEFAULT_MAX_SLUGS_PER_TERM,
    ): List<String> {
        if (effectiveBlockedTerms.isEmpty()) return existingExcludeTags
        val result = LinkedHashSet<String>()
        val seenKeys = HashSet<String>()
        for (raw in existingExcludeTags) {
            val trimmed = raw.trim()
            val key = canonicalDedupKey(trimmed)
            if (trimmed.isNotEmpty() && key.isNotEmpty() && seenKeys.add(key)) {
                result.add(trimmed)
            }
        }
        val cap = maxOf(result.size, maxTerms)
        val perTermLimit = maxSlugsPerTerm.coerceAtLeast(1)

        // Expand each blocked term into its bounded candidate list first, then drain round-robin
        // so one term with multiple synonyms cannot exhaust the entire server-exclude budget.
        val buckets = ArrayList<List<String>>(effectiveBlockedTerms.size)
        for (term in effectiveBlockedTerms) {
            val trimmed = term.trim()
            if (trimmed.isEmpty()) continue
            val mapped = tagDictionary.canonicalEnglishSlugs(trimmed)
                .map { rawSlug ->
                    val (ns, bareRaw) = TagDictionary.splitNamespace(rawSlug)
                    val canonicalBare = bareRaw.trim().lowercase().replace(SEPARATOR_REGEX, " ").trim()
                    if (ns.isNotEmpty()) "$ns:$canonicalBare" else canonicalBare
                }
                .filter(String::isNotEmpty)
                .distinct()
                .take(perTermLimit)
            if (mapped.isNotEmpty()) {
                buckets.add(mapped)
            } else if (retainUnmappedTerms) {
                buckets.add(listOf(trimmed))
            }
        }

        var round = 0
        var addedAny = true
        while (result.size < cap && addedAny) {
            addedAny = false
            for (bucket in buckets) {
                if (result.size >= cap) break
                if (round < bucket.size) {
                    val candidate = bucket[round]
                    val key = canonicalDedupKey(candidate)
                    if (key.isNotEmpty() && seenKeys.add(key)) {
                        result.add(candidate)
                    }
                    addedAny = true
                }
            }
            round++
        }
        return result.toList()
    }

    /**
     * Returns [filters] with blocked terms merged into `excludeTags`. Identity-equal input is
     * returned unchanged when nothing needs to be added, so unaffected requests skip a copy.
     */
    fun apply(
        filters: AdvancedSearchFilters,
        effectiveBlockedTerms: Collection<String>,
        tagDictionary: TagDictionary,
        maxTerms: Int = MAX_SERVER_EXCLUDE_BLOCKED_TERMS,
        retainUnmappedTerms: Boolean = false,
        maxSlugsPerTerm: Int = DEFAULT_MAX_SLUGS_PER_TERM,
    ): AdvancedSearchFilters {
        if (effectiveBlockedTerms.isEmpty()) return filters
        val merged = merge(
            existingExcludeTags = filters.excludeTags,
            effectiveBlockedTerms = effectiveBlockedTerms,
            tagDictionary = tagDictionary,
            maxTerms = maxTerms,
            retainUnmappedTerms = retainUnmappedTerms,
            maxSlugsPerTerm = maxSlugsPerTerm,
        )
        return if (merged == filters.excludeTags) filters else filters.copy(excludeTags = merged)
    }
}
