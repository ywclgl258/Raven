package com.raven.app.core.media.download.file

import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.NativeSqliteConnection
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.dao.DownloadItemDao
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.reader.GalleryStorageException
import com.raven.app.core.media.storage.AtomicFiles
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.TagRef
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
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
        val truncateNext = AtomicBoolean(false)
        val source = object : FileDownloadSource {
            override fun supports(kind: DownloadKind): Boolean = kind == DownloadKind.AUDIO
            override suspend fun fetch(siteId: SiteId, unit: FileUnit, target: File): Boolean {
                fetchCount.incrementAndGet()
                started.complete(Unit)
                gate.await()
                target.writeText(if (truncateNext.getAndSet(false)) "au" else "audio")
                return true
            }
        }
        val root = tempFolder.newFolder("private")
        val engine = FileDownloadEngine(
            storage = storage(root),
            repository = repo,
            scope = scope,
            sources = listOf(source),
            dispatchers = DefaultAppDispatchers(),
            networkAllowed = allowed::get,
        )
        try {
            val spec = FileDownloadSpec(
                siteId = SiteId.of("asmr100"),
                mediaId = "recovery-claim",
                kind = DownloadKind.AUDIO,
                title = "音声",
                units = listOf(FileUnit("1", "01.mp3", expectedBytes = 5L)),
            )
            for (name in listOf("../escape.mp3", "sub/file.mp3", "", "   ")) {
                try {
                    engine.enqueue(spec.copy(units = listOf(FileUnit("1", name))))
                    fail("Accepted invalid filename '$name'")
                } catch (error: IllegalArgumentException) {
                    assertEquals("下载文件名无效", error.message)
                }
                assertTrue(checkNotNull(root.listFiles()).isEmpty())
                assertTrue(dao.rows.isEmpty())
                assertTrue(dao.statusWrites.isEmpty())
                assertEquals(0, fetchCount.get())
            }
            val item = engine.enqueue(spec)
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
            scope.awaitDownloads()
            assertEquals(1, fetchCount.get())
            assertEquals(DownloadStatus.COMPLETED, dao.rows[item.id]?.status)

            val repair = spec.copy(
                mediaId = "recovery-truncated",
                title = "修复音声",
                tags = listOf(TagRef("ambient", "环境音")),
                groupName = "夜间",
            )
            truncateNext.set(true)
            val id = engine.enqueue(repair).id
            scope.awaitDownloads()
            val failed = checkNotNull(repo.getById(id))
            assertEquals(DownloadStatus.FAILED, failed.status)
            assertTrue((id to DownloadStatus.COMPLETED) !in dao.statusWrites)
            assertEquals(0, failed.completedUnits)
            assertEquals(0L, failed.downloadedBytes)
            assertEquals(2, fetchCount.get())
            val truncated = root.walkTopDown().single { it.name == "01.mp3" && it.length() == 2L }
            assertEquals("au", truncated.readText())

            assertTrue(engine.resume(id))
            scope.awaitDownloads()
            val recovered = checkNotNull(repo.getById(id))
            assertEquals(3, fetchCount.get())
            assertEquals("audio", truncated.readText())
            assertEquals(DownloadStatus.COMPLETED, recovered.status)
            assertEquals(1, recovered.completedUnits)
            assertEquals(5L, recovered.downloadedBytes)
            assertEquals(5L, recovered.totalBytes)
            assertEquals(id, recovered.id)
            assertEquals(repair.title, recovered.title)
            assertEquals(repair.tags, recovered.tags)
            assertEquals(repair.groupName, recovered.groupName)
        } finally {
            gate.complete(Unit)
            scope.cancel()
        }
    }

    @Test
    fun quota_loss_during_transfer_clears_partial_and_allows_explicit_retry_of_same_generation() = runBlocking {
        RustParsers.loadOrThrow()
        val database = tempFolder.root.resolve("raven.db")
        val root = tempFolder.newFolder("quota")
        val payload = ByteArray(4096) { it.toByte() }
        val quota = AtomicInteger(payload.size / 2)
        val attempts = AtomicInteger()
        val source = object : FileDownloadSource {
            override fun supports(kind: DownloadKind) = kind == DownloadKind.AUDIO
            override suspend fun fetch(siteId: SiteId, unit: FileUnit, target: File): Boolean {
                attempts.incrementAndGet()
                AtomicFiles.replace(target) { staged ->
                    staged.outputStream().use { it.write(payload, 0, quota.get()) }
                    if (staged.length() < payload.size) throw GalleryStorageException("隔离目录的写入配额不足")
                }
                return true
            }
        }
        NativeSqliteConnection.openForCutover(database.absolutePath).use { db ->
            assertEquals("created", db.bootstrapSchema())
            val rows = DownloadStateRepository(transactionRunner = RustConnectionTransactionRunner(db))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val engine = FileDownloadEngine(storage(root), rows, scope, listOf(source))
            try {
                val spec = FileDownloadSpec(
                    SiteId.ASMR100, "quota", DownloadKind.AUDIO, "quota",
                    units = listOf(FileUnit("track", "01.mp3", expectedBytes = payload.size.toLong())),
                )
                val item = engine.enqueue(spec)
                scope.awaitDownloads()
                val stopped = requireNotNull(rows.getById(item.id))
                assertEquals(DownloadStatus.FAILED, stopped.status)
                assertEquals(DownloadErrorCategory.STORAGE, stopped.errorCategory)
                assertEquals(0, stopped.completedUnits)
                assertEquals(0L, stopped.downloadedBytes)
                assertNull(stopped.retryAtEpochMs)
                assertEquals(1, attempts.get())
                assertTrue(root.walkTopDown().none { it.name.endsWith(".part") || it.name == "01.mp3" })

                quota.set(payload.size)
                assertTrue(engine.retryFailed(item.id))
                scope.awaitDownloads()
                val completed = requireNotNull(rows.getById(item.id))
                assertEquals(DownloadStatus.COMPLETED, completed.status)
                assertEquals(item.createdAt, completed.createdAt)
                assertNull(completed.errorCategory)
                assertEquals(payload.size.toLong(), completed.downloadedBytes)
                assertEquals(2, attempts.get())
                assertArrayEquals(payload, File(requireNotNull(completed.localPath), "01.mp3").readBytes())
            } finally {
                scope.coroutineContext.job.cancelAndJoin()
            }
        }
    }

    private suspend fun CoroutineScope.awaitDownloads() {
        // FAILED is persisted before the job releases its claim. Join before resuming.
        val downloads = coroutineContext.job.children.toList()
        withTimeout(5_000) { downloads.joinAll() }
    }

    private fun storage(root: File): StorageRootManager = StorageRootManager(
        context = null,
        settingsDataStore = null,
        privateRootOverride = root,
        downloadSpaceProvider = { Long.MAX_VALUE },
        sharedRootOverride = null,
        dispatchers = DefaultAppDispatchers(),
    )

    private class FakeDao : DownloadItemDao {
        private val items = MutableStateFlow<Map<String, DownloadItemEntity>>(emptyMap())
        val rows: Map<String, DownloadItemEntity> get() = items.value
        val statusWrites = CopyOnWriteArrayList<Pair<String, DownloadStatus>>()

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

        override suspend fun upsert(entity: DownloadItemEntity) {
            statusWrites.add(entity.id to entity.status)
            items.value = items.value + (entity.id to entity)
        }
        override suspend fun upsertAll(entities: List<DownloadItemEntity>) { items.value = items.value + entities.associateBy { it.id } }

        override suspend fun updateStatus(
            id: String,
            status: DownloadStatus,
            errorCategory: DownloadErrorCategory?,
            errorMessage: String?,
            retryAtEpochMs: Long?,
            updatedAt: Long,
        ) {
            statusWrites.add(id to status)
            val existing = items.value[id] ?: return
            val updated = existing.copy(
                status = status,
                errorCategory = errorCategory,
                errorMessage = errorMessage,
                retryAtEpochMs = retryAtEpochMs,
                updatedAt = updatedAt,
            )
            items.value = items.value + (id to updated)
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
