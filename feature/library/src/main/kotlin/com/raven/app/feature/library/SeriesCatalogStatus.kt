package com.raven.app.feature.library

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-scoped record of follows whose last catalogue check did not return a trustworthy list.
 *
 * The flag is deliberately not persisted: the durable effect of an incomplete catalogue is that
 * [com.raven.app.core.model.SeriesFollow.lastCheckedAt] and next-check timing stay untouched, so
 * the follow remains due and the next check retries it. Progress and seen chapter IDs are never
 * rewritten for these follows.
 *
 * Each entry carries the follow's creation time, so unfollowing and following the same work again
 * never inherits a stale incomplete flag from the old follow.
 */
class SeriesCatalogStatus {
    private val incomplete = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** Source key to the creation time of the follow whose check came back incomplete. */
    val entries: StateFlow<Map<String, Long>> = incomplete

    fun markIncomplete(sourceKey: String, followCreatedAt: Long) {
        if (sourceKey.isBlank()) return
        incomplete.update { current ->
            // A late answer from an older follow generation must never overwrite a newer mark.
            val existing = current[sourceKey]
            if (existing != null && existing > followCreatedAt) current else current + (sourceKey to followCreatedAt)
        }
    }

    fun clear(sourceKey: String, followCreatedAt: Long? = null) {
        if (sourceKey.isBlank()) return
        incomplete.update { current ->
            if (followCreatedAt != null && current[sourceKey] != followCreatedAt) current else current - sourceKey
        }
    }
}

/** True when [followCreatedAt] is the same follow that was recorded incomplete for [sourceKey]. */
internal fun Map<String, Long>.marksIncomplete(sourceKey: String, followCreatedAt: Long): Boolean =
    this[sourceKey] == followCreatedAt

/** Canonical follow key shared by the runner, the workbench rows and the inbox source ID. */
internal fun seriesFollowSourceKey(siteId: String, seriesId: String): String = "$siteId:$seriesId"
