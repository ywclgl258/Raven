package com.raven.app.core.media.download.file

import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.database.dao.DownloadItemDao
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.download.isRunnableGalleryTask
import com.raven.app.core.media.download.toGalleryMediaItem
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.TagRef
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileDownloadEngineTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun audioDownloadWritesEveryUnitAndCompletes() = runBlocking {
        val dao = FakeDao()
        val repo = DownloadStateRepository(dao)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val source = RecordingSource(DownloadKind.AUDIO)
        val engine = FileDownloadEngine(storage(), repo, scope, listOf(source), dispatchers = DefaultAppDispatchers())
        val spec = FileDownloadSpec(
            siteId = SiteId.of("asmr100"),
            mediaId = "work-1",
            kind = DownloadKind.AUDIO,
            title = "音声作品",
            units = listOf(FileUnit("t1", "01.mp3"), FileUnit("t2", "02.mp3")),
        )
        val item = engine.enqueue(spec)
        waitFor { dao.rows[item.id]?.status == DownloadStatus.COMPLETED }
        assertEquals(listOf("01.mp3", "02.mp3"), source.written)
        assertEquals(2, dao.rows[item.id]?.completedUnits)
        assertTrue(File(requireNotNull(dao.rows[item.id]?.localPath), "01.mp3").isFile)
        scope.cancel()
    }

    @Test
    fun novelDownloadPersistsChaptersAndResumeManifest() = runBlocking {
        val dao = FakeDao()
        val repo = DownloadStateRepository(dao)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val engine = FileDownloadEngine(storage(), repo, scope, listOf(RecordingSource(DownloadKind.NOVEL)))
        val item = engine.enqueue(
            FileDownloadSpec(
                siteId = SiteId.of("copynovel"),
                mediaId = "novel-1",
                kind = DownloadKind.NOVEL,
                title = "小说",
                units = listOf(FileUnit("c1", "ch1.json"), FileUnit("c2", "ch2.json")),
            ),
        )
        waitFor { dao.rows[item.id]?.status == DownloadStatus.COMPLETED }
        val folder = File(requireNotNull(dao.rows[item.id]?.localPath))
        assertTrue(File(folder, "ch1.json").isFile)
        assertTrue(File(folder, "raven-download.json").isFile)
        scope.cancel()
    }

    @Test
    fun deleteRemovesFolderAndRow() = runBlocking {
        val dao = FakeDao()
        val repo = DownloadStateRepository(dao)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val engine = FileDownloadEngine(storage(), repo, scope, listOf(RecordingSource(DownloadKind.AUDIO)))
        val item = engine.enqueue(
            FileDownloadSpec(SiteId.of("asmr100"), "w2", DownloadKind.AUDIO, "t", units = listOf(FileUnit("a", "a.mp3"))),
        )
        waitFor { dao.rows[item.id]?.status == DownloadStatus.COMPLETED }
        val folder = File(requireNotNull(dao.rows[item.id]?.localPath))
        engine.delete(item.id)
        assertFalse(folder.exists())
        assertTrue(dao.rows.isEmpty())
        scope.cancel()
    }

    @Test
    fun policyWaitsForNetworkAndPreservesManualPauses() = runBlocking {
        var allowed = false
        val dao = FakeDao()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val source = RecordingSource(DownloadKind.AUDIO)
        val engine = FileDownloadEngine(storage(), DownloadStateRepository(dao), scope, listOf(source), networkAllowed = { allowed })
        val item = engine.enqueue(FileDownloadSpec(
            SiteId.of("asmr100"), "audio", DownloadKind.AUDIO, "title", units = listOf(FileUnit("1", "a.mp3")),
        ))
        listOf(DownloadKind.AUDIO, DownloadKind.NOVEL).forEach { kind ->
            val queued = item.copy(kind = kind)
            assertFalse(queued.isRunnableGalleryTask)
            assertFalse(queued.copy(status = DownloadStatus.DOWNLOADING).isRunnableGalleryTask)
            assertTrue(runCatching { queued.toGalleryMediaItem() }.isFailure)
        }
        engine.pauseAll()
        allowed = true
        engine.onNetworkChanged(true)
        assertEquals(DownloadStatus.PAUSED, dao.rows[item.id]?.status)
        assertTrue(source.written.isEmpty())
        engine.resumeAll()
        waitFor { dao.rows[item.id]?.status == DownloadStatus.COMPLETED }
        val folder = File(requireNotNull(dao.rows[item.id]?.localPath))
        assertTrue(File(folder, "raven-download.json").delete())
        dao.upsert(requireNotNull(dao.rows[item.id]).copy(status = DownloadStatus.FAILED))
        assertFalse(engine.retryFailed(item.id))
        engine.delete(item.id, folder.absolutePath)
        assertFalse(folder.exists())
        scope.cancel()
    }

    @Test
    fun policyInterruptsInFlightFetchAndRestartsOnlyAfterItExits() = runBlocking {
        val dao = FakeDao()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val allowed = AtomicBoolean(true)
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val source = object : FileDownloadSource {
            override fun supports(kind: DownloadKind) = kind == DownloadKind.AUDIO
            override suspend fun fetch(siteId: SiteId, unit: FileUnit, target: File): Boolean {
                if (started.complete(Unit)) {
                    try {
                        awaitCancellation()
                    } finally {
                        stopped.complete(Unit)
                    }
                }
                check(stopped.isCompleted)
                target.writeText("audio")
                return true
            }
        }
        val engine = FileDownloadEngine(storage(), DownloadStateRepository(dao), scope, listOf(source), networkAllowed = allowed::get)
        try {
            val spec = FileDownloadSpec(
                SiteId.of("asmr100"), "track", DownloadKind.AUDIO, "title", units = listOf(FileUnit("1", "a.mp3")),
            )
            val item = engine.enqueue(spec)
            withTimeout(5_000) { started.await() }
            allowed.set(false)
            engine.onNetworkChanged(false)
            assertTrue(stopped.isCompleted)
            assertEquals(DownloadStatus.QUEUED, dao.rows[item.id]?.status)
            allowed.set(true)
            engine.onNetworkChanged(true)
            waitFor { dao.rows[item.id]?.status == DownloadStatus.COMPLETED }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun coldStartRestoresInterruptedNovelAndRejectsDamagedManifest() = runBlocking {
        val dao = FakeDao()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val storage = storage()
        val repo = DownloadStateRepository(dao)
        val sources = listOf(RecordingSource(DownloadKind.NOVEL))
        try {
            val paused = FileDownloadEngine(storage, repo, scope, sources, networkAllowed = { false })
            val item = paused.enqueue(FileDownloadSpec(
                SiteId.of("copynovel"), "book", DownloadKind.NOVEL, "title", units = listOf(FileUnit("1", "ch.json")),
            ))
            assertEquals(DownloadStatus.QUEUED, dao.rows[item.id]?.status)
            dao.upsert(dao.rows.getValue(item.id).copy(status = DownloadStatus.DOWNLOADING))
            val engine = FileDownloadEngine(storage, repo, scope, sources)
            engine.onNetworkChanged(true)
            waitFor { dao.rows[item.id]?.status == DownloadStatus.COMPLETED }
            val folder = File(requireNotNull(dao.rows[item.id]?.localPath))
            File(folder, "raven-download.json").writeText("{")
            dao.upsert(dao.rows.getValue(item.id).copy(status = DownloadStatus.FAILED))
            assertFalse(engine.retryFailed(item.id))
            assertEquals(DownloadStatus.FAILED, dao.rows[item.id]?.status)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `enqueue persists work url and tags from spec instead of first unit url`() = runBlocking {
        val dao = FakeDao()
        val repo = DownloadStateRepository(dao)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val engine = FileDownloadEngine(storage(), repo, scope, listOf(RecordingSource(DownloadKind.NOVEL)))
        val tags = listOf(TagRef("romance", "Romance", "tag"))
        val spec = FileDownloadSpec(
            siteId = SiteId.of("copynovel"),
            mediaId = "novel-url",
            kind = DownloadKind.NOVEL,
            title = "小说",
            url = "https://copynovel.example/book/9",
            tags = tags,
            units = listOf(FileUnit("c1", "ch1.json", url = "https://copynovel.example/chapter/1")),
        )
        val item = engine.enqueue(spec)
        assertEquals("https://copynovel.example/book/9", item.url)
        assertEquals(tags, item.tags)
        waitFor { dao.rows[item.id]?.status == DownloadStatus.COMPLETED }
        val saved = repo.getById(item.id)
        assertEquals("https://copynovel.example/book/9", saved?.url)
        assertEquals(tags, saved?.tags)
        scope.cancel()
    }

    @Test
    fun `manifest persists work authors description and unit labels for offline detail`() = runBlocking {
        val dao = FakeDao()
        val repo = DownloadStateRepository(dao)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val engine = FileDownloadEngine(storage(), repo, scope, listOf(RecordingSource(DownloadKind.AUDIO)))
        val authors = listOf(AuthorRef("a1", "Author One"))
        val spec = FileDownloadSpec(
            siteId = SiteId.of("asmr100"),
            mediaId = "audio-meta",
            kind = DownloadKind.AUDIO,
            title = "音声",
            url = "https://asmr100.example/work/1",
            description = "作品简介",
            authors = authors,
            tags = listOf(TagRef("romance", "Romance", "tag")),
            units = listOf(FileUnit("t1", "01.mp3", url = "https://asmr100.example/t/1", label = "第一轨")),
        )
        val item = engine.enqueue(spec)
        waitFor { dao.rows[item.id]?.status == DownloadStatus.COMPLETED }
        val manifest = readOfflineFileManifest(repo.getById(item.id)?.localPath)
        assertEquals("音声", manifest?.title)
        assertEquals("作品简介", manifest?.description)
        assertEquals(authors, manifest?.authors)
        assertEquals(listOf("第一轨"), manifest?.units?.map { it.label })
        scope.cancel()
    }

    @Test
    fun `legacy file manifest without new fields decodes with empty metadata`() {
        val folder = tempFolder.newFolder("legacy-manifest")
        File(folder, "raven-download.json").writeText(
            """{"siteId":"copynovel","mediaId":"old","kind":"NOVEL","title":"旧书","units":[{"key":"c1","fileName":"ch1.json","url":"https://example/1"}]}""",
        )
        val manifest = readOfflineFileManifest(folder.absolutePath)
        assertEquals("旧书", manifest?.title)
        assertTrue(manifest?.authors.isNullOrEmpty())
        assertTrue(manifest?.units?.single()?.label.isNullOrEmpty())
    }

    @Test
    fun `enqueueing another volume keeps previously downloaded chapters in the manifest`() = runBlocking {
        val dao = FakeDao()
        val repo = DownloadStateRepository(dao)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val engine = FileDownloadEngine(storage(), repo, scope, listOf(RecordingSource(DownloadKind.NOVEL)))
        val siteId = SiteId.of("copynovel")
        val first = engine.enqueue(
            FileDownloadSpec(
                siteId = siteId,
                mediaId = "multi-volume",
                kind = DownloadKind.NOVEL,
                title = "多卷小说",
                url = "https://copynovel.example/book/multi",
                units = listOf(FileUnit("c1", "ch_c1.json", label = "第一章")),
            ),
        )
        waitFor { dao.rows[first.id]?.status == DownloadStatus.COMPLETED }
        val second = engine.enqueue(
            FileDownloadSpec(
                siteId = siteId,
                mediaId = "multi-volume",
                kind = DownloadKind.NOVEL,
                title = "多卷小说",
                url = "https://copynovel.example/book/multi",
                units = listOf(FileUnit("c2", "ch_c2.json", label = "第二章")),
            ),
        )
        waitFor { dao.rows[second.id]?.status == DownloadStatus.COMPLETED }
        val manifest = readOfflineFileManifest(repo.getById(second.id)?.localPath)
        assertEquals(listOf("c1", "c2"), manifest?.units?.map { it.key })
        assertEquals(listOf("第一章", "第二章"), manifest?.units?.map { it.label })
        val folder = File(requireNotNull(repo.getById(second.id)?.localPath))
        assertTrue(File(folder, "ch_c1.json").isFile)
        assertTrue(File(folder, "ch_c2.json").isFile)
        scope.cancel()
    }

    @Test
    fun resumeBatchesCachedRunsAndRejectsShortFetchBeforePublishingCompletion() = runBlocking {
        val dao = FakeDao()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val storage = storage()
        val source = RecordingSource(DownloadKind.NOVEL)
        val engine = FileDownloadEngine(storage, DownloadStateRepository(dao), scope, listOf(source))
        try {
            val site = SiteId.of("copynovel")
            val folder = engine.folderFor(site, "volume", DownloadKind.NOVEL, storage.ensure(StorageLocation.PRIVATE))
            folder.mkdirs()
            val units = List(317) { index ->
                val name = "chapter-$index.json"
                File(folder, name).writeText("x")
                FileUnit(name, name, expectedBytes = 1L)
            }
            val spec = FileDownloadSpec(site, "volume", DownloadKind.NOVEL, "volume", units = units)
            val item = engine.enqueue(spec)
            waitFor { dao.rows[item.id]?.status == DownloadStatus.COMPLETED }
            assertEquals(3, dao.progressWrites)
            assertEquals(317L, dao.rows[item.id]?.downloadedBytes)
            assertEquals(317L, dao.rows[item.id]?.totalBytes)
            assertTrue(source.written.isEmpty())

            File(folder, units[4].fileName).delete()
            engine.enqueue(spec)
            waitFor { dao.rows[item.id]?.status == DownloadStatus.FAILED }
            assertEquals(4, dao.rows[item.id]?.completedUnits)
            assertEquals(4L, dao.rows[item.id]?.downloadedBytes)
            assertEquals(listOf(units[4].fileName), source.written)
        } finally {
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

    private class RecordingSource(private val kind: DownloadKind) : FileDownloadSource {
        val written = mutableListOf<String>()
        override fun supports(kind: DownloadKind): Boolean = kind == this.kind
        override suspend fun fetch(siteId: SiteId, unit: FileUnit, target: File): Boolean {
            target.writeText("data:${unit.key}")
            written += unit.fileName
            return true
        }
    }

    private class FakeDao : DownloadItemDao {
        private val items = MutableStateFlow<Map<String, DownloadItemEntity>>(emptyMap())
        var progressWrites = 0
            private set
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
            progressWrites++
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
