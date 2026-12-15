package com.raven.app.feature.library

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-scoped record of follows whose last catalogue check did not return a trustworthy list.
 *
 * The flag is deliberately not persisted: the durable effect of an incomplete catalogue is that
 * [com.raven.app.core.model.SeriesFollow.lastCheckedAt] and next-check timing stay untouched, so
 * the follow remains due and the next check retries it. Progress and seen chapter IDs are never
 * rewritten for these follows.
 */
class SeriesCatalogStatus {
    private val incomplete = MutableStateFlow<Set<String>>(emptySet())

    /** Source keys (siteId:seriesId) whose latest check returned an empty or truncated catalogue. */
    val incompleteSourceKeys: StateFlow<Set<String>> = incomplete.asStateFlow()

    fun markIncomplete(sourceKey: String) {
        if (sourceKey.isBlank()) return
        incomplete.update { it + sourceKey }
    }

    fun clear(sourceKey: String) {
        if (sourceKey.isBlank()) return
        incomplete.update { it - sourceKey }
    }
}

/** Canonical follow key shared by the runner, the workbench rows and the inbox source ID. */
internal fun seriesFollowSourceKey(siteId: String, seriesId: String): String = "$siteId:$seriesId"
