package com.raven.app.core.model

/** How a freshly loaded serial catalogue relates to what a follow already knows. */
enum class SeriesCatalogIntegrity {
    /** Same chapter set in a new order: trustworthy, but nothing changed to write. */
    REORDERED,
    COMPLETE,
    EMPTY,
    TRUNCATED,
}

/**
 * Classifies one catalogue load for a follow whose known chapter IDs are [knownChapterIds].
 *
 * Only the native chapter IDs the repository already stores are compared, as sets; titles, list
 * positions and renames never participate:
 * - no usable ID -> [SeriesCatalogIntegrity.EMPTY];
 * - fewer than two known chapters are never judged, so a single reissued ID cannot pin a follow;
 * - the same set -> [SeriesCatalogIntegrity.REORDERED] when the order changed, else COMPLETE;
 * - a catalogue that only shrinks (no new ID, at least one known ID missing) is refused as
 *   [SeriesCatalogIntegrity.TRUNCATED];
 * - otherwise the new chapters are real: at most one known anchor may have disappeared, while any
 *   number of new chapters is accepted so a multi-chapter update is never withheld.
 */
fun classifySeriesCatalog(
    knownChapterIds: Collection<String>,
    catalog: List<MediaItem>,
): SeriesCatalogIntegrity {
    val catalogOrder = catalog.map { it.id }.filter { it.isNotEmpty() }.distinct()
    if (catalogOrder.isEmpty()) return SeriesCatalogIntegrity.EMPTY
    val known = knownChapterIds.filter { it.isNotEmpty() }.distinct()
    if (known.size < 2) return SeriesCatalogIntegrity.COMPLETE
    val knownSet = known.toSet()
    val catalogSet = catalogOrder.toSet()
    if (catalogSet == knownSet) {
        return if (catalogOrder != known) SeriesCatalogIntegrity.REORDERED else SeriesCatalogIntegrity.COMPLETE
    }
    val missing = known.count { it !in catalogSet }
    val added = catalogOrder.count { it !in knownSet }
    if (added == 0) return SeriesCatalogIntegrity.TRUNCATED
    return if (missing <= 1) SeriesCatalogIntegrity.COMPLETE else SeriesCatalogIntegrity.TRUNCATED
}
