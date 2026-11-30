package com.raven.app.core.database.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PrivateLibraryDao {
    @Query(HIDDEN_LIBRARY_CTE + HIDDEN_LIBRARY_SNAPSHOT)
    fun observeHiddenLibrary(): Flow<List<PrivateLibraryIdentity>>

    @Query(HIDDEN_LIBRARY_CTE + HIDDEN_LIBRARY_SNAPSHOT)
    suspend fun readHiddenLibrary(): List<PrivateLibraryIdentity>
}

data class PrivateLibraryIdentity(
    @ColumnInfo(name = "site_id") val siteId: String?,
    @ColumnInfo(name = "target_id") val targetId: String,
)

private const val HIDDEN_LIBRARY_SNAPSHOT = """
SELECT site_id, media_id AS target_id FROM hidden_media
UNION ALL
SELECT NULL AS site_id, id AS target_id FROM shelves WHERE is_hidden = 1
"""

// A hidden series and its known chapters share a privacy boundary. A hidden chapter may otherwise
// still reveal the work in grouped reading history or through a public favorite of its parent.
internal const val HIDDEN_LIBRARY_CTE = """
WITH hidden_members AS (
    SELECT items.site_id, items.media_id
    FROM shelf_items AS items JOIN shelves ON shelves.id = items.shelf_id
    WHERE shelves.is_hidden = 1
), reading_works AS (
    SELECT site_id, media_id, COALESCE(NULLIF(series_id, ''), CASE
        WHEN kind = 'SERIAL_COMIC' AND instr(media_id, ':') > 1
            THEN substr(media_id, 1, instr(media_id, ':') - 1)
        ELSE media_id END) AS work_id
    FROM reading_progress
), hidden_works AS (
    SELECT site_id, media_id AS work_id FROM hidden_members
    UNION
    SELECT site_id, CASE
        WHEN instr(media_id, ':') > 1 THEN substr(media_id, 1, instr(media_id, ':') - 1)
        ELSE media_id
    END AS work_id
    FROM hidden_members
    UNION
    SELECT reading_works.site_id, reading_works.work_id
    FROM reading_works JOIN hidden_members
        ON hidden_members.site_id = reading_works.site_id AND hidden_members.media_id = reading_works.media_id
), hidden_media AS (
    SELECT site_id, work_id AS media_id FROM hidden_works
    UNION
    SELECT reading_works.site_id, reading_works.media_id
    FROM reading_works JOIN hidden_works
        ON hidden_works.site_id = reading_works.site_id AND hidden_works.work_id = reading_works.work_id
)
"""
