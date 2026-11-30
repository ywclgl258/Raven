package com.raven.app.core.database.repository

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.database.dao.DownloadItemDao
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Reactive projection store for unified video (Media3) and gallery/comic downloads.
 */
class DownloadStateRepository(
    private val downloadItemDao: DownloadItemDao,
    private val clock: () -> Long = System::currentTimeMillis,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val libraryQueryDao: LibraryQueryDao? = null,
) {
    fun observeAll(): Flow<List<DownloadItem>> =
        downloadItemDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    fun observeVisibleAll(includeUnlocked: Boolean = true): Flow<List<DownloadItem>> =
        observeAll().filterDownloadVisibility(includeUnlocked)

    fun observeByStatus(status: DownloadStatus): Flow<List<DownloadItem>> =
        downloadItemDao.observeByStatus(status).map { rows -> rows.map { it.toDomain() } }

    fun observeVisibleByStatus(status: DownloadStatus, includeUnlocked: Boolean = true): Flow<List<DownloadItem>> =
        observeByStatus(status).filterDownloadVisibility(includeUnlocked)

    fun observeByStatuses(statuses: Collection<DownloadStatus>): Flow<List<DownloadItem>> {
        val list = statuses.distinct()
        if (list.isEmpty()) return flowOf(emptyList())
        return downloadItemDao.observeByStatuses(list).map { rows -> rows.map { it.toDomain() } }
    }

    fun observeVisibleByStatuses(
        statuses: Collection<DownloadStatus>,
        includeUnlocked: Boolean = true,
    ): Flow<List<DownloadItem>> = observeByStatuses(statuses).filterDownloadVisibility(includeUnlocked)

    fun observeBySite(siteId: SiteId): Flow<List<DownloadItem>> =
        downloadItemDao.observeBySite(siteId.value).map { rows -> rows.map { it.toDomain() } }

    fun observeVisibleBySite(siteId: SiteId, includeUnlocked: Boolean = true): Flow<List<DownloadItem>> =
        observeBySite(siteId).filterDownloadVisibility(includeUnlocked)

    fun observeById(id: String): Flow<DownloadItem?> =
        downloadItemDao.observeById(id).map { it?.toDomain() }

    fun observeVisibleById(id: String, includeUnlocked: Boolean = true): Flow<DownloadItem?> =
        observeById(id).withLibraryVisibility(privateLibrary, includeUnlocked) { item, policy ->
            item?.takeIf { policy.allowsDownload(it) }
        }

    fun observeByMedia(siteId: SiteId, mediaId: String): Flow<List<DownloadItem>> =
        downloadItemDao.observeByMedia(siteId.value, mediaId).map { rows -> rows.map { it.toDomain() } }

    fun observeVisibleByMedia(
        siteId: SiteId,
        mediaId: String,
        includeUnlocked: Boolean = true,
    ): Flow<List<DownloadItem>> = observeByMedia(siteId, mediaId).filterDownloadVisibility(includeUnlocked)

    fun observeCompletedCount(): Flow<Int> =
        downloadItemDao.observeCompletedCount()

    fun observeVisibleCompletedCount(includeUnlocked: Boolean = true): Flow<Int> =
        if (privateLibrary == null) observeCompletedCount()
        else observeVisibleByStatus(DownloadStatus.COMPLETED, includeUnlocked).map { it.size }

    suspend fun getById(id: String): DownloadItem? =
        downloadItemDao.getById(id)?.toDomain()

    suspend fun getVisibleById(id: String, includeUnlocked: Boolean = true): DownloadItem? {
        val item = getById(id) ?: return null
        val policy = privateLibrary?.current(includeUnlocked)
        return item.takeIf { policy.allowsDownload(it) }
    }

    suspend fun getByMedia(siteId: SiteId, mediaId: String): List<DownloadItem> =
        downloadItemDao.getByMedia(siteId.value, mediaId).map { it.toDomain() }

    suspend fun getVisibleByMedia(
        siteId: SiteId,
        mediaId: String,
        includeUnlocked: Boolean = true,
    ): List<DownloadItem> {
        val policy = privateLibrary?.current(includeUnlocked)
        return getByMedia(siteId, mediaId).filter { policy.allowsDownload(it) }
    }

    private fun Flow<List<DownloadItem>>.filterDownloadVisibility(includeUnlocked: Boolean): Flow<List<DownloadItem>> =
        withLibraryVisibility(privateLibrary, includeUnlocked) { rows, policy ->
            if (policy == null) rows else rows.filter { policy.allowsDownload(it) }
        }

    private fun PrivateLibraryVisibility?.allowsDownload(item: DownloadItem): Boolean {
        if (this == null) return true
        if (!allowsMedia(item.siteId, item.mediaId)) return false
        val colon = item.mediaId.indexOf(':')
        if (colon > 0) {
            val parentSeriesId = item.mediaId.substring(0, colon)
            if (!allowsMedia(item.siteId, parentSeriesId)) return false
        }
        return true
    }

    suspend fun upsert(item: DownloadItem) {
        require(item.id.isNotBlank()) { "DownloadItem.id must not be blank" }
        val now = clock()
        val stamped = item.copy(
            createdAt = item.createdAt.takeIf { it > 0L } ?: now,
            updatedAt = item.updatedAt.takeIf { it > 0L } ?: now,
        )
        downloadItemDao.upsertProjection(stamped.toEntity())
    }

    suspend fun upsertAll(items: List<DownloadItem>) {
        if (items.isEmpty()) return
        val now = clock()
        val entities = items.map { item ->
            require(item.id.isNotBlank()) { "DownloadItem.id must not be blank" }
            item.copy(
                createdAt = item.createdAt.takeIf { it > 0L } ?: now,
                updatedAt = item.updatedAt.takeIf { it > 0L } ?: now,
            ).toEntity()
        }
        if (libraryQueryDao != null) {
            val existingPinned = entities.map { it.id }
                .distinct()
                .chunked(SQLITE_BIND_CHUNK_SIZE)
                .flatMap { chunk -> libraryQueryDao.getDownloadPinnedStates(chunk) }
                .associate { it.id to it.pinnedKeep }
            downloadItemDao.upsertAll(
                entities.map { entity ->
                    val pinnedKeep = existingPinned[entity.id] ?: entity.pinnedKeep
                    entity.copy(pinnedKeep = pinnedKeep)
                },
            )
        } else {
            downloadItemDao.upsertProjections(entities)
        }
    }

    suspend fun setPinnedKeep(id: String, pinnedKeep: Boolean) {
        downloadItemDao.setPinnedKeep(id, pinnedKeep)
    }

    suspend fun updateStatus(
        id: String,
        status: DownloadStatus,
        errorCategory: DownloadErrorCategory? = null,
        errorMessage: String? = null,
        retryAtEpochMs: Long? = null,
    ) {
        downloadItemDao.updateStatus(
            id = id,
            status = status,
            errorCategory = errorCategory,
            errorMessage = errorMessage,
            retryAtEpochMs = retryAtEpochMs,
            updatedAt = clock(),
        )
    }

    suspend fun updateProgress(
        id: String,
        progressFraction: Float,
        completedUnits: Int,
        totalUnits: Int,
        downloadedBytes: Long,
        totalBytes: Long?,
    ) {
        downloadItemDao.updateProgress(
            id = id,
            progressFraction = progressFraction.coerceIn(0f, 1f),
            completedUnits = completedUnits.coerceAtLeast(0),
            totalUnits = totalUnits.coerceAtLeast(0),
            downloadedBytes = downloadedBytes.coerceAtLeast(0L),
            totalBytes = totalBytes?.coerceAtLeast(0L),
            updatedAt = clock(),
        )
    }

    suspend fun updatePriority(id: String, priority: Int) {
        downloadItemDao.updatePriority(id = id, priority = priority, updatedAt = clock())
    }

    suspend fun updatePriorities(priorities: Map<String, Int>) {
        if (priorities.isNotEmpty()) downloadItemDao.updatePriorities(priorities, clock())
    }

    suspend fun updateGroupName(id: String, groupName: String) {
        downloadItemDao.updateGroupName(id = id, groupName = groupName.trim(), updatedAt = clock())
    }

    suspend fun updateGroupNames(ids: Collection<String>, groupName: String) {
        if (ids.isEmpty()) return
        downloadItemDao.updateGroupNames(ids = ids, groupName = groupName.trim(), updatedAt = clock())
    }

    suspend fun updateLocalPath(
        id: String,
        storageLocation: StorageLocation,
        localPath: String?,
    ) {
        downloadItemDao.updateLocalPath(
            id = id,
            storageLocation = storageLocation,
            localPath = localPath,
            updatedAt = clock(),
        )
    }

    suspend fun delete(id: String) {
        downloadItemDao.deleteById(id)
    }

    suspend fun deleteByMedia(siteId: SiteId, mediaId: String) {
        downloadItemDao.deleteByMedia(siteId.value, mediaId)
    }

    suspend fun deleteByStatus(status: DownloadStatus) {
        downloadItemDao.deleteByStatus(status)
    }

    companion object {
        private const val SQLITE_BIND_CHUNK_SIZE: Int = 500
    }
}
