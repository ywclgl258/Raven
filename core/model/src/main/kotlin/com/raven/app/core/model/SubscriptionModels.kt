package com.raven.app.core.model

import kotlinx.serialization.Serializable

@Serializable
data class TagSubscription(
    val siteId: SiteId,
    val slug: String,
    val label: String,
    val url: String,
    val scope: SearchScope = SearchScope.TAG,
    val sortOrder: Int = 0,
    val createdAt: Long = 0L,
    val lastCheckedAt: Long? = null,
    val avgUpdateIntervalMs: Long? = null,
    val nextCheckAfterMs: Long? = null,
)

@Serializable
data class SeriesFollow(
    val siteId: SiteId,
    val seriesId: String,
    val title: String,
    val url: String,
    val coverUrl: String = "",
    val createdAt: Long = 0L,
    val lastCheckedAt: Long? = null,
    val seenChapterIds: List<String> = emptyList(),
    val autoDownload: Boolean = false,
    val avgUpdateIntervalMs: Long? = null,
    val nextCheckAfterMs: Long? = null,
)

@Serializable
data class SavedSearch(
    val id: String,
    val name: String,
    val query: String = "",
    val scope: SearchScope = SearchScope.ALL,
    val siteIds: List<SiteId>,
    val mediaKind: MediaKind? = null,
    val sort: FeedSort = FeedSort.NEWEST,
    val language: ComicLanguage = ComicLanguage.ALL,
    val filters: AdvancedSearchFilters = AdvancedSearchFilters(),
    val createdAt: Long = 0L,
    val lastCheckedAt: Long? = null,
    val baselinedSiteIds: List<SiteId> = if (lastCheckedAt != null && siteIds.size == 1) siteIds else emptyList(),
)

@Serializable
enum class InboxSourceKind {
    TAG_SUBSCRIPTION,
    SAVED_SEARCH,
    SERIES_FOLLOW,
}

@Serializable
data class UpdateInboxItem(
    val id: String,
    val sourceKind: InboxSourceKind,
    val sourceId: String,
    val sourceLabel: String,
    val item: MediaItem,
    val discoveredAt: Long,
    val isRead: Boolean = false,
)

@Serializable
data class SearchHistoryEntry(
    val siteId: SiteId,
    val query: String,
    val scope: SearchScope = SearchScope.ALL,
    val searchedAt: Long,
)
