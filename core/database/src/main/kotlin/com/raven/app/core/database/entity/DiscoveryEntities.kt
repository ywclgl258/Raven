package com.raven.app.core.database.entity

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope

data class TagSubscriptionEntity(
    val siteId: String,
    val slug: String,
    val label: String,
    val url: String,
    val scope: SearchScope,
    val sortOrder: Int,
    val createdAt: Long,
    val lastCheckedAt: Long? = null,
    val avgUpdateIntervalMs: Long? = null,
    val nextCheckAfterMs: Long? = null,
)

data class SavedSearchEntity(
    val id: String,
    val name: String,
    val query: String,
    val scope: SearchScope,
    val siteIds: List<String>,
    val mediaKind: MediaKind?,
    val sort: FeedSort,
    val language: ComicLanguage,
    val filters: AdvancedSearchFilters,
    val createdAt: Long,
    val lastCheckedAt: Long?,
    val baselinedSiteIds: List<String> = emptyList(),
)

data class UpdateInboxEntity(
    val id: String,
    val sourceKind: InboxSourceKind,
    val sourceId: String,
    val sourceLabel: String,
    val siteId: String,
    val mediaId: String,
    val item: MediaItem,
    val discoveredAt: Long,
    val isRead: Boolean,
)

/**
 * Tombstone for inbox entries the user removed. The update inbox row is deleted, but the key stays
 * here so the next subscription sync does not treat the same item as newly discovered again.
 */
data class InboxDismissedEntity(
    val entryKey: String,
    val sourceKind: InboxSourceKind,
    val sourceId: String,
    val itemKey: String,
    val dismissedAt: Long,
)

data class BlockedTermEntity(
    val siteId: String,
    val term: String,
    val createdAt: Long,
)

data class SearchHistoryEntity(
    val siteId: String,
    val query: String,
    val scope: SearchScope,
    val searchedAt: Long,
)

data class SeriesFollowEntity(
    val siteId: String,
    val seriesId: String,
    val title: String,
    val url: String,
    val coverUrl: String = "",
    val createdAt: Long,
    val lastCheckedAt: Long? = null,
    val seenChapterIds: List<String> = emptyList(),
    val autoDownload: Boolean = false,
    val avgUpdateIntervalMs: Long? = null,
    val nextCheckAfterMs: Long? = null,
)
