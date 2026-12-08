package com.raven.app.feature.reader

/**
 * Parses a typed page number and resolves it to a real page in the current chapter.
 *
 * Mirrors the scrubber contract: the user types a *page number* (1-based, not an index), the
 * value is clamped to `1..pageCount`, and sparse offline pages snap to the nearest available
 * page exactly like the slider commit. Wide-page virtual halves are not addressable by number;
 * the jump lands on the page itself (`FULL` half), which the viewport then re-splits.
 */
internal fun resolvePageJump(raw: String, pages: List<Int>, pageCount: Int): Int? {
    val typed = raw.trim().toIntOrNull() ?: return null
    val maxPage = pageCount.coerceAtLeast(pages.maxOrNull() ?: pageCount).coerceAtLeast(1)
    if (typed !in 1..maxPage) return null
    if (pages.isEmpty()) return typed
    return nearestPageIn(pages, typed)
}

/** Whether [raw] is a valid page number for the current chapter, for live field validation. */
internal fun isPageJumpInputValid(raw: String, pages: List<Int>, pageCount: Int): Boolean =
    resolvePageJump(raw, pages, pageCount) != null
