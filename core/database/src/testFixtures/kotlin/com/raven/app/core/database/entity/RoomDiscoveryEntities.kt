package com.raven.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope

@Entity(
    tableName = "tag_subscriptions",
    primaryKeys = ["site_id", "slug", "scope"],
    indices = [
        Index(value = ["site_id", "sort_order"], orders = [Index.Order.ASC, Index.Order.ASC]),
    ],
)
data class RoomTagSubscriptionEntity(
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "slug") val slug: String,
    @ColumnInfo(name = "label") val label: String,
    @ColumnInfo(name = "url") val url: String,
    @ColumnInfo(name = "scope") val scope: SearchScope,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "last_checked_at") val lastCheckedAt: Long?,
    @ColumnInfo(name = "avg_update_interval_ms") val avgUpdateIntervalMs: Long?,
    @ColumnInfo(name = "next_check_after_ms") val nextCheckAfterMs: Long?,
) {
    fun toRecord() = TagSubscriptionEntity(
        siteId = siteId,
        slug = slug,
        label = label,
        url = url,
        scope = scope,
        sortOrder = sortOrder,
        createdAt = createdAt,
        lastCheckedAt = lastCheckedAt,
        avgUpdateIntervalMs = avgUpdateIntervalMs,
        nextCheckAfterMs = nextCheckAfterMs,
    )
}

internal fun TagSubscriptionEntity.toRoomRow() = RoomTagSubscriptionEntity(
    siteId = siteId,
    slug = slug,
    label = label,
    url = url,
    scope = scope,
    sortOrder = sortOrder,
    createdAt = createdAt,
    lastCheckedAt = lastCheckedAt,
    avgUpdateIntervalMs = avgUpdateIntervalMs,
    nextCheckAfterMs = nextCheckAfterMs,
)

@Entity(
    tableName = "saved_searches",
    indices = [
        Index(value = ["created_at"], orders = [Index.Order.DESC]),
    ],
)
data class RoomSavedSearchEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "query") val query: String,
    @ColumnInfo(name = "scope") val scope: SearchScope,
    @ColumnInfo(name = "site_ids") val siteIds: List<String>,
    @ColumnInfo(name = "media_kind") val mediaKind: MediaKind?,
    @ColumnInfo(name = "sort") val sort: FeedSort,
    @ColumnInfo(name = "language") val language: ComicLanguage,
    @ColumnInfo(name = "filters") val filters: AdvancedSearchFilters,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "last_checked_at") val lastCheckedAt: Long?,
    @ColumnInfo(name = "baseline_site_ids", defaultValue = "'[]'") val baselinedSiteIds: List<String>,
) {
    fun toRecord() = SavedSearchEntity(
        id = id,
        name = name,
        query = query,
        scope = scope,
        siteIds = siteIds,
        mediaKind = mediaKind,
        sort = sort,
        language = language,
        filters = filters,
        createdAt = createdAt,
        lastCheckedAt = lastCheckedAt,
        baselinedSiteIds = baselinedSiteIds,
    )
}

internal fun SavedSearchEntity.toRoomRow() = RoomSavedSearchEntity(
    id = id,
    name = name,
    query = query,
    scope = scope,
    siteIds = siteIds,
    mediaKind = mediaKind,
    sort = sort,
    language = language,
    filters = filters,
    createdAt = createdAt,
    lastCheckedAt = lastCheckedAt,
    baselinedSiteIds = baselinedSiteIds,
)

@Entity(
    tableName = "update_inbox",
    indices = [
        Index(value = ["is_read", "discovered_at"], orders = [Index.Order.ASC, Index.Order.DESC]),
        Index(value = ["source_kind", "source_id"]),
        Index(value = ["site_id", "discovered_at"], orders = [Index.Order.ASC, Index.Order.DESC]),
    ],
)
data class RoomUpdateInboxEntity(
    @PrimaryKey @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "source_kind") val sourceKind: InboxSourceKind,
    @ColumnInfo(name = "source_id") val sourceId: String,
    @ColumnInfo(name = "source_label") val sourceLabel: String,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "item_json") val item: MediaItem,
    @ColumnInfo(name = "discovered_at") val discoveredAt: Long,
    @ColumnInfo(name = "is_read") val isRead: Boolean,
) {
    fun toRecord() = UpdateInboxEntity(
        id = id,
        sourceKind = sourceKind,
        sourceId = sourceId,
        sourceLabel = sourceLabel,
        siteId = siteId,
        mediaId = mediaId,
        item = item,
        discoveredAt = discoveredAt,
        isRead = isRead,
    )
}

