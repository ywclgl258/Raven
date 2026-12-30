package com.raven.app.core.media.download.file

import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.common.NativeScheduling
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.NativeSqliteConnection
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.dao.DownloadItemDao
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.download.isRunnableGalleryTask
import com.raven.app.core.media.download.toGalleryMediaItem
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DownloadErrorCategory
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StorageLocation
import com.raven.app.core.model.TagRef
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileDownloadEngineTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun nativeFileTransitionsPreserveConcurrentEditsAndRejectStaleSnapshots() = runBlocking {
        RustParsers.loadOrThrow()
        NativeSqliteConnection.openInMemory().use { db ->
            db.bootstrapSchema()
            val rows = DownloadStateRepository(transactionRunner = RustConnectionTransactionRunner(db))
            val original = DownloadItem(
                "task", SiteId.LINOVELIB, "volume", "", "Novel",
                kind = DownloadKind.NOVEL, status = DownloadStatus.RETRY_WAIT, createdAt = 10L, updatedAt = 20L,
                retryAtEpochMs = 500L, storageLocation = StorageLocation.PRIVATE, localPath = "old",
                completedUnits = 3, totalUnits = 4, downloadedBytes = 123L, errorMessage = "later",
            )
            for (changed in listOf(
                original.copy(createdAt = 11L),
                original.copy(status = DownloadStatus.PAUSED),
                original.copy(status = DownloadStatus.COMPLETED),
                original.copy(kind = DownloadKind.AUDIO),
                original.copy(storageLocation = StorageLocation.SHARED),
                original.copy(retryAtEpochMs = 501L),
                original.copy(retryAtEpochMs = null),
                null,
            )) {
                if (changed == null) rows.delete(original.id) else rows.upsert(changed)
                val before = rows.getById(original.id)
                assertFalse(rows.transitionFile(original, status = DownloadStatus.FAILED, message = "old"))
                assertFalse(rows.transitionFile(original, StorageLocation.SHARED, DownloadStatus.QUEUED))
                assertEquals(before, rows.getById(original.id))
            }
            rows.upsert(original)
            rows.updateGroupName(original.id, "books")
            rows.setPinnedKeep(original.id, true)
            assertTrue(rows.transitionFile(original, StorageLocation.SHARED))
            val moved = checkNotNull(rows.getById(original.id))
            assertEquals(StorageLocation.SHARED, moved.storageLocation)
            assertEquals(null, moved.localPath)
            assertEquals(500L, moved.retryAtEpochMs)
            assertEquals("later", moved.errorMessage)
            assertEquals(3, moved.completedUnits)
            assertEquals(123L, moved.downloadedBytes)
            assertEquals("books", moved.groupName)
            assertTrue(moved.pinnedKeep)
            assertTrue(rows.transitionFile(moved, status = DownloadStatus.PAUSED))
            val paused = checkNotNull(rows.getById(original.id))
            assertEquals(DownloadStatus.PAUSED, paused.status)
            assertEquals(null, paused.retryAtEpochMs)
            assertEquals(null, paused.errorMessage)
            assertTrue(rows.transitionFile(paused, StorageLocation.SHARED, DownloadStatus.QUEUED))
            assertEquals(DownloadStatus.QUEUED, rows.getById(original.id)?.status)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun replacementDuringTransferDoesNotReceiveProgressCompletionOrNotification() = runTest {
        val dao = FakeDao()
        val repo = DownloadStateRepository(dao)
        val id = "${SiteId.ASMR100.value}:new"
        val completed = mutableListOf<DownloadItem>()
        var replacement: DownloadItem? = null
        val source = object : FileDownloadSource {
            override fun supports(kind: DownloadKind) = kind == DownloadKind.AUDIO
            override suspend fun fetch(siteId: SiteId, unit: FileUnit, target: File): Boolean {
                val current = checkNotNull(repo.getById(id))
                replacement = repo.upsert(current.copy(createdAt = current.createdAt + 1, title = "replacement"))
                target.writeText("old")
                return true
            }
        }
        val engine = FileDownloadEngine(
            storage(), repo, this, listOf(source), onCompleted = { completed.add(it) },
            dispatchers = CustomAppDispatchers(StandardTestDispatcher(testScheduler)),
        )
        val item = engine.enqueue(
            FileDownloadSpec(SiteId.ASMR100, "new", DownloadKind.AUDIO, "old", units = listOf(FileUnit("1", "a.mp3"))),
        )
        assertEquals(id, item.id)
        testScheduler.advanceUntilIdle()
        assertEquals(checkNotNull(replacement), repo.getById(id))
        assertTrue(completed.isEmpty())
    }

    @Test
    fun enqueueTwiceInOneClockTickCannotReviveTheOldNativeRun() = runBlocking {
        RustParsers.loadOrThrow()
        NativeSqliteConnection.openInMemory().use { db ->
            db.bootstrapSchema()
            val repository = DownloadStateRepository(transactionRunner = RustConnectionTransactionRunner(db))
            val engine = FileDownloadEngine(
                storage(), repository, this, listOf(RecordingSource(DownloadKind.AUDIO)),
                clockMs = { 10_000L }, networkAllowed = { false },
            )
            val spec = FileDownloadSpec(
                SiteId.ASMR100, "same-tick", DownloadKind.AUDIO, "old", units = listOf(FileUnit("1", "a.mp3")),
            )
            val first = engine.enqueue(spec)
            val second = engine.enqueue(spec.copy(title = "new"))
            assertFalse(repository.updateFileRun(first, DownloadStatus.FAILED))
            assertTrue(second.createdAt > first.createdAt)
            assertEquals(second, repository.getById(first.id))
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun delayedInlineRetryCannotFetchForAReplacedDownloadingRow() = runTest {
        val dao = FakeDao()
        var attempts = 0
        val source = object : FileDownloadSource {
            override fun supports(kind: DownloadKind) = kind == DownloadKind.AUDIO
            override suspend fun fetch(siteId: SiteId, unit: FileUnit, target: File): Boolean {
                if (++attempts == 1) throw SiteException.Network("retry")
                target.writeText("stale")
                return true
            }
        }
        val engine = FileDownloadEngine(
            storage(), DownloadStateRepository(dao), this, listOf(source),
            dispatchers = CustomAppDispatchers(StandardTestDispatcher(testScheduler)),
            clockMs = { 10_000L + testScheduler.currentTime },
        )
        val first = engine.enqueue(
            FileDownloadSpec(SiteId.ASMR100, "retry", DownloadKind.AUDIO, "old", units = listOf(FileUnit("1", "a.mp3"))),
        )
        testScheduler.runCurrent()
        assertEquals(1, attempts)
        val replacement = dao.rows.getValue(first.id).copy(createdAt = 20_000L, title = "new")
        dao.upsert(replacement)
        testScheduler.advanceUntilIdle()
        assertEquals(1, attempts)
        assertEquals(replacement, dao.rows[first.id])
    }

    @Test
    fun damagedManifestCannotMarkTheReplacementAsFailed() = runBlocking {
        val dao = FakeDao()
        val repo = DownloadStateRepository(dao)
        val storage = storage()
        val engine = FileDownloadEngine(
            storage, repo, this, listOf(RecordingSource(DownloadKind.AUDIO)), networkAllowed = { false },
        )
        val first = engine.enqueue(
            FileDownloadSpec(SiteId.ASMR100, "replace", DownloadKind.AUDIO, "old", units = listOf(FileUnit("1", "a.mp3"))),
        )
        engine.pause(first.id)
        val folder = engine.folderFor(first.siteId, first.mediaId, first.kind, storage.layout())
        assertTrue(File(folder, OFFLINE_FILE_MANIFEST_NAME).delete())
        val replacement = dao.rows.getValue(first.id).copy(
            createdAt = first.createdAt + 1, title = "new", status = DownloadStatus.QUEUED,
        )
        dao.replaceAfterRead = replacement
        assertFalse(engine.resume(first.id))
        assertEquals(replacement, dao.rows[first.id])
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun waitingWritersRespectPriorityPauseAndReleasedBackoffPermits() = runTest {
        val dao = FakeDao()
        val events = mutableListOf<String>()
        val source = object : FileDownloadSource {
            override fun supports(kind: DownloadKind) = kind == DownloadKind.AUDIO
            override suspend fun fetch(siteId: SiteId, unit: FileUnit, target: File): Boolean {
                events += unit.key
                when (unit.key) {
                    "held", "held-too", "cancelled" -> awaitCancellation()
                    "retry" -> if (events.count { it == unit.key } == 1) throw SiteException.Network("reset")
                }
                target.writeText("audio")
                return true
            }
        }
        val engine = FileDownloadEngine(
            storage(), DownloadStateRepository(dao), this, listOf(source),
            dispatchers = CustomAppDispatchers(StandardTestDispatcher(testScheduler)),
            clockMs = { 10_000L + testScheduler.currentTime },
        )
        suspend fun submit(key: String, priority: Int = 0) = engine.enqueue(
            FileDownloadSpec(SiteId.ASMR100, key, DownloadKind.AUDIO, key, units = listOf(FileUnit(key, "a.mp3"))),
            priority,
        ).id
        val first = submit("held")
        val second = submit("held-too")
        val last = submit("last")
        val retry = submit("retry", 1)
        val cancelled = submit("cancelled", 2)
        testScheduler.runCurrent()
        assertEquals(listOf("held", "held-too"), events)
        engine.pause(cancelled)
        engine.pause(first)
        testScheduler.runCurrent()
        assertEquals(listOf("held", "held-too", "retry", "last"), events)
        assertEquals(DownloadStatus.COMPLETED, dao.rows[last]?.status)
        assertEquals(DownloadStatus.PAUSED, dao.rows[cancelled]?.status)
        assertEquals(0L, testScheduler.currentTime)
        testScheduler.advanceTimeBy(1000L)
        testScheduler.runCurrent()
        assertEquals(DownloadStatus.COMPLETED, dao.rows[retry]?.status)
        assertEquals(2, events.count { it == "retry" })
        engine.pause(second)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aChangedDeadlineCannotBeOverwrittenByTheOldTimer() = runTest {
        val dao = FakeDao()
        val repo = DownloadStateRepository(dao)
        val source = RecordingSource(DownloadKind.AUDIO)
        var allowed = false
        val engine = FileDownloadEngine(
            storage(), repo, this, listOf(source),
            dispatchers = CustomAppDispatchers(StandardTestDispatcher(testScheduler)),
            networkAllowed = { allowed },
            clockMs = { 10_000L + testScheduler.currentTime },
        )
        val item = engine.enqueue(
            FileDownloadSpec(SiteId.ASMR100, "track", DownloadKind.AUDIO, "track", units = listOf(FileUnit("1", "a.mp3"))),
        )
        repo.updateStatus(item.id, DownloadStatus.RETRY_WAIT, retryAtEpochMs = 11_000L)
        allowed = true
        engine.onNetworkChanged(true)
        testScheduler.runCurrent()
        repo.updateStatus(item.id, DownloadStatus.RETRY_WAIT, retryAtEpochMs = 12_000L)
        testScheduler.advanceTimeBy(1000L)
        testScheduler.runCurrent()
        assertTrue(source.written.isEmpty())
        assertEquals(12_000L, dao.rows[item.id]?.retryAtEpochMs)
        assertFalse(engine.resumeFromWakeup(item.id, policyAllowed = true))
        testScheduler.advanceTimeBy(1000L)
        assertTrue(engine.resumeFromWakeup(item.id, policyAllowed = true))
        assertEquals(listOf("a.mp3"), source.written)
        assertEquals(DownloadStatus.COMPLETED, dao.rows[item.id]?.status)
    }

    @Test
    fun fileWakeupRetriesWhenBlockedAndWaitsForOnlyTheDueFile() = runBlocking {
        val dao = FakeDao()
        val repo = DownloadStateRepository(dao)
        val storage = storage()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val source = object : FileDownloadSource {
            override fun supports(kind: DownloadKind) = kind == DownloadKind.AUDIO
            override suspend fun fetch(siteId: SiteId, unit: FileUnit, target: File): Boolean {
                check(unit.key == "due")
                entered.complete(Unit)
                release.await()
                target.writeText("audio")
                return true
            }
        }
        try {
            val initial = FileDownloadEngine(storage, repo, scope, listOf(source), networkAllowed = { false })
            suspend fun queued(key: String, at: Long): String {
                val item = initial.enqueue(
                    FileDownloadSpec(SiteId.ASMR100, key, DownloadKind.AUDIO, key, units = listOf(FileUnit(key, "a.mp3"))),
                )
                repo.updateStatus(item.id, DownloadStatus.RETRY_WAIT, retryAtEpochMs = at)
                return item.id
            }
            val due = queued("due", 1_000L)
            val future = queued("future", 5_000L)
            val unrelated = queued("other", 800L)
            val engine = FileDownloadEngine(storage, repo, scope, listOf(source), clockMs = { 1_000L })
            assertFalse(engine.resumeFromWakeup(due, policyAllowed = false))
            assertFalse(engine.resumeFromWakeup(future, policyAllowed = true))
            storage.beginMigration()
            try {
                assertFalse(engine.resumeFromWakeup(due, policyAllowed = true))
            } finally {
                storage.endMigration()
            }
            assertFalse(entered.isCompleted)
            assertEquals(1_000L, dao.rows[due]?.retryAtEpochMs)
            val worker = async { engine.resumeFromWakeup(due, policyAllowed = true) }
            withTimeout(5_000) { entered.await() }
            assertFalse(worker.isCompleted)
            assertEquals(DownloadStatus.DOWNLOADING, dao.rows[due]?.status)
            assertEquals(DownloadStatus.RETRY_WAIT, dao.rows[unrelated]?.status)
            release.complete(Unit)
            assertTrue(withTimeout(5_000) { worker.await() })
            assertEquals(DownloadStatus.COMPLETED, dao.rows[due]?.status)
            engine.pause(future)
            assertTrue(engine.resumeFromWakeup(future, policyAllowed = false))
            assertTrue(engine.resumeFromWakeup("removed", policyAllowed = false))
            assertEquals(DownloadStatus.PAUSED, dao.rows[future]?.status)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun fileWakeupKeepsRetryWhenActiveDownloadLosesItsNetwork() = runBlocking {
        val dao = FakeDao()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val entered = CompletableDeferred<Unit>()
        val source = object : FileDownloadSource {
            override fun supports(kind: DownloadKind) = kind == DownloadKind.AUDIO
            override suspend fun fetch(siteId: SiteId, unit: FileUnit, target: File): Boolean {
                entered.complete(Unit)
                awaitCancellation()
            }
        }
        try {
            val allowed = AtomicBoolean(true)
            val engine = FileDownloadEngine(
                storage(), DownloadStateRepository(dao), scope, listOf(source), networkAllowed = allowed::get,
            )
            val task = engine.enqueue(
                FileDownloadSpec(SiteId.ASMR100, "active", DownloadKind.AUDIO, "active", units = listOf(FileUnit("1", "a.mp3"))),
            )
            withTimeout(5_000) { entered.await() }
            val worker = async { engine.resumeFromWakeup(task.id, policyAllowed = true) }
            withTimeout(5_000) {
                allowed.set(false)
                engine.onNetworkChanged(false)
                assertFalse(worker.await())
            }
            assertEquals(DownloadStatus.QUEUED, dao.rows[task.id]?.status)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun delayedRetrySurvivesNetworkChangesAndHonorsManualPause() = runBlocking {
        val dao = FakeDao()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val scheduled = CompletableDeferred<Long>()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val source = object : FileDownloadSource {
            override fun supports(kind: DownloadKind) = kind == DownloadKind.AUDIO
            override suspend fun fetch(siteId: SiteId, unit: FileUnit, target: File): Boolean {
                when (calls.incrementAndGet()) {
                    1 -> throw SiteException.RateLimited(0)
                    2 -> throw SiteException.RateLimited(120)
                    else -> throw SiteException.AuthRequired()
                }
            }
        }
        val engine = FileDownloadEngine(
            storage(), DownloadStateRepository(dao), scope, listOf(source),
            clockMs = { 10_000L }, scheduleRetry = { _, wait -> scheduled.complete(wait) },
        )
        try {
            val item = engine.enqueue(
                FileDownloadSpec(SiteId.ASMR100, "retry", DownloadKind.AUDIO, "audio", units = listOf(FileUnit("1", "a.mp3"))),
            )
            assertEquals(120_000L, withTimeout(5_000) { scheduled.await() })
            assertEquals(DownloadStatus.RETRY_WAIT, dao.rows[item.id]?.status)
            engine.onNetworkChanged(false)
            assertEquals(130_000L, dao.rows[item.id]?.retryAtEpochMs)
            engine.onNetworkChanged(true)
            engine.pause(item.id)
            assertEquals(DownloadStatus.PAUSED, dao.rows[item.id]?.status)
            assertEquals(2, calls.get())
            assertTrue(engine.resume(item.id))
            waitFor { dao.rows[item.id]?.status == DownloadStatus.FAILED }
            assertEquals(DownloadErrorCategory.AUTH_REQUIRED, dao.rows[item.id]?.errorCategory)
            assertEquals(3, calls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun nativeExecutionChecksContiguousRunsAcrossWindowsAndPublishesOnlyVerifiedFiles() = runBlocking {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { db ->
            db.bootstrapSchema()
            val repository = DownloadStateRepository(transactionRunner = RustConnectionTransactionRunner(db))
            val storage = storage()
            val source = RecordingSource(DownloadKind.NOVEL)
            val completed = CompletableDeferred<DownloadItem>()
            val engine = FileDownloadEngine(storage, repository, this, listOf(source), onCompleted = { completed.complete(it) })
            val site = SiteId.LINOVELIB
            val folder = engine.folderFor(site, "volume", DownloadKind.NOVEL, storage.ensure(StorageLocation.PRIVATE))
            folder.mkdirs()
            val gaps = setOf(0, 4, 127, 130)
            val units = List(131) { index ->
                val name = "chapter-$index.json"
                val data = "data:$index"
                if (index !in gaps) File(folder, name).writeText(data)
                FileUnit(index.toString(), name, expectedBytes = data.length.toLong())
            }
            val spec = FileDownloadSpec(site, "volume", DownloadKind.NOVEL, "volume", units = units)
            val item = engine.enqueue(spec)
            val result = withTimeout(10_000) { completed.await() }
            assertEquals(gaps.map { units[it].fileName }, source.written)
            assertEquals(result, repository.getById(item.id))
            assertEquals(DownloadStatus.COMPLETED, result.status)
            assertEquals(131, result.completedUnits)
            assertEquals(1f, result.progressFraction)
            assertEquals(units.sumOf { requireNotNull(it.expectedBytes) }, result.downloadedBytes)
            File(folder, units[4].fileName).writeText("short")
            engine.enqueue(spec.copy(units = units.mapIndexed { i, unit ->
                if (i == 4) unit.copy(expectedBytes = 100L) else unit
            }))
            val failed = withTimeout(10_000) {
                repository.observeById(item.id).first { it?.status == DownloadStatus.FAILED }
            }
            assertEquals(4, failed?.completedUnits)
        }
    }

    @Test
    fun busyFileRunsYieldTheirTransferPermitAndWakeWhenCapacityReturns() = runBlocking {
        assumeTrue(RustParsers.load())
        val folder = tempFolder.newFolder()
        val permit = FilePermit(0, 1)
        fun open() = NativeScheduling.startFile("fixture", "NOVEL", 1L, folder.absolutePath, "PRIVATE", 1, 1L)
        val runs = List(64) { open() }.toMutableList()
        try {
            assertTrue(runs.all { it > 0 })
            permit.acquire()
            val waiting = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { permit.startExecution(::open) }
            assertFalse(waiting.isCompleted)
            val other = FilePermit(0, 2)
            val third = FilePermit(0, 3)
            try {
                withTimeout(2000) { other.acquire(); third.acquire() }
            } finally {
                other.release()
                third.release()
            }
            permit.closeExecution(runs.removeAt(0))
            val resumed = withTimeout(2000) { waiting.await() }
            runs.add(resumed)
            assertTrue(resumed > 0)
        } finally {
            runs.forEach { permit.closeExecution(it) }
            permit.release()
        }
    }

    @Test
    fun nativeLateFileResultCannotReclaimAPausedDeletedOrReplacedTask() = runBlocking {
        assumeTrue(RustParsers.load())
        NativeSqliteConnection.openInMemory().use { db ->
            db.bootstrapSchema()
            val repository = DownloadStateRepository(transactionRunner = RustConnectionTransactionRunner(db))
            val folder = tempFolder.newFolder()
            val unit = NativeScheduling.FileUnit("page", 1L)
            File(folder, unit.name).writeText("x")
            val item = DownloadItem(
                "item", SiteId.LINOVELIB, "volume", "", "Novel",
                kind = DownloadKind.NOVEL, status = DownloadStatus.QUEUED, createdAt = 10L,
            )
            for (replacement in listOf(item.copy(status = DownloadStatus.PAUSED), item.copy(createdAt = 11L), null)) {
                repository.upsert(item)
                val run = NativeScheduling.startFile(item.id, item.kind.name, 10L, folder.absolutePath, "PRIVATE", 1, 1L)
                try {
                    val next = NativeScheduling.probeFile(run, true, listOf(unit))
                    assertEquals(FileAction.COMPLETE.ordinal, next.action)
                    if (replacement != null) repository.upsert(replacement) else repository.delete(item.id)
                    val before = repository.getById(item.id)
                    assertFalse(repository.saveFileStep(run, 20L))
                    assertFalse(repository.updateFileRun(item, DownloadStatus.FAILED))
                    assertEquals(before, repository.getById(item.id))
                } finally {
                    assertTrue(NativeScheduling.closeFile(run))
                }
            }
            assertTrue(File(folder, unit.name).delete())
            val prior = item.copy(completedUnits = 7, totalUnits = 10, progressFraction = .7f, downloadedBytes = 7L)
            for (online in listOf(false, true)) {
                repository.upsert(prior)
                val run = NativeScheduling.startFile(item.id, item.kind.name, 10L, folder.absolutePath, "PRIVATE", 10, 10L)
                try {
                    NativeScheduling.probeFile(run, online, listOf(unit))
                    assertTrue(repository.saveFileStep(run, 20L))
                    val current = checkNotNull(repository.getById(item.id))
                    assertEquals(if (online) 0 else 7, current.completedUnits)
                    assertEquals(if (online) 0L else 7L, current.downloadedBytes)
                } finally {
                    assertTrue(NativeScheduling.closeFile(run))
                }
            }
        }
    }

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
        val refreshed = spec.units.reversed().map { it.copy(key = "new-${it.key}") }
        engine.enqueue(spec.copy(units = refreshed))
        waitFor { dao.rows[item.id]?.status == DownloadStatus.COMPLETED }
        val manifest = readOfflineFileManifest(repo.getById(item.id)?.localPath)
        assertEquals(listOf("new-t2", "new-t1"), manifest?.units?.map { it.key })
        assertEquals(listOf("01.mp3", "02.mp3"), source.written)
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
        val confirmed = requireNotNull(repo.getById(item.id))
        val replacement = confirmed.copy(createdAt = confirmed.createdAt + 1, updatedAt = confirmed.updatedAt + 1)
        repo.upsert(replacement)
        assertFalse(engine.deleteIfEligible(item.id) { it == confirmed })
        assertTrue(folder.exists())
        assertEquals(replacement, repo.getById(item.id))
        assertTrue(engine.deleteIfEligible(item.id) { it == replacement })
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
        val source = RecordingSource(DownloadKind.NOVEL)
        val engine = FileDownloadEngine(storage(), repo, scope, listOf(source))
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
        val full = engine.enqueue(
            FileDownloadSpec(
                siteId = siteId,
                mediaId = "multi-volume",
                kind = DownloadKind.NOVEL,
                title = "多卷小说",
                units = (0..2).map { FileUnit("c$it", "ch_c$it.json") },
            ),
        )
        waitFor { dao.rows[full.id]?.status == DownloadStatus.COMPLETED }
        val ordered = readOfflineFileManifest(repo.getById(full.id)?.localPath)
        assertEquals(listOf("c0", "c1", "c2"), ordered?.units?.map { it.key })
        assertEquals(listOf("ch_c1.json", "ch_c2.json", "ch_c0.json"), source.written)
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

        var replaceAfterRead: DownloadItemEntity? = null

        override suspend fun getById(id: String): DownloadItemEntity? {
            val row = items.value[id]
            replaceAfterRead?.takeIf { it.id == id }?.let {
                replaceAfterRead = null
                upsert(it)
            }
            return row
        }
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
