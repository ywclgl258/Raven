package com.raven.app.core.common

import com.raven.app.core.model.BlockedTerm
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef

/**
 * Bilingual content filter matching global (`SiteId.GLOBAL`) and per-site blocked terms against:
 * - Item tags (`slug` and `label`, normalized for `_`, `-`, whitespace, and `namespace:`)
 * - Extra cached detail-page tags (from `MediaTagCacheRepository`)
 * - Titles and URLs (with `_` and `-` unified to spaces)
 * - Chinese <-> English dictionary synonyms via [TagDictionary]
 */
object ContentFilter {

    private val MULTI_SPACE_REGEX = Regex("\\s+")
    private val SEPARATOR_REGEX = Regex("[_\\-]+")

    fun normalizeTerm(raw: String): String =
        ChineseScriptNormalizer.toSimplified(raw.trim())
            .replace(MULTI_SPACE_REGEX, " ")
            .lowercase()

    fun canonicalizeForMatching(raw: String): String {
        val (_, bareRaw) = TagDictionary.splitNamespace(raw)
        return TagDictionary.normalizeBareSlug(bareRaw)
    }

    fun isAllowed(
        item: MediaItem,
        blockedTerms: Collection<String>,
        tagDictionary: TagDictionary = TagDictionary.default,
        extraTags: Collection<TagRef> = emptyList(),
        enabled: Boolean = true,
    ): Boolean {
        if (!enabled || blockedTerms.isEmpty()) return true

        val simplifiedTitle = ChineseScriptNormalizer.toSimplified(item.title)
        val normalizedTitle = simplifiedTitle
            .replace(SEPARATOR_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .lowercase()
        val rawLowerTitle = simplifiedTitle.lowercase()
        val lowerUrl = item.url.lowercase()
        val normalizedUrl = lowerUrl.replace(SEPARATOR_REGEX, " ")

        val authorTokens = item.author?.let { author ->
            buildList(4) {
                val nameSimp = ChineseScriptNormalizer.toSimplified(author.name).trim()
                if (nameSimp.isNotEmpty()) {
                    add(nameSimp.lowercase())
                    add(nameSimp.replace(SEPARATOR_REGEX, " ").replace(MULTI_SPACE_REGEX, " ").lowercase())
                }
                val idSimp = ChineseScriptNormalizer.toSimplified(author.id).trim()
                if (idSimp.isNotEmpty()) {
                    add(idSimp.lowercase())
                    add(idSimp.replace(SEPARATOR_REGEX, " ").replace(MULTI_SPACE_REGEX, " ").lowercase())
                }
            }
        }.orEmpty()

        val allTags = if (extraTags.isEmpty()) item.tags else item.tags + extraTags
        val bareTagTokens = HashSet<String>(allTags.size * 4)
        val namespacedTagTokens = HashSet<String>(allTags.size * 3)
        val unnamespacedTagTokens = HashSet<String>(allTags.size * 2)
        if (allTags.isNotEmpty()) {
            for (tag in allTags) {
                val (slugNs, slugBareRaw) = TagDictionary.splitNamespace(tag.slug)
                val effectiveNs = tag.namespace.trim().lowercase().ifEmpty { slugNs }
                val tokens = LinkedHashSet<String>(6)

                val slugNorm = normalizeTerm(tag.slug)
                if (slugNorm.isNotEmpty()) tokens.add(slugNorm)
                val slugBare = TagDictionary.normalizeBareSlug(slugBareRaw)
                if (slugBare.isNotEmpty()) tokens.add(slugBare)
                val labelNorm = normalizeTerm(tag.label)
                if (labelNorm.isNotEmpty()) tokens.add(labelNorm)
                val labelBare = canonicalizeForMatching(tag.label)
                if (labelBare.isNotEmpty()) tokens.add(labelBare)

                // Bidirectional expansion so list filtering agrees with detail-page tag pills
                if (slugBare.isNotEmpty()) {
                    tagDictionary.expandSynonyms(if (effectiveNs.isNotEmpty()) "$effectiveNs:$slugBare" else slugBare)
                        .forEach { syn ->
                            val (_, synBare) = TagDictionary.splitNamespace(syn)
                            if (synBare.isNotEmpty()) tokens.add(synBare)
                        }
                }
                if (labelBare.isNotEmpty() && labelBare != slugBare) {
                    tagDictionary.expandSynonyms(labelBare).forEach { syn ->
                        val (_, synBare) = TagDictionary.splitNamespace(syn)
                        if (synBare.isNotEmpty()) tokens.add(synBare)
                    }
                }

                for (token in tokens) {
                    bareTagTokens.add(token)
                    if (effectiveNs.isNotEmpty()) {
                        namespacedTagTokens.add("$effectiveNs:$token")
                    } else {
                        unnamespacedTagTokens.add(token)
                    }
                }
            }
        }

        return blockedTerms.none { raw ->
            val rawTerm = normalizeTerm(raw)
            if (rawTerm.isEmpty()) return@none false

            val (termNs, termBareRaw) = TagDictionary.splitNamespace(rawTerm)
            val bare = TagDictionary.normalizeBareSlug(termBareRaw)
            val candidates = LinkedHashSet<String>(6)
            candidates.add(rawTerm)
            if (bare.isNotEmpty()) candidates.add(bare)
            candidates.addAll(tagDictionary.expandSynonyms(rawTerm))

            candidates.any { candidate ->
                if (candidate.isEmpty()) return@any false
                val (_, candBareRaw) = TagDictionary.splitNamespace(candidate)
                val candBare = TagDictionary.normalizeBareSlug(candBareRaw).ifEmpty { candidate }
                val spaced = candBare.replace(SEPARATOR_REGEX, " ").replace(MULTI_SPACE_REGEX, " ").trim()
                val hyphenated = spaced.replace(' ', '-')
                val underscored = spaced.replace(' ', '_')

                if (bareTagTokens.isNotEmpty()) {
                    val matchedTag = if (termNs.isNotEmpty()) {
                        // Explicit namespace constraint: match same namespace OR untagged (no-namespace) tags
                        "$termNs:$candBare" in namespacedTagTokens ||
                            "$termNs:$spaced" in namespacedTagTokens ||
                            candBare in unnamespacedTagTokens ||
                            spaced in unnamespacedTagTokens
                    } else {
                        candidate in bareTagTokens ||
                            candBare in bareTagTokens ||
                            spaced in bareTagTokens
                    }
                    if (matchedTag) return@any true
                }
                if (authorTokens.isNotEmpty() && spaced.isNotEmpty()) {
                    if (authorTokens.any { it.contains(spaced) || it.contains(candBare) }) {
                        return@any true
                    }
                }
                if (spaced.isNotEmpty() && normalizedTitle.contains(spaced)) return@any true
                if (rawLowerTitle.contains(candidate)) return@any true
                lowerUrl.contains(candidate) ||
                    (hyphenated.isNotEmpty() && lowerUrl.contains(hyphenated)) ||
                    (underscored.isNotEmpty() && lowerUrl.contains(underscored)) ||
                    (spaced.isNotEmpty() && normalizedUrl.contains(spaced))
            }
        }
    }

    fun filterAllowed(
        items: List<MediaItem>,
        blockedTermsBySite: Map<SiteId, Collection<String>>,
        tagDictionary: TagDictionary = TagDictionary.default,
        extraTagsByMediaKey: Map<String, Collection<TagRef>> = emptyMap(),
        enabled: Boolean = true,
    ): List<MediaItem> {
        if (!enabled || items.isEmpty() || blockedTermsBySite.isEmpty()) return items
        val globalTerms = blockedTermsBySite[SiteId.GLOBAL].orEmpty()
        return items.filter { item ->
            val siteTerms = blockedTermsBySite[item.siteId].orEmpty()
            val effectiveTerms = when {
                globalTerms.isEmpty() -> siteTerms
                siteTerms.isEmpty() -> globalTerms
                else -> globalTerms + siteTerms
            }
            if (effectiveTerms.isEmpty()) {
                true
            } else {
                val extra = extraTagsByMediaKey[item.compositeKey].orEmpty()
                isAllowed(
                    item = item,
                    blockedTerms = effectiveTerms,
                    tagDictionary = tagDictionary,
                    extraTags = extra,
                    enabled = true,
                )
            }
        }
    }

    fun filterAllowed(
        items: List<MediaItem>,
        blockedTerms: Collection<BlockedTerm>,
        tagDictionary: TagDictionary = TagDictionary.default,
        extraTagsByMediaKey: Map<String, Collection<TagRef>> = emptyMap(),
        enabled: Boolean = true,
    ): List<MediaItem> {
        if (!enabled || items.isEmpty() || blockedTerms.isEmpty()) return items
        val grouped = blockedTerms.groupBy(BlockedTerm::siteId) { it.term }
        return filterAllowed(
            items = items,
            blockedTermsBySite = grouped,
            tagDictionary = tagDictionary,
            extraTagsByMediaKey = extraTagsByMediaKey,
            enabled = true,
        )
    }
}
