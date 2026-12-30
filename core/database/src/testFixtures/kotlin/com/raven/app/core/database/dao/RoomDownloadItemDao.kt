package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.database.entity.RoomDownloadItemEntity
import com.raven.app.core.database.entity.toRoomRow
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.StorageLocation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
interface RoomDownloadItemDao : DownloadItemDao {
    @Query("SELECT * FROM download_items ORDER BY status ASC, priority DESC, updated_at DESC")
    fun roomObserveAll(): Flow<List<RoomDownloadItemEntity>>

    override fun observeAll(): Flow<List<DownloadItemEntity>> =
        roomObserveAll().map { rows -> rows.map(RoomDownloadItemEntity::toRecord) }

    @Query("SELECT * FROM download_items WHERE status = :status ORDER BY priority DESC, updated_at DESC")
    fun roomObserveByStatus(status: DownloadStatus): Flow<List<RoomDownloadItemEntity>>

    override fun observeByStatus(status: DownloadStatus): Flow<List<DownloadItemEntity>> =
        roomObserveByStatus(status).map { rows -> rows.map(RoomDownloadItemEntity::toRecord) }

    @Query("SELECT * FROM download_items WHERE status IN (:statuses) ORDER BY status ASC, priority DESC, updated_at DESC")
    fun roomObserveByStatuses(statuses: List<DownloadStatus>): Flow<List<RoomDownloadItemEntity>>

    override fun observeByStatuses(statuses: List<DownloadStatus>): Flow<List<DownloadItemEntity>> =
        roomObserveByStatuses(statuses).map { rows -> rows.map(RoomDownloadItemEntity::toRecord) }

    @Query("SELECT * FROM download_items WHERE site_id = :siteId ORDER BY status ASC, priority DESC, updated_at DESC")
    fun roomObserveBySite(siteId: String): Flow<List<RoomDownloadItemEntity>>

    override fun observeBySite(siteId: String): Flow<List<DownloadItemEntity>> =
        roomObserveBySite(siteId).map { rows -> rows.map(RoomDownloadItemEntity::toRecord) }

    @Query("SELECT * FROM download_items WHERE id = :id")
    fun roomObserveById(id: String): Flow<RoomDownloadItemEntity?>

    override fun observeById(id: String): Flow<DownloadItemEntity?> =
        roomObserveById(id).map { it?.toRecord() }

    @Query("SELECT * FROM download_items WHERE site_id = :siteId AND media_id = :mediaId ORDER BY updated_at DESC")
    fun roomObserveByMedia(siteId: String, mediaId: String): Flow<List<RoomDownloadItemEntity>>

    override fun observeByMedia(siteId: String, mediaId: String): Flow<List<DownloadItemEntity>> =
        roomObserveByMedia(siteId, mediaId).map { rows -> rows.map(RoomDownloadItemEntity::toRecord) }

    @Query("SELECT COUNT(*) FROM download_items WHERE status = 'COMPLETED'")
    override fun observeCompletedCount(): Flow<Int>

    @Query("SELECT * FROM download_items WHERE id = :id")
    suspend fun roomGetById(id: String): RoomDownloadItemEntity?

    override suspend fun getById(id: String): DownloadItemEntity? =
        roomGetById(id)?.toRecord()

    @Query("SELECT * FROM download_items WHERE site_id = :siteId AND media_id = :mediaId ORDER BY updated_at DESC")
    suspend fun roomGetByMedia(siteId: String, mediaId: String): List<RoomDownloadItemEntity>

    override suspend fun getByMedia(siteId: String, mediaId: String): List<DownloadItemEntity> =
        roomGetByMedia(siteId, mediaId).map(RoomDownloadItemEntity::toRecord)

    @Query("SELECT * FROM download_items ORDER BY status ASC, priority DESC, updated_at DESC")
    suspend fun roomGetAll(): List<RoomDownloadItemEntity>

    override suspend fun getAll(): List<DownloadItemEntity> =
        roomGetAll().map(RoomDownloadItemEntity::toRecord)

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
    suspend fun roomAutoCleanupCandidates(cutoff: Long, hiddenSites: List<String>, downloadId: String?): List<RoomDownloadItemEntity>

