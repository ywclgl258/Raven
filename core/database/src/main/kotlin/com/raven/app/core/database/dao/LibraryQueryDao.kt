package com.raven.app.core.database.dao

import com.raven.app.core.database.entity.MediaTagCacheEntity
import com.raven.app.core.database.entity.ReadingProgressEntity
import com.raven.app.core.database.entity.SearchHistoryEntity
import com.raven.app.core.database.entity.WatchProgressEntity
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow

/**
 * Lightweight projection of `download_items` for smart-shelf catalog evaluation, omitting
 * high-frequency progress tick columns (`downloaded_bytes`, `progress_fraction`, `completed_units`).
 */
data class DownloadCatalogRow(
    val id: String,
    val siteId: String,
    val mediaId: String,
    val url: String,
    val title: String,
    val coverUrl: String,
    val kind: DownloadKind,
    val status: DownloadStatus,
    val createdAt: Long,
    val updatedAt: Long,
) {
    fun toCatalogDownloadItem(): DownloadItem = DownloadItem(
        id = id,
        siteId = SiteId(siteId),
        mediaId = mediaId,
        url = url,
        title = title,
        coverUrl = coverUrl,
        kind = kind,
        status = status,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )
}

data class DownloadOrganizationRow(
    val id: String,
    val pinnedKeep: Boolean,
    val groupName: String,
)

/**
 * Dedicated SQL-optimized queries (privacy-filtered counts/limits, lightweight projections,
 * batch lookups, and schedule updates) kept separate from legacy DAO interfaces to preserve
 * source compatibility with test fakes across feature modules.
 */
interface LibraryQueryDao : DownloadRetentionDao {
    suspend fun checkDownloadRetention(
        siteId: String,
        seriesId: String,
        downloadId: String,
        updatedAt: Long,
        createdAt: Long,
        keepCount: Int,
    ): Boolean

    fun observeDownloadCatalogRows(): Flow<List<DownloadCatalogRow>>

    suspend fun getDownloadOrganization(ids: List<String>): List<DownloadOrganizationRow>

    suspend fun getMediaTagsBySiteAndIds(siteId: String, mediaIds: List<String>): List<MediaTagCacheEntity>

    suspend fun deleteSearchHistoryByQueryAndScope(query: String, scope: SearchScope)

    fun observeVisibleSearchHistory(
        limit: Int,
        hiddenSites: List<String>,
        noHiddenSites: Boolean,
        revealPrivate: Boolean,
    ): Flow<List<SearchHistoryEntity>>

    fun observeVisibleRecentWatchProgress(
        limit: Int,
        hiddenSites: List<String>,
        noHiddenSites: Boolean,
        revealPrivate: Boolean,
    ): Flow<List<WatchProgressEntity>>

    fun observeVisibleRecentReadingProgress(
        limit: Int,
        hiddenSites: List<String>,
        noHiddenSites: Boolean,
        revealPrivate: Boolean,
    ): Flow<List<ReadingProgressEntity>>

    fun observeVisibleUnreadInboxCount(
        hiddenSites: List<String>,
        noHiddenSites: Boolean,
        revealPrivate: Boolean,
    ): Flow<Int>

    fun observeVisibleUnreadInboxCountBySourceKind(
        sourceKind: InboxSourceKind,
        hiddenSites: List<String>,
        noHiddenSites: Boolean,
        revealPrivate: Boolean,
    ): Flow<Int>

    suspend fun updateTagSubscriptionSchedule(
        siteId: String,
        slug: String,
        scope: SearchScope,
        lastCheckedAt: Long?,
        avgUpdateIntervalMs: Long?,
        nextCheckAfterMs: Long?,
    )
}
