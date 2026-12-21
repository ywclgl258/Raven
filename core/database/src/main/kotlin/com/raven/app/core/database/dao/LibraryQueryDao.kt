package com.raven.app.core.database.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.raven.app.core.database.Select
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
    @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "url") val url: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "cover_url") val coverUrl: String,
    @ColumnInfo(name = "kind") val kind: DownloadKind,
    @ColumnInfo(name = "status") val status: DownloadStatus,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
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
    @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "pinned_keep") val pinnedKeep: Boolean,
    @ColumnInfo(name = "group_name") val groupName: String,
)

/**
 * Dedicated SQL-optimized queries (privacy-filtered counts/limits, lightweight projections,
 * batch lookups, and schedule updates) kept separate from legacy DAO interfaces to preserve
 * source compatibility with test fakes across feature modules.
 */
@Dao
interface LibraryQueryDao : DownloadRetentionDao {
    override suspend fun hasNewerDownloadsInSeries(
        siteId: String,
        seriesId: String,
        downloadId: String,
        updatedAt: Long,
        createdAt: Long,
        keepCount: Int,
    ): Boolean {
        val args = arrayOf<Any>(siteId, updatedAt, updatedAt, createdAt, createdAt, downloadId, seriesId, keepCount)
        val sql = Select.NewerDownloadsInSeries.sql(args.size)
            ?: return checkDownloadRetention(siteId, seriesId, downloadId, updatedAt, createdAt, keepCount)
        return checkNativeDownloadRetention(SimpleSQLiteQuery(sql, args))
    }

    @RawQuery
    suspend fun checkNativeDownloadRetention(query: SupportSQLiteQuery): Boolean

    @Query(
        """
        SELECT EXISTS (
            SELECT 1 FROM download_items d
            LEFT JOIN reading_progress r ON r.site_id = d.site_id AND r.media_id = d.media_id
            WHERE d.site_id = :siteId AND d.status = 'COMPLETED' AND d.kind IN ('COMIC', 'PHOTO')
                AND (d.updated_at > :updatedAt OR (d.updated_at = :updatedAt AND (
                    d.created_at > :createdAt OR (d.created_at = :createdAt AND d.id > :downloadId)
                )))
                AND COALESCE(
                    CASE WHEN trim(r.series_id, char(9, 10, 11, 12, 13, 32)) <> '' THEN r.series_id END,
                    CASE WHEN d.kind = 'COMIC' AND instr(d.media_id, ':') > 1
                        THEN substr(d.media_id, 1, instr(d.media_id, ':') - 1) END
                ) = :seriesId
            LIMIT 1 OFFSET (:keepCount - 1)
        )
        """,
    )
    suspend fun checkDownloadRetention(
        siteId: String,
        seriesId: String,
        downloadId: String,
        updatedAt: Long,
        createdAt: Long,
        keepCount: Int,
    ): Boolean

    @Query(
        """
        SELECT id, site_id, media_id, url, title, cover_url, kind, status, created_at,
               CASE WHEN status = 'COMPLETED' THEN updated_at ELSE created_at END AS updated_at
        FROM download_items
        ORDER BY status ASC, priority DESC, created_at DESC
        """,
    )
    fun observeDownloadCatalogRows(): Flow<List<DownloadCatalogRow>>

    @Query("SELECT id, pinned_keep, group_name FROM download_items WHERE id IN (:ids)")
    suspend fun getDownloadOrganization(ids: List<String>): List<DownloadOrganizationRow>

    @Query("SELECT * FROM media_tag_cache WHERE site_id = :siteId AND media_id IN (:mediaIds)")
    suspend fun getMediaTagsBySiteAndIds(siteId: String, mediaIds: List<String>): List<MediaTagCacheEntity>

    @Query("DELETE FROM search_history WHERE query = :query AND scope = :scope")
    suspend fun deleteSearchHistoryByQueryAndScope(query: String, scope: SearchScope)

    @Query(
        """
        SELECT * FROM search_history
        WHERE (:revealPrivate OR :noHiddenSites OR site_id NOT IN (:hiddenSites))
        ORDER BY searched_at DESC
        LIMIT :limit
        """,
    )
    fun observeVisibleSearchHistory(
        limit: Int,
        hiddenSites: List<String>,
        noHiddenSites: Boolean,
        revealPrivate: Boolean,
    ): Flow<List<SearchHistoryEntity>>

