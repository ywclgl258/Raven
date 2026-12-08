package com.raven.app.core.database.model

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import kotlinx.serialization.Serializable

/**
 * Last explore filter snapshot persisted per site in DataStore (`site_explore_filter_<siteId>`).
 */
@Serializable
data class ExploreFilterState(
    val section: String? = null,
    val category: String? = null,
    val sort: FeedSort = FeedSort.DEFAULT,
    val language: ComicLanguage = ComicLanguage.ALL,
    val advancedFilters: AdvancedSearchFilters = AdvancedSearchFilters(),
) {
    val isEmpty: Boolean
        get() = section.isNullOrBlank() &&
            category.isNullOrBlank() &&
            sort == FeedSort.DEFAULT &&
            language == ComicLanguage.ALL &&
            advancedFilters.isEmpty
}

/**
 * Persisted presentation preferences for the downloads center. Enum names are stored as strings so
 * older clients can safely fall back to defaults when a newer client introduces another option.
 */
@Serializable
data class DownloadViewPreferences(
    val sort: String = "RECENT",
    val groupMode: String = "NONE",
    val tagMatchAll: Boolean = false,
)

/** Local WebDAV revision acknowledged by an upload or a confirmed merge. */
@Serializable
data class WebDavAutoSyncState(
    val targetKey: String = "",
    val remoteResourceKey: String = "",
    val remoteEtag: String? = null,
    val localFingerprint: String? = null,
    val hasConflict: Boolean = false,
    val failureCount: Int = 0,
    val retryAfter: Long = 0L,
)

enum class OfflineAutoCleanupPolicy(val days: Int) {
    OFF(0), WEEK(7), TWO_WEEKS(14), MONTH(30);

    companion object {
        fun fromDays(days: Int?) = entries.firstOrNull { it.days == days } ?: OFF
    }
}
