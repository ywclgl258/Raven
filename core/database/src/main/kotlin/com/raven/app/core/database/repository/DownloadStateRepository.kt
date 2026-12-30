package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.GalleryPriorityRow
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.dao.DownloadItemDao
import com.raven.app.core.database.dao.DownloadOrganizationRow
import com.raven.app.core.database.dao.LibraryQueryDao
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.rustRunner
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.database.writeBatch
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
    private val downloadItemDao: DownloadItemDao? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    internal val privateLibrary: PrivateLibraryAccess? = null,
    private val libraryQueryDao: LibraryQueryDao? = null,
    private val transactionRunner: DatabaseTransactionRunner? = null,
) {
    fun observeAll(): Flow<List<DownloadItem>> =
        transactionRunner.read(Select.Downloads, native = { observeDownloads(it) }) {
            checkNotNull(downloadItemDao).observeAll()
        }.map { rows -> rows.map { it.toDomain() } }

    private suspend fun galleryRows(excluded: Set<String> = emptySet()) =
        transactionRunner.read(Select.GalleryDownloads, native = { downloads(it) }) {
            checkNotNull(downloadItemDao).getAll().filter { it.kind.isGallery }
        }.filterNot { it.id in excluded }

    suspend fun galleryTasks(): List<DownloadItem> = galleryRows().map { it.toDomain() }

    suspend fun galleryQueueSnapshot(excluded: Set<String> = emptySet()): GalleryQueueSnapshot {
        // On older Android SQLite builds a single statement accepts at most 999 parameters.
        if (excluded.size > 999) return galleryRows(excluded).gallerySnapshot()
        return transactionRunner.read(Select.GalleryQueue, *excluded.toTypedArray(), native = { query ->
            val rows = galleryQueue(query)
            GalleryQueueSnapshot(
                runnableCount = rows.firstOrNull()?.runnableCount ?: 0,
                notification = rows.firstOrNull { it.primary }?.item,
                candidate = rows.firstOrNull { it.next }?.item,
                waiting = rows.mapNotNull { it.item.takeIf { item -> item.status == DownloadStatus.RETRY_WAIT } },
            )
        }) { galleryRows(excluded).gallerySnapshot() }
    }

    suspend fun moveGalleryPriority(id: String, delta: Int): Boolean {
        if (delta == 0) return false
        suspend fun move(): Boolean {
            val ordered: List<GalleryPriorityRow>? = transactionRunner.read(
                Select.GalleryPriorityOrder, native = { galleryPriorityOrder(it) },
            ) { null }
            val changes = ordered?.nativePriorityChanges(id, delta) ?: galleryRows().galleryPriorities(id, delta)
            if (changes.isEmpty()) return false
            updatePriorities(changes)
            return true
        }
        // Read and publish the new order on the same Room connection so a
        // concurrent worker cannot complete a task between ranking and updating it.
        return transactionRunner?.invoke { move() } ?: move()
    }

    fun observeByStatus(status: DownloadStatus): Flow<List<DownloadItem>> =
        transactionRunner.read(Select.DownloadsByStatus, status.name, native = { observeDownloads(it) }) {
            checkNotNull(downloadItemDao).observeByStatus(status)
        }.map { rows -> rows.map { it.toDomain() } }

    fun observeByStatuses(statuses: Collection<DownloadStatus>): Flow<List<DownloadItem>> {
        val list = statuses.distinct()
        if (list.isEmpty()) return flowOf(emptyList())
        return transactionRunner.read(Select.DownloadsByStatuses, *list.map { it.name }.toTypedArray(), native = { observeDownloads(it) }) {
            checkNotNull(downloadItemDao).observeByStatuses(list)
        }.map { rows -> rows.map { it.toDomain() } }
    }

    fun observeBySite(siteId: SiteId): Flow<List<DownloadItem>> =
        transactionRunner.read(Select.DownloadsBySite, siteId.value, native = { observeDownloads(it) }) {
            checkNotNull(downloadItemDao).observeBySite(siteId.value)
        }.map { rows -> rows.map { it.toDomain() } }

    fun observeById(id: String): Flow<DownloadItem?> =
        transactionRunner.read(Select.Download, id, native = { observeDownload(it) }) {
            checkNotNull(downloadItemDao).observeById(id)
        }.map { it?.toDomain() }

    fun observeByMedia(siteId: SiteId, mediaId: String): Flow<List<DownloadItem>> =
        transactionRunner.read(Select.DownloadsByMedia, siteId.value, mediaId, native = { observeDownloads(it) }) {
            checkNotNull(downloadItemDao).observeByMedia(siteId.value, mediaId)
        }.map { rows -> rows.map { it.toDomain() } }

    fun observeCompletedCount(): Flow<Int> =
        transactionRunner.read(Select.CompletedCount, native = { completedCount(it) }) {
            checkNotNull(downloadItemDao).observeCompletedCount()
        }

    suspend fun getById(id: String): DownloadItem? =
        transactionRunner.read(Select.Download, id, native = { download(it) }) {
            checkNotNull(downloadItemDao).getById(id)
        }?.toDomain()

    val supportsFileExecutor: Boolean get() = transactionRunner is RustConnectionTransactionRunner

    /** Publish a verified native step through the same invalidation bus as other downloads. */
    suspend fun saveFileStep(job: Long, now: Long): Boolean {
        val runner = transactionRunner as RustConnectionTransactionRunner
        return runner { runner.connection.saveFileStep(job, now) }
    }

    /** Commit a queue transition only if the inspected row is still current. No disk I/O inside SQLite. */
    suspend fun transitionFile(
        item: DownloadItem,
        location: StorageLocation? = null,
        status: DownloadStatus? = null,
        message: String? = null,
    ): Boolean {
        require(status == null || status == DownloadStatus.QUEUED ||
            status == DownloadStatus.PAUSED || status == DownloadStatus.FAILED)
        require(status != null || location != null)
        val now = clock()
        val written = transactionRunner.write(
            Change.TransitionFile, item.id, item.kind.name, item.createdAt, item.storageLocation.name,
            item.status.name, item.retryAtEpochMs, location?.name, status?.name, message, now,
        )
        if (written != null) return written == 1
        return checkNotNull(downloadItemDao).withFileRun(item, compareSnapshot = true) {
            if (location != null && location != item.storageLocation) updateLocalPath(item.id, location, null)
            if (status != null) updateStatus(item.id, status, errorMessage = message)
            true
        }
    }

    /** The compatibility path must commit a verified prefix against the same running task. */
    suspend fun saveFileCheckpoint(
        item: DownloadItem,
        location: StorageLocation,
        write: suspend DownloadStateRepository.() -> Boolean,
    ): Boolean {
        val running = item.copy(status = DownloadStatus.DOWNLOADING, storageLocation = location, retryAtEpochMs = null)
        return checkNotNull(downloadItemDao).withFileRun(running, compareSnapshot = true) { write() }
    }

    /** A transport error may arrive after a new task replaced one with the same ID. */
    suspend fun updateFileRun(
        item: DownloadItem,
        status: DownloadStatus,
        category: DownloadErrorCategory? = null,
        message: String? = null,
        retryAt: Long? = null,
    ): Boolean {
        if (!supportsFileExecutor) {
            return checkNotNull(downloadItemDao).withFileRun(item, compareSnapshot = false) {
                updateStatus(item.id, status, category, message, retryAt)
                true
            }
        }
        return transactionRunner.write(
            Change.UpdateFileRun, item.id, status.name, category?.name, message, retryAt, clock(), item.kind.name, item.createdAt,
        ) == 1
    }

    suspend fun getByMedia(siteId: SiteId, mediaId: String): List<DownloadItem> =
        transactionRunner.read(Select.DownloadsByMedia, siteId.value, mediaId, native = { downloads(it) }) {
            checkNotNull(downloadItemDao).getByMedia(siteId.value, mediaId)
        }.map { it.toDomain() }

    suspend fun upsert(item: DownloadItem, replaceGroup: Boolean = false): DownloadItem {
        require(item.id.isNotBlank()) { "DownloadItem.id must not be blank" }
        val now = clock()
        val stamped = item.copy(
            createdAt = item.createdAt.takeIf { it > 0L } ?: now,
            updatedAt = item.updatedAt.takeIf { it > 0L } ?: now,
        )
        val entity = stamped.toEntity()
        val organization = transactionRunner.rustRunner?.let { runner ->
            runner {
                val change = if (replaceGroup) Change.RegroupDownload else Change.ProjectDownload
                checkNotNull(runner.write(change, *entity.arguments()))
                runner.read(Select.DownloadOrganization, item.id, native = { organization(it) }) {
                    checkNotNull(checkNotNull(downloadItemDao).getById(item.id)).organization()
                }
            }
        } ?: checkNotNull(downloadItemDao).upsertProjection(entity, replaceGroup).organization()
        return if (organization.groupName == stamped.groupName && organization.pinnedKeep == stamped.pinnedKeep) stamped
        else stamped.copy(groupName = organization.groupName, pinnedKeep = organization.pinnedKeep)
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
        // Duplicate IDs in one snapshot all use the same pre-batch organization.
        // Keep the final input for each ID, including both fields on a brand new row.
        val written = transactionRunner.rustRunner?.writeBatch(
            Change.ProjectDownload, entities.associateBy { it.id }.values.map { it.arguments() },
        )
        if (written == null) checkNotNull(downloadItemDao).upsertProjections(entities, libraryQueryDao)
    }

    /** Read the current task and merge verified import data in the same write transaction. */
    suspend fun mergeImport(id: String, merge: (DownloadItem?) -> DownloadItem) {
        transactionRunner.rustRunner?.let { runner ->
            return runner {
                val merged = merge(getById(id))
                require(merged.id == id)
                val entity = merged.toEntity()
                checkNotNull(runner.write(Change.MergeDownload, *entity.arguments()))
            }
        }
        checkNotNull(downloadItemDao).mergeProjection(id) { current ->
            val merged = merge(current?.toDomain())
            require(merged.id == id)
            merged.toEntity()
        }
    }

    suspend fun setPinnedKeep(id: String, pinnedKeep: Boolean) {
        transactionRunner.write(Change.PinDownload, id, pinnedKeep) ?: checkNotNull(downloadItemDao).setPinnedKeep(id, pinnedKeep)
    }

    suspend fun updateStatus(
        id: String,
        status: DownloadStatus,
        errorCategory: DownloadErrorCategory? = null,
        errorMessage: String? = null,
        retryAtEpochMs: Long? = null,
    ) {
        val now = clock()
        val written = transactionRunner.write(
            Change.DownloadStatus, id, status.name, errorCategory?.name, errorMessage, retryAtEpochMs, now,
        )
        if (written == null) checkNotNull(downloadItemDao).updateStatus(
            id = id,
            status = status,
            errorCategory = errorCategory,
            errorMessage = errorMessage,
            retryAtEpochMs = retryAtEpochMs,
            updatedAt = now,
        )
    }

    /** Publish a verified offline folder and its final counters together. A pause or deletion wins. */
    suspend fun completeFile(
        id: String,
        storage: StorageLocation,
        path: String,
        units: Int,
        bytes: Long,
        totalBytes: Long?,
    ): Boolean {
        require(path.isNotBlank() && units > 0 && bytes >= 0 && (totalBytes == null || totalBytes >= 0))
        val now = clock()
        val changed = transactionRunner.write(Change.CompleteFile, id, storage.name, path, units, bytes, totalBytes, now)
        return if (changed != null) changed == 1
        else checkNotNull(downloadItemDao).completeFile(id, storage, path, units, bytes, totalBytes, now)
    }

    suspend fun updateProgress(
        id: String,
        progressFraction: Float,
        completedUnits: Int,
        totalUnits: Int,
        downloadedBytes: Long,
        totalBytes: Long?,
    ) {
        val now = clock()
        val written = transactionRunner.write(
            Change.DownloadProgress, id, progressFraction, completedUnits, totalUnits, downloadedBytes, totalBytes, now,
        )
        if (written == null) checkNotNull(downloadItemDao).updateProgress(
            id = id,
            progressFraction = progressFraction.coerceIn(0f, 1f),
            completedUnits = completedUnits.coerceAtLeast(0),
            totalUnits = totalUnits.coerceAtLeast(0),
            downloadedBytes = downloadedBytes.coerceAtLeast(0L),
            totalBytes = totalBytes?.coerceAtLeast(0L),
            updatedAt = now,
        )
    }

    suspend fun updatePriority(id: String, priority: Int) {
        val now = clock()
        transactionRunner.write(Change.DownloadPriority, id, priority, now)
            ?: checkNotNull(downloadItemDao).updatePriority(id = id, priority = priority, updatedAt = now)
    }

    suspend fun updatePriorities(priorities: Map<String, Int>) {
        if (priorities.isEmpty()) return
        val now = clock()
        transactionRunner.rustRunner?.writeBatch(
            Change.DownloadPriorities, priorities.map { (id, priority) -> arrayOf<Any?>(id, priority, now) },
        ) ?: checkNotNull(downloadItemDao).updatePriorities(priorities, now)
    }

    suspend fun updateGroupName(id: String, groupName: String) {
        val now = clock()
        val name = groupName.trim()
        transactionRunner.write(Change.DownloadGroup, id, name, now)
            ?: checkNotNull(downloadItemDao).updateGroupName(id = id, groupName = name, updatedAt = now)
    }

    suspend fun updateGroupNames(ids: Collection<String>, groupName: String) {
        if (ids.isEmpty()) return
        val now = clock()
        val name = groupName.trim()
        transactionRunner.rustRunner?.writeBatch(Change.DownloadGroups, ids.distinct().map { arrayOf<Any?>(it, name, now) })
            ?: checkNotNull(downloadItemDao).updateGroupNames(ids = ids, groupName = name, updatedAt = now)
    }

    suspend fun updateLocalPath(
        id: String,
        storageLocation: StorageLocation,
        localPath: String?,
    ) {
        val now = clock()
        val written = transactionRunner.write(Change.DownloadPath, id, storageLocation.name, localPath, now)
        if (written == null) checkNotNull(downloadItemDao).updateLocalPath(
            id = id,
            storageLocation = storageLocation,
            localPath = localPath,
            updatedAt = now,
        )
    }

    suspend fun delete(id: String) {
        transactionRunner.write(Change.DeleteDownload, id)
            ?: checkNotNull(downloadItemDao).deleteById(id)
    }

    suspend fun deleteByMedia(siteId: SiteId, mediaId: String) {
        transactionRunner.write(Change.DeleteDownloadMedia, siteId.value, mediaId)
            ?: checkNotNull(downloadItemDao).deleteByMedia(siteId.value, mediaId)
    }

    suspend fun deleteByStatus(status: DownloadStatus) {
        transactionRunner.write(Change.DeleteDownloadStatus, status.name)
            ?: checkNotNull(downloadItemDao).deleteByStatus(status)
    }
}

private fun DownloadItemEntity.organization() = DownloadOrganizationRow(id, pinnedKeep, groupName)

private fun DownloadItemEntity.arguments(): Array<Any?> = arrayOf(
    id, siteId, mediaId, url, title, coverUrl, kind.name, status.name, quality, groupName,
    progressFraction, completedUnits, totalUnits, downloadedBytes, totalBytes,
    RavenTypeConverters().fromIntList(selectedPages), errorCategory?.name, errorMessage,
    retryAtEpochMs, priority, storageLocation.name, localPath, createdAt, updatedAt,
    pinnedKeep, isSiteDownload, tagsJson,
)
