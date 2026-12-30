package com.raven.app.core.database.dao

import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.StorageLocation
import kotlinx.coroutines.flow.Flow

interface DownloadItemDao {
    fun observeAll(): Flow<List<DownloadItemEntity>>

    fun observeByStatus(status: DownloadStatus): Flow<List<DownloadItemEntity>>

    fun observeByStatuses(statuses: List<DownloadStatus>): Flow<List<DownloadItemEntity>>

    fun observeBySite(siteId: String): Flow<List<DownloadItemEntity>>

    fun observeById(id: String): Flow<DownloadItemEntity?>

    fun observeByMedia(siteId: String, mediaId: String): Flow<List<DownloadItemEntity>>

    fun observeCompletedCount(): Flow<Int>

    suspend fun getById(id: String): DownloadItemEntity?

    suspend fun getByMedia(siteId: String, mediaId: String): List<DownloadItemEntity>

    suspend fun getAll(): List<DownloadItemEntity>

    suspend fun autoCleanupCandidates(cutoff: Long, hiddenSites: List<String>, downloadId: String? = null): List<DownloadItemEntity>

    suspend fun upsert(entity: DownloadItemEntity)

    suspend fun upsertAll(entities: List<DownloadItemEntity>)

    // Refreshes keep user-owned fields from the row read in this write transaction.
    suspend fun upsertProjection(entity: DownloadItemEntity, replaceGroup: Boolean = false): DownloadItemEntity {
        val current = getById(entity.id)
        val projected = if (current == null) entity else entity.withOrganization(
            pinnedKeep = current.pinnedKeep,
            groupName = if (replaceGroup) entity.groupName else current.groupName,
        )
        upsert(projected)
        return projected
    }

    suspend fun mergeProjection(id: String, merge: (DownloadItemEntity?) -> DownloadItemEntity) {
        upsert(merge(getById(id)))
    }

    /** Compatibility stores serialize the read and the write, as the native conditional UPDATE does. */
    suspend fun withFileRun(item: DownloadItem, compareSnapshot: Boolean, write: suspend () -> Boolean): Boolean {
        val row = getById(item.id) ?: return false
        if (!row.kind.offlineMedia || row.kind != item.kind || row.createdAt != item.createdAt) return false
        if (compareSnapshot) {
            if (row.status != item.status || row.retryAtEpochMs != item.retryAtEpochMs ||
                row.storageLocation != item.storageLocation
            ) return false
            if (row.status == DownloadStatus.COMPLETED || row.status == DownloadStatus.CANCELLED) return false
        } else if (row.status != DownloadStatus.QUEUED && row.status != DownloadStatus.DOWNLOADING &&
            row.status != DownloadStatus.RETRY_WAIT
        ) return false
        return write()
    }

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

    suspend fun setPinnedKeep(id: String, pinnedKeep: Boolean) {
        val current = getById(id) ?: return
        if (current.pinnedKeep != pinnedKeep) upsert(current.copy(pinnedKeep = pinnedKeep))
    }

    suspend fun updateStatus(
        id: String,
        status: DownloadStatus,
        errorCategory: DownloadErrorCategory?,
        errorMessage: String?,
        retryAtEpochMs: Long?,
        updatedAt: Long,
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

    suspend fun updatePriority(id: String, priority: Int, updatedAt: Long)

    suspend fun updatePriorities(priorities: Map<String, Int>, updatedAt: Long) {
        priorities.forEach { (id, priority) -> updatePriority(id, priority, updatedAt) }
    }

    suspend fun updateGroupName(id: String, groupName: String, updatedAt: Long)

    suspend fun updateGroupNames(ids: Collection<String>, groupName: String, updatedAt: Long) {
        ids.distinct().forEach { id -> updateGroupName(id, groupName, updatedAt) }
    }

    suspend fun updateLocalPath(
        id: String,
        storageLocation: StorageLocation,
        localPath: String?,
        updatedAt: Long,
    )

    suspend fun deleteById(id: String)

    suspend fun deleteByMedia(siteId: String, mediaId: String)

    suspend fun deleteByStatus(status: DownloadStatus)

    suspend fun deleteAll()
}

private fun DownloadItemEntity.withOrganization(pinnedKeep: Boolean, groupName: String): DownloadItemEntity =
    if (this.pinnedKeep == pinnedKeep && this.groupName == groupName) this
    else copy(pinnedKeep = pinnedKeep, groupName = groupName)
