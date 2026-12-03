package com.raven.app.core.database.dao

import androidx.room.Query

/** Looks for the Nth newer download in one series, including pinned chapters. */
fun interface DownloadRetentionDao {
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
    suspend fun hasNewerDownloadsInSeries(
        siteId: String,
        seriesId: String,
        downloadId: String,
        updatedAt: Long,
        createdAt: Long,
        keepCount: Int,
    ): Boolean
}