    @Query(
        HIDDEN_LIBRARY_CTE +
            """
            SELECT w.* FROM watch_progress w
            WHERE (:revealPrivate OR (
                (:noHiddenSites OR w.site_id NOT IN (:hiddenSites))
                AND NOT EXISTS (
                    SELECT 1 FROM hidden_media hm
                    WHERE hm.site_id = w.site_id AND hm.media_id = w.media_id
                )
            ))
            ORDER BY w.updated_at DESC
            LIMIT :limit
            """,
    )
    fun observeVisibleRecentWatchProgress(
        limit: Int,
        hiddenSites: List<String>,
        noHiddenSites: Boolean,
        revealPrivate: Boolean,
    ): Flow<List<WatchProgressEntity>>

    @Query(
        HIDDEN_LIBRARY_CTE +
            """
            SELECT r.* FROM reading_progress r
            WHERE (:revealPrivate OR (
                (:noHiddenSites OR r.site_id NOT IN (:hiddenSites))
                AND NOT EXISTS (
                    SELECT 1 FROM hidden_media hm
                    WHERE hm.site_id = r.site_id
                      AND (
                          hm.media_id = r.media_id
                          OR hm.media_id = COALESCE(NULLIF(r.series_id, ''), CASE
                              WHEN r.kind = 'SERIAL_COMIC' AND instr(r.media_id, ':') > 1
                                  THEN substr(r.media_id, 1, instr(r.media_id, ':') - 1)
                              ELSE r.media_id
                          END)
                      )
                )
            ))
            ORDER BY r.updated_at DESC
            LIMIT :limit
            """,
    )
    fun observeVisibleRecentReadingProgress(
        limit: Int,
        hiddenSites: List<String>,
        noHiddenSites: Boolean,
        revealPrivate: Boolean,
    ): Flow<List<ReadingProgressEntity>>

    @Query(
        HIDDEN_LIBRARY_CTE +
            """
            SELECT COUNT(*) FROM update_inbox u
            WHERE u.is_read = 0
              AND (:revealPrivate OR (
                  (:noHiddenSites OR u.site_id NOT IN (:hiddenSites))
                  AND NOT EXISTS (
                      SELECT 1 FROM hidden_media hm
                      WHERE hm.site_id = u.site_id
                        AND (
                            hm.media_id = u.media_id
                            OR (
                                u.source_kind = 'SERIES_FOLLOW'
                                AND length(u.source_id) > length(u.site_id) + 1
                                AND substr(u.source_id, 1, length(u.site_id) + 1) = u.site_id || ':'
                                AND hm.media_id = substr(u.source_id, length(u.site_id) + 2)
                            )
                        )
                  )
              ))
            """,
    )
    fun observeVisibleUnreadInboxCount(
        hiddenSites: List<String>,
        noHiddenSites: Boolean,
        revealPrivate: Boolean,
    ): Flow<Int>

    @Query(
        HIDDEN_LIBRARY_CTE +
            """
            SELECT COUNT(*) FROM update_inbox u
            WHERE u.is_read = 0
              AND u.source_kind = :sourceKind
              AND (:revealPrivate OR (
                  (:noHiddenSites OR u.site_id NOT IN (:hiddenSites))
                  AND NOT EXISTS (
                      SELECT 1 FROM hidden_media hm
                      WHERE hm.site_id = u.site_id
                        AND (
                            hm.media_id = u.media_id
                            OR (
                                u.source_kind = 'SERIES_FOLLOW'
                                AND length(u.source_id) > length(u.site_id) + 1
                                AND substr(u.source_id, 1, length(u.site_id) + 1) = u.site_id || ':'
                                AND hm.media_id = substr(u.source_id, length(u.site_id) + 2)
                            )
                        )
                  )
              ))
            """,
    )
    fun observeVisibleUnreadInboxCountBySourceKind(
        sourceKind: InboxSourceKind,
        hiddenSites: List<String>,
        noHiddenSites: Boolean,
        revealPrivate: Boolean,
    ): Flow<Int>

    @Query(
        """
        UPDATE tag_subscriptions
        SET last_checked_at = :lastCheckedAt,
            avg_update_interval_ms = :avgUpdateIntervalMs,
            next_check_after_ms = :nextCheckAfterMs
        WHERE site_id = :siteId AND slug = :slug AND scope = :scope
        """,
    )
    suspend fun updateTagSubscriptionSchedule(
        siteId: String,
        slug: String,
        scope: SearchScope,
        lastCheckedAt: Long?,
        avgUpdateIntervalMs: Long?,
        nextCheckAfterMs: Long?,
    )
}
