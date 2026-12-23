package com.raven.app.core.media.download.file

import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.database.dao.DownloadItemDao
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileDownloadRecoveryContractTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun restart_claims_once() = runBlocking {
        val dao = FakeDao()
        val repo = DownloadStateRepository(dao)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val allowed = AtomicBoolean(false)
        val fetchCount = AtomicInteger(0)
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val source = object : FileDownloadSource {
            override fun supports(kind: DownloadKind): Boolean = kind == DownloadKind.AUDIO
            override suspend fun fetch(siteId: SiteId, unit: FileUnit, target: java.io.File): Boolean {
                fetchCount.incrementAndGet()
                started.complete(Unit)
                gate.await()
                target.writeText("audio")
                return true
            }
        }
        val engine = FileDownloadEngine(
            storage = storage(),
            repository = repo,
            scope = scope,
            sources = listOf(source),
            dispatchers = DefaultAppDispatchers(),
            networkAllowed = allowed::get,
        )
        try {
            val item = engine.enqueue(
                FileDownloadSpec(
                    siteId = SiteId.of("asmr100"),
                    mediaId = "recovery-claim",
                    kind = DownloadKind.AUDIO,
                    title = "音声",
                    units = listOf(FileUnit("1", "01.mp3")),
                ),
            )
            assertEquals(DownloadStatus.QUEUED, dao.rows[item.id]?.status)
            allowed.set(true)
            val triggers = List(4) { index ->
                async(Dispatchers.Default) {
                    if (index == 0) engine.onNetworkChanged(true) else engine.resume(item.id)
                }
            }
            triggers.awaitAll()
            withTimeout(5_000) { started.await() }
            gate.complete(Unit)
            waitFor { dao.rows[item.id]?.status == DownloadStatus.COMPLETED }
            assertEquals(1, fetchCount.get())
            assertEquals(DownloadStatus.COMPLETED, dao.rows[item.id]?.status)
        } finally {
            gate.complete(Unit)
            scope.cancel()
        }
    }

    private suspend fun waitFor(condition: () -> Boolean) {
        repeat(200) {
            if (condition()) return
            delay(20)
        }
        throw AssertionError("condition not met")
    }

    private fun storage(): StorageRootManager = StorageRootManager(
        context = null,
        settingsDataStore = null,
        privateRootOverride = tempFolder.newFolder("private"),
        sharedRootOverride = null,
        dispatchers = DefaultAppDispatchers(),
    )

    private class FakeDao : DownloadItemDao {
        private val items = MutableStateFlow<Map<String, DownloadItemEntity>>(emptyMap())
        val rows: Map<String, DownloadItemEntity> get() = items.value

        override fun observeAll(): Flow<List<DownloadItemEntity>> = items.map { it.values.toList() }
        override fun observeByStatus(status: DownloadStatus): Flow<List<DownloadItemEntity>> =
            observeAll().map { list -> list.filter { it.status == status } }
        override fun observeByStatuses(statuses: List<DownloadStatus>): Flow<List<DownloadItemEntity>> =
            observeAll().map { list -> list.filter { it.status in statuses } }
        override fun observeBySite(siteId: String): Flow<List<DownloadItemEntity>> =
            observeAll().map { list -> list.filter { it.siteId == siteId } }
        override fun observeById(id: String): Flow<DownloadItemEntity?> = items.map { it[id] }
        override fun observeByMedia(siteId: String, mediaId: String): Flow<List<DownloadItemEntity>> =
            observeAll().map { list -> list.filter { it.siteId == siteId && it.mediaId == mediaId } }
        override fun observeCompletedCount(): Flow<Int> =
            items.map { map -> map.values.count { it.status == DownloadStatus.COMPLETED } }

        override suspend fun getById(id: String): DownloadItemEntity? = items.value[id]
        override suspend fun getByMedia(siteId: String, mediaId: String): List<DownloadItemEntity> =
            items.value.values.filter { it.siteId == siteId && it.mediaId == mediaId }
        override suspend fun getAll(): List<DownloadItemEntity> = items.value.values.toList()
        override suspend fun autoCleanupCandidates(cutoff: Long, hiddenSites: List<String>, downloadId: String?): List<DownloadItemEntity> = emptyList()

        override suspend fun upsert(entity: DownloadItemEntity) { items.value = items.value + (entity.id to entity) }
        override suspend fun upsertAll(entities: List<DownloadItemEntity>) { items.value = items.value + entities.associateBy { it.id } }

        override suspend fun updateStatus(
            id: String,
            status: DownloadStatus,
            errorCategory: DownloadErrorCategory?,
            errorMessage: String?,
            retryAtEpochMs: Long?,
            updatedAt: Long,
        ) {
            val existing = items.value[id] ?: return
            upsert(existing.copy(status = status, errorCategory = errorCategory, errorMessage = errorMessage, retryAtEpochMs = retryAtEpochMs, updatedAt = updatedAt))
        }

        override suspend fun updateProgress(
            id: String,
            progressFraction: Float,
            completedUnits: Int,
            totalUnits: Int,
            downloadedBytes: Long,
            totalBytes: Long?,
            updatedAt: Long,
        ) {
            val existing = items.value[id] ?: return
            upsert(existing.copy(progressFraction = progressFraction, completedUnits = completedUnits, totalUnits = totalUnits, downloadedBytes = downloadedBytes, totalBytes = totalBytes, updatedAt = updatedAt))
        }

        override suspend fun updatePriority(id: String, priority: Int, updatedAt: Long) {
            val existing = items.value[id] ?: return
            upsert(existing.copy(priority = priority, updatedAt = updatedAt))
        }

        override suspend fun updateGroupName(id: String, groupName: String, updatedAt: Long) {
            val existing = items.value[id] ?: return
            upsert(existing.copy(groupName = groupName, updatedAt = updatedAt))
        }

        override suspend fun updateLocalPath(id: String, storageLocation: StorageLocation, localPath: String?, updatedAt: Long) {
            val existing = items.value[id] ?: return
            upsert(existing.copy(storageLocation = storageLocation, localPath = localPath, updatedAt = updatedAt))
        }

        override suspend fun deleteById(id: String) { items.value = items.value - id }
        override suspend fun deleteByMedia(siteId: String, mediaId: String) {
            items.value = items.value.filterValues { !(it.siteId == siteId && it.mediaId == mediaId) }
        }
        override suspend fun deleteByStatus(status: DownloadStatus) { items.value = items.value.filterValues { it.status != status } }
        override suspend fun deleteAll() { items.value = emptyMap() }
    }
}
