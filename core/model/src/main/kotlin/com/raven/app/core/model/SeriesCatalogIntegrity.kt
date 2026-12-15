package com.raven.app.core.model

import kotlinx.serialization.Serializable

/**
 * Trust level of one freshly loaded serial chapter catalogue compared with the chapters a follow
 * already knows. Only [COMPLETE] catalogues may create inbox entries or advance the sync baseline.
 */
@Serializable
enum class SeriesCatalogIntegrity {
    COMPLETE,
    EMPTY,
    TRUNCATED,
}

/**
 * Thresholds for [classifySeriesCatalog]. A missing chapter only proves truncation once the follow
 * has enough history to tell a shortened response apart from ordinary upstream churn.
 *
 * With [SeriesCatalogIntegrityRules.MIN_KNOWN_CHAPTERS] at 2, a two-chapter follow already loses
 * half its catalogue when a response drops one chapter, so the 50% rule applies from then on.
 */
object SeriesCatalogIntegrityRules {
    /**
     * Below this many known chapters a shorter catalogue is treated as ordinary churn. A single
     * known chapter is deliberately excluded: when a site reissues its chapter IDs the one known
     * chapter always disappears, and judging that as truncation would pin the follow forever.
     */
    const val MIN_KNOWN_CHAPTERS: Int = 2

    /** Percentage of known chapters that may disappear before the catalogue is distrusted. */
    const val MISSING_PERCENT: Int = 50
}

/**
 * Classifies one catalogue load for a follow whose known chapter IDs are [knownChapterIds].
 *
 * The comparison is set based, so a reordered, reversed or duplicated catalogue stays [COMPLETE]:
 * only disappearing chapters make a catalogue untrustworthy, never their order or repetition.
 * Sites expose native chapter identities (uuid, slot, hid, numeric id), so an unchanged chapter
 * keeps its ID across renames and reordering.
 */
fun classifySeriesCatalog(
    knownChapterIds: Collection<String>,
    catalog: List<MediaItem>,
): SeriesCatalogIntegrity {
    val catalogIds = catalog.asSequence().map { it.id.trim() }.filter { it.isNotEmpty() }.toSet()
    if (catalogIds.isEmpty()) return SeriesCatalogIntegrity.EMPTY
    val known = knownChapterIds.asSequence().map(String::trim).filter { it.isNotEmpty() }.toSet()
    if (known.size < SeriesCatalogIntegrityRules.MIN_KNOWN_CHAPTERS) return SeriesCatalogIntegrity.COMPLETE
    val missing = known.count { it !in catalogIds }
    return if (missing * 100 >= known.size * SeriesCatalogIntegrityRules.MISSING_PERCENT) {
        SeriesCatalogIntegrity.TRUNCATED
    } else {
        SeriesCatalogIntegrity.COMPLETE
    }
}