    override suspend fun autoCleanupCandidates(cutoff: Long, hiddenSites: List<String>, downloadId: String?): List<DownloadItemEntity> =
        roomAutoCleanupCandidates(cutoff, hiddenSites, downloadId).map(RoomDownloadItemEntity::toRecord)

    @Upsert
    suspend fun roomUpsert(entity: RoomDownloadItemEntity)

    override suspend fun upsert(entity: DownloadItemEntity) =
        roomUpsert(entity.toRoomRow())

    @Upsert
    suspend fun roomUpsertAll(entities: List<RoomDownloadItemEntity>)

    override suspend fun upsertAll(entities: List<DownloadItemEntity>) =
        roomUpsertAll(entities.map { it.toRoomRow() })

    @Transaction
    override suspend fun upsertProjection(entity: DownloadItemEntity, replaceGroup: Boolean): DownloadItemEntity =
        super<DownloadItemDao>.upsertProjection(entity, replaceGroup)

    @Transaction
    override suspend fun mergeProjection(id: String, merge: (DownloadItemEntity?) -> DownloadItemEntity) =
        super<DownloadItemDao>.mergeProjection(id, merge)

    @Transaction
    override suspend fun withFileRun(item: DownloadItem, compareSnapshot: Boolean, write: suspend () -> Boolean): Boolean =
        super<DownloadItemDao>.withFileRun(item, compareSnapshot, write)

    @Transaction
    override suspend fun completeFile(
        id: String,
        storage: StorageLocation,
        path: String,
        units: Int,
        bytes: Long,
        totalBytes: Long?,
        now: Long,
    ): Boolean =
        super<DownloadItemDao>.completeFile(id, storage, path, units, bytes, totalBytes, now)

    @Transaction
    override suspend fun upsertProjections(entities: List<DownloadItemEntity>, libraryQueryDao: LibraryQueryDao?) =
        super<DownloadItemDao>.upsertProjections(entities, libraryQueryDao)

    @Transaction
    override suspend fun setPinnedKeep(id: String, pinnedKeep: Boolean) =
        super<DownloadItemDao>.setPinnedKeep(id, pinnedKeep)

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
    override suspend fun updateStatus(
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
    override suspend fun updateProgress(
        id: String,
        progressFraction: Float,
        completedUnits: Int,
        totalUnits: Int,
        downloadedBytes: Long,
        totalBytes: Long?,
        updatedAt: Long,
    )

    @Query("UPDATE download_items SET priority = :priority, updated_at = :updatedAt WHERE id = :id")
    override suspend fun updatePriority(id: String, priority: Int, updatedAt: Long)

    @Transaction
    override suspend fun updatePriorities(priorities: Map<String, Int>, updatedAt: Long) =
        super<DownloadItemDao>.updatePriorities(priorities, updatedAt)

    @Query("UPDATE download_items SET group_name = :groupName, updated_at = :updatedAt WHERE id = :id")
    override suspend fun updateGroupName(id: String, groupName: String, updatedAt: Long)

    @Transaction
    override suspend fun updateGroupNames(ids: Collection<String>, groupName: String, updatedAt: Long) =
        super<DownloadItemDao>.updateGroupNames(ids, groupName, updatedAt)

    @Query(
        """
        UPDATE download_items
        SET storage_location = :storageLocation,
            local_path = :localPath,
            updated_at = :updatedAt
        WHERE id = :id
        """,
    )
    override suspend fun updateLocalPath(
        id: String,
        storageLocation: StorageLocation,
        localPath: String?,
        updatedAt: Long,
    )

    @Query("DELETE FROM download_items WHERE id = :id")
    override suspend fun deleteById(id: String)

    @Query("DELETE FROM download_items WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun deleteByMedia(siteId: String, mediaId: String)

    @Query("DELETE FROM download_items WHERE status = :status")
    override suspend fun deleteByStatus(status: DownloadStatus)

    @Query("DELETE FROM download_items")
    override suspend fun deleteAll()
}
