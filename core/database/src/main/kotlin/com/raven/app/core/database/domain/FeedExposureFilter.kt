package com.raven.app.core.database.domain

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.MediaItem

/**
 * Keeps a fresh recommendation batch free of works the user already rejected.
 *
 * Blocked works are removed unconditionally: an explicit block must never come back. Works the
 * user merely saw or skipped are removed while alternatives remain, because the feed sources
 * return a small rotating window that would otherwise starve.
 */
object FeedExposureFilter {
    /** How long an exposure keeps a work out of later batches. */
    const val DEFAULT_WINDOW_MS: Long = 6L * 60L * 60L * 1000L

    /** How long an explicitly skipped work stays out of later batches. */
    const val SKIP_WINDOW_MS: Long = 7L * 24L * 60L * 60L * 1000L

    /** How long a merely scrolled-past work stays out of later batches. */
    const val PASS_WINDOW_MS: Long = 24L * 60L * 60L * 1000L

    fun filter(
        candidates: List<MediaItem>,
        excludedKeys: Set<String>,
        blockedKeys: Set<String> = emptySet(),
    ): List<MediaItem> {
        if (candidates.isEmpty() || (excludedKeys.isEmpty() && blockedKeys.isEmpty())) return candidates
        if (4L + 4L * candidates.size > MAX_DATABASE_PACKET_BYTES) {
            return filterOversized(candidates, excludedKeys, blockedKeys)
        }
        return checkNotNull(RustParsers.request(21, {
            int(candidates.size)
            for (item in candidates) {
                int(when (item.compositeKey) {
                    in blockedKeys -> 2
                    in excludedKeys -> 1
                    else -> 0
                })
            }
        }) { indices(candidates.size).map(candidates::get) }) {
            "Rust feed exposure filter (op 21) unavailable"
        }
    }

    private fun filterOversized(
        candidates: List<MediaItem>,
        excludedKeys: Set<String>,
        blockedKeys: Set<String>,
    ): List<MediaItem> {
        val allowed = if (blockedKeys.isEmpty()) candidates else {
            candidates.filterNot { it.compositeKey in blockedKeys }
        }
        if (allowed.isEmpty() || excludedKeys.isEmpty()) return allowed
        val fresh = allowed.filterNot { it.compositeKey in excludedKeys }
        return fresh.ifEmpty { allowed }
    }
}
