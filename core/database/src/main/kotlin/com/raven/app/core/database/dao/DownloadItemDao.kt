package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.StorageLocation
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadItemDao {
    @Query("SELECT * FROM download_items ORDER BY status ASC, priority DESC, updated_at DESC")
    fun observeAll(): Flow<List<DownloadItemEntity>>

    @Query("SELECT * FROM download_items WHERE status = :status ORDER BY priority DESC, updated_at DESC")
    fun observeByStatus(status: DownloadStatus): Flow<List<DownloadItemEntity>>

    @Query("SELECT * FROM download_items WHERE status IN (:statuses) ORDER BY status ASC, priority DESC, updated_at DESC")
    fun observeByStatuses(statuses: List<DownloadStatus>): Flow<List<DownloadItemEntity>>

    @Query("SELECT * FROM download_items WHERE site_id = :siteId ORDER BY status ASC, priority DESC, updated_at DESC")
    fun observeBySite(siteId: String): Flow<List<DownloadItemEntity>>

    @Query("SELECT * FROM download_items WHERE id = :id")
    fun observeById(id: String): Flow<DownloadItemEntity?>

    @Query("SELECT * FROM download_items WHERE site_id = :siteId AND media_id = :mediaId ORDER BY updated_at DESC")
    fun observeByMedia(siteId: String, mediaId: String): Flow<List<DownloadItemEntity>>

    @Query("SELECT COUNT(*) FROM download_items WHERE status = 'COMPLETED'")
    fun observeCompletedCount(): Flow<Int>

    @Query("SELECT * FROM download_items WHERE id = :id")
    suspend fun getById(id: String): DownloadItemEntity?

    @Query("SELECT * FROM download_items WHERE site_id = :siteId AND media_id = :mediaId ORDER BY updated_at DESC")
    suspend fun getByMedia(siteId: String, mediaId: String): List<DownloadItemEntity>

    @Query("SELECT * FROM download_items ORDER BY status ASC, priority DESC, updated_at DESC")
    suspend fun getAll(): List<DownloadItemEntity>

    @Query(
        """
        WITH download_works AS (
            SELECT d.id, d.site_id, d.media_id,
                COALESCE(
                    (SELECT COALESCE(NULLIF(r.series_id, ''), CASE
                        WHEN r.kind = 'SERIAL_COMIC' AND instr(r.media_id, ':') > 1
                            THEN substr(r.media_id, 1, instr(r.media_id, ':') - 1)
                        ELSE r.media_id END)
                     FROM reading_progress r
                     WHERE r.site_id = d.site_id AND r.media_id = d.media_id
                     LIMIT 1),
                    CASE
                        WHEN d.kind = 'COMIC' AND instr(d.media_id, ':') > 1
                            THEN substr(d.media_id, 1, instr(d.media_id, ':') - 1)
                        ELSE d.media_id
                    END
                ) AS work_id
            FROM download_items d
        )
        SELECT d.* FROM download_items d
        JOIN download_works dw ON dw.id = d.id
        WHERE (:downloadId IS NULL OR d.id = :downloadId)
            AND d.status = 'COMPLETED' AND d.pinned_keep = 0
            AND d.site_id NOT IN (:hiddenSites)
            AND d.updated_at < :cutoff
            AND NOT EXISTS (
                SELECT 1 FROM favorites f
                WHERE f.site_id = d.site_id AND (f.target_id = d.media_id OR f.target_id = dw.work_id)
            )
            AND NOT EXISTS (
                SELECT 1 FROM shelf_items si JOIN shelves s ON s.id = si.shelf_id
                WHERE si.site_id = d.site_id
                    AND (si.media_id = d.media_id OR si.media_id = dw.work_id)
                    AND (s.is_pinned = 1 OR s.is_hidden = 1)
            )
            AND (
                (d.kind = 'VIDEO' AND EXISTS (
                    SELECT 1 FROM watch_progress w WHERE w.site_id = d.site_id AND w.media_id = d.media_id
                        AND w.completed = 1 AND w.updated_at < :cutoff
                )) OR
                (d.kind IN ('COMIC', 'PHOTO') AND EXISTS (
                    SELECT 1 FROM reading_progress r WHERE r.site_id = d.site_id AND r.media_id = d.media_id
                        AND r.completed = 1 AND r.updated_at < :cutoff
                ))
            )
        ORDER BY d.updated_at ASC
        """,
    )
    suspend fun autoCleanupCandidates(cutoff: Long, hiddenSites: List<String>, downloadId: String? = null): List<DownloadItemEntity>

    @Upsert
    suspend fun upsert(entity: DownloadItemEntity)

    @Upsert
    suspend fun upsertAll(entities: List<DownloadItemEntity>)

    // Refreshes keep user-owned fields from the row read in this write transaction.
    @Transaction
    suspend fun upsertProjection(entity: DownloadItemEntity, replaceGroup: Boolean = false): DownloadItemEntity {
        val current = getById(entity.id)
        val projected = if (current == null) entity else entity.withOrganization(
            pinnedKeep = current.pinnedKeep,
            groupName = if (replaceGroup) entity.groupName else current.groupName,
        )
        upsert(projected)
        return projected
    }

    @Transaction
    suspend fun mergeProjection(id: String, merge: (DownloadItemEntity?) -> DownloadItemEntity) {
        upsert(merge(getById(id)))
    }

    @Transaction
    suspend fun completeFile(
        id: String,
        storage: StorageLocation,
        path: String,
        units: Int,
        bytes: Long,
        totalBytes: Long?,
        now: Long,
    ): Boolean {
        val row = getById(id) ?: return false
        if (!row.kind.offlineMedia || row.status != DownloadStatus.DOWNLOADING) return false
        updateProgress(id, 1f, units, units, bytes, totalBytes, now)
        updateLocalPath(id, storage, path, now)
        updateStatus(id, DownloadStatus.COMPLETED, null, null, null, now)
        return true
    }

    @Transaction
    suspend fun upsertProjections(entities: List<DownloadItemEntity>, libraryQueryDao: LibraryQueryDao? = null) {
        if (entities.isEmpty()) return
        val existing = if (libraryQueryDao == null) {
            getAll().associate { it.id to DownloadOrganizationRow(it.id, it.pinnedKeep, it.groupName) }
        } else {
            entities.map { it.id }.distinct().chunked(500)
                .flatMap { ids -> libraryQueryDao.getDownloadOrganization(ids) }
                .associateBy { it.id }
        }
        upsertAll(entities.map { entity ->
            val organized = existing[entity.id] ?: return@map entity
            entity.withOrganization(organized.pinnedKeep, organized.groupName)
        })
    }

    @Transaction
    suspend fun setPinnedKeep(id: String, pinnedKeep: Boolean) {
        val current = getById(id) ?: return
        if (current.pinnedKeep != pinnedKeep) upsert(current.copy(pinnedKeep = pinnedKeep))
    }

    @Query(
        """
        UPDATE download_items
        SET status = :status,
            error_category = :errorCategory,
            error_message = :errorMessage,
            retry_at_epoch_ms = :retryAtEpochMs,
            updated_at = :updatedAt
        WHERE id = :id
        """,
    )
    suspend fun updateStatus(
        id: String,
        status: DownloadStatus,
        errorCategory: DownloadErrorCategory?,
        errorMessage: String?,
        retryAtEpochMs: Long?,
        updatedAt: Long,
    )

    @Query(
        """
        UPDATE download_items
        SET progress_fraction = :progressFraction,
            completed_units = :completedUnits,
            total_units = :totalUnits,
            downloaded_bytes = :downloadedBytes,
            total_bytes = :totalBytes,
            updated_at = :updatedAt
        WHERE id = :id
        """,
    )
    suspend fun updateProgress(
        id: String,
        progressFraction: Float,
        completedUnits: Int,
        totalUnits: Int,
        downloadedBytes: Long,
        totalBytes: Long?,
        updatedAt: Long,
    )

    @Query("UPDATE download_items SET priority = :priority, updated_at = :updatedAt WHERE id = :id")
    suspend fun updatePriority(id: String, priority: Int, updatedAt: Long)

    @Transaction
    suspend fun updatePriorities(priorities: Map<String, Int>, updatedAt: Long) {
        priorities.forEach { (id, priority) -> updatePriority(id, priority, updatedAt) }
    }

    @Query("UPDATE download_items SET group_name = :groupName, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateGroupName(id: String, groupName: String, updatedAt: Long)

    @Transaction
    suspend fun updateGroupNames(ids: Collection<String>, groupName: String, updatedAt: Long) {
        ids.distinct().forEach { id -> updateGroupName(id, groupName, updatedAt) }
    }

    @Query(
        """
        UPDATE download_items
        SET storage_location = :storageLocation,
            local_path = :localPath,
            updated_at = :updatedAt
        WHERE id = :id
        """,
    )
    suspend fun updateLocalPath(
        id: String,
        storageLocation: StorageLocation,
        localPath: String?,
        updatedAt: Long,
    )

    @Query("DELETE FROM download_items WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM download_items WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun deleteByMedia(siteId: String, mediaId: String)

    @Query("DELETE FROM download_items WHERE status = :status")
    suspend fun deleteByStatus(status: DownloadStatus)

    @Query("DELETE FROM download_items")
    suspend fun deleteAll()
}

private fun DownloadItemEntity.withOrganization(pinnedKeep: Boolean, groupName: String): DownloadItemEntity =
    if (this.pinnedKeep == pinnedKeep && this.groupName == groupName) this
    else copy(pinnedKeep = pinnedKeep, groupName = groupName)