internal fun UpdateInboxEntity.toRoomRow() = RoomUpdateInboxEntity(
    id = id,
    sourceKind = sourceKind,
    sourceId = sourceId,
    sourceLabel = sourceLabel,
    siteId = siteId,
    mediaId = mediaId,
    item = item,
    discoveredAt = discoveredAt,
    isRead = isRead,
)

@Entity(
    tableName = "inbox_dismissed",
    indices = [Index(value = ["source_kind", "source_id"])],
)
data class RoomInboxDismissedEntity(
    @PrimaryKey @ColumnInfo(name = "entry_key") val entryKey: String,
    @ColumnInfo(name = "source_kind") val sourceKind: InboxSourceKind,
    @ColumnInfo(name = "source_id") val sourceId: String,
    @ColumnInfo(name = "item_key") val itemKey: String,
    @ColumnInfo(name = "dismissed_at") val dismissedAt: Long,
) {
    fun toRecord() = InboxDismissedEntity(
        entryKey = entryKey,
        sourceKind = sourceKind,
        sourceId = sourceId,
        itemKey = itemKey,
        dismissedAt = dismissedAt,
    )
}

internal fun InboxDismissedEntity.toRoomRow() = RoomInboxDismissedEntity(
    entryKey = entryKey,
    sourceKind = sourceKind,
    sourceId = sourceId,
    itemKey = itemKey,
    dismissedAt = dismissedAt,
)

@Entity(
    tableName = "blocked_terms",
    primaryKeys = ["site_id", "term"],
    indices = [
        Index(value = ["site_id"]),
    ],
)
data class RoomBlockedTermEntity(
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "term") val term: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
) {
    fun toRecord() = BlockedTermEntity(
        siteId = siteId,
        term = term,
        createdAt = createdAt,
    )
}

internal fun BlockedTermEntity.toRoomRow() = RoomBlockedTermEntity(
    siteId = siteId,
    term = term,
    createdAt = createdAt,
)

@Entity(
    tableName = "search_history",
    primaryKeys = ["site_id", "query", "scope"],
    indices = [
        Index(value = ["site_id", "searched_at"], orders = [Index.Order.ASC, Index.Order.DESC]),
    ],
)
data class RoomSearchHistoryEntity(
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "query") val query: String,
    @ColumnInfo(name = "scope") val scope: SearchScope,
    @ColumnInfo(name = "searched_at") val searchedAt: Long,
) {
    fun toRecord() = SearchHistoryEntity(
        siteId = siteId,
        query = query,
        scope = scope,
        searchedAt = searchedAt,
    )
}

internal fun SearchHistoryEntity.toRoomRow() = RoomSearchHistoryEntity(
    siteId = siteId,
    query = query,
    scope = scope,
    searchedAt = searchedAt,
)

@Entity(
    tableName = "series_follows",
    primaryKeys = ["site_id", "series_id"],
    indices = [
        Index(value = ["site_id"]),
    ],
)
data class RoomSeriesFollowEntity(
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "series_id") val seriesId: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "url") val url: String,
    @ColumnInfo(name = "cover_url") val coverUrl: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "last_checked_at") val lastCheckedAt: Long?,
    @ColumnInfo(name = "seen_chapter_ids") val seenChapterIds: List<String>,
    @ColumnInfo(name = "auto_download", defaultValue = "0") val autoDownload: Boolean,
    @ColumnInfo(name = "avg_update_interval_ms") val avgUpdateIntervalMs: Long?,
    @ColumnInfo(name = "next_check_after_ms") val nextCheckAfterMs: Long?,
) {
    fun toRecord() = SeriesFollowEntity(
        siteId = siteId,
        seriesId = seriesId,
        title = title,
        url = url,
        coverUrl = coverUrl,
        createdAt = createdAt,
        lastCheckedAt = lastCheckedAt,
        seenChapterIds = seenChapterIds,
        autoDownload = autoDownload,
        avgUpdateIntervalMs = avgUpdateIntervalMs,
        nextCheckAfterMs = nextCheckAfterMs,
    )
}

internal fun SeriesFollowEntity.toRoomRow() = RoomSeriesFollowEntity(
    siteId = siteId,
    seriesId = seriesId,
    title = title,
    url = url,
    coverUrl = coverUrl,
    createdAt = createdAt,
    lastCheckedAt = lastCheckedAt,
    seenChapterIds = seenChapterIds,
    autoDownload = autoDownload,
    avgUpdateIntervalMs = avgUpdateIntervalMs,
    nextCheckAfterMs = nextCheckAfterMs,
)
