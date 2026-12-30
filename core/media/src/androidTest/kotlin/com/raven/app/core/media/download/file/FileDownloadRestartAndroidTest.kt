package com.raven.app.core.media.download.file

import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.NativeSqliteConnection
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.storage.AtomicFiles
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** scripts/verify-file-recovery.ps1 stops this test-only process at the requested checkpoint. */
@RunWith(AndroidJUnit4::class)
class FileDownloadRestartAndroidTest {
    private enum class Checkpoint { HALF, VERIFIED, PUBLISHED }

    private val payload = ByteArray(192 * 1024) { (it * 31).toByte() }
    private val spec = FileDownloadSpec(
        siteId = SiteId.ASMR100,
        mediaId = "recovery",
        kind = DownloadKind.AUDIO,
        title = "Recovery",
        units = listOf(FileUnit("1", "01.mp3", expectedBytes = payload.size.toLong())),
    )
    private val generation = 1_700_000_000_000L

    @Test
    fun sameTickReplacementAndPausedSnapshotSurviveReopen() = runBlocking {
        RustParsers.loadOrThrow()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "com.raven.app.core.media.test")
        val root = File(context.filesDir, "file-transition")
        check(!root.exists() || root.deleteRecursively())
        check(root.mkdir())
        val source = object : FileDownloadSource {
            override fun supports(kind: DownloadKind) = kind == DownloadKind.AUDIO
            override suspend fun fetch(siteId: SiteId, unit: FileUnit, target: File): Boolean =
                error("Offline task attempted a transfer")
        }
        val id = "${spec.siteId.value}:${spec.mediaId}"
        try {
            withDatabase(root, fresh = true) { storage, rows, scope ->
                val engine = FileDownloadEngine(
                    storage, rows, scope, listOf(source), clockMs = { generation }, networkAllowed = { false },
                )
                val old = engine.enqueue(spec)
                val latest = engine.enqueue(spec.copy(title = "replacement"))
                assertTrue(latest.createdAt > old.createdAt)
                assertFalse(rows.updateFileRun(old, DownloadStatus.FAILED))
                assertFalse(rows.transitionFile(old, status = DownloadStatus.FAILED))
                engine.pause(id)
                assertFalse(rows.transitionFile(latest, status = DownloadStatus.QUEUED))
                assertEquals(DownloadStatus.PAUSED, rows.getById(id)?.status)
            }
            withDatabase(root, fresh = false) { storage, rows, scope ->
                val saved = checkNotNull(rows.getById(id))
                assertEquals("replacement", saved.title)
                assertEquals(generation + 1L, saved.createdAt)
                assertEquals(DownloadStatus.PAUSED, saved.status)
                val engine = FileDownloadEngine(storage, rows, scope, listOf(source), networkAllowed = { false })
                assertTrue(engine.resume(id))
                assertEquals(DownloadStatus.QUEUED, rows.getById(id)?.status)
                engine.delete(id)
                assertNull(rows.getById(id))
                assertFalse(rows.transitionFile(saved, status = DownloadStatus.FAILED))
            }
        } finally {
            check(root.deleteRecursively())
        }
    }

    @Test
    fun recoverAtFileCheckpoints() = runBlocking {
        RustParsers.loadOrThrow()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "com.raven.app.core.media.test")
        val arguments = InstrumentationRegistry.getArguments()
        val mode = arguments.getString("recoveryMode", "local")
        val stages = if (mode == "local") Checkpoint.entries else {
            require(mode == "interrupt" || mode == "recover")
            listOf(Checkpoint.valueOf(requireNotNull(arguments.getString("checkpoint"))))
        }
        for (stage in stages) {
            val root = context.filesDir.resolve("restart-${stage.name}")
            val marker = root.resolve("checkpoint")
            if (mode != "recover") {
                check(!root.exists() || root.deleteRecursively())
                check(root.mkdir())
                interrupt(root, stage, marker.takeIf { mode == "interrupt" })
            } else {
                assertTrue(marker.readText().toInt() != Process.myPid())
            }
            recover(root, stage)
            check(root.deleteRecursively())
        }
    }

    private suspend fun interrupt(root: File, stage: Checkpoint, marker: File?) {
        val reached = CompletableDeferred<Unit>()
        val allowed = AtomicBoolean(false)
        val source = object : FileDownloadSource {
            override fun supports(kind: DownloadKind) = kind == DownloadKind.AUDIO
            override suspend fun fetch(siteId: SiteId, unit: FileUnit, target: File): Boolean {
                val part = staged(target)
                part.writeBytes(if (stage == Checkpoint.HALF) payload.copyOf(payload.size / 2) else payload)
                if (stage != Checkpoint.HALF) verifyBytes(part)
                if (stage == Checkpoint.PUBLISHED) AtomicFiles.publish(part, target)
                reached.complete(Unit)
                awaitCancellation()
            }
        }
        withDatabase(root, fresh = true) { storage, rows, scope ->
            val engine = FileDownloadEngine(
                storage, rows, scope, listOf(source), networkAllowed = allowed::get, clockMs = { generation },
            )
            val paused = engine.enqueue(spec.copy(mediaId = "paused"))
            engine.pause(paused.id)
            val removed = engine.enqueue(spec.copy(mediaId = "deleted"))
            engine.delete(removed.id)
            val row = engine.enqueue(spec)
            allowed.set(true)
            engine.onNetworkChanged(true)
            withTimeout(10_000) { reached.await() }
            assertEquals(DownloadStatus.DOWNLOADING, rows.getById(row.id)?.status)
            assertEquals(DownloadStatus.PAUSED, rows.getById(paused.id)?.status)
            assertNull(rows.getById(removed.id))
            if (marker != null) {
                AtomicFiles.writeText(marker, Process.myPid().toString())
                withTimeout(90_000) { awaitCancellation() }
            }
        }
    }

    private suspend fun recover(root: File, stage: Checkpoint) {
        val fetches = AtomicInteger()
        val completions = AtomicInteger()
        val source = object : FileDownloadSource {
            override fun supports(kind: DownloadKind) = kind == DownloadKind.AUDIO
            override suspend fun fetch(siteId: SiteId, unit: FileUnit, target: File): Boolean {
                check(fetches.incrementAndGet() == 1)
                val part = staged(target)
                val expected = if (stage == Checkpoint.HALF) payload.size / 2 else payload.size
                assertEquals(expected.toLong(), part.length())
                part.writeBytes(payload)
                verifyBytes(part)
                AtomicFiles.publish(part, target)
                return true
            }
        }
        withDatabase(root, fresh = false) { storage, rows, scope ->
            val engine = FileDownloadEngine(storage, rows, scope, listOf(source), onCompleted = { completions.incrementAndGet() })
            val id = engine.downloadId(spec)
            val paused = engine.downloadId(spec.copy(mediaId = "paused"))
            val deleted = engine.downloadId(spec.copy(mediaId = "deleted"))
            assertEquals(generation, rows.getById(id)?.createdAt)
            assertEquals(DownloadStatus.DOWNLOADING, rows.getById(id)?.status)
            withTimeout(15_000) {
                coroutineScope {
                    List(4) { index ->
                        async(Dispatchers.IO) {
                            if (index == 0) engine.onNetworkChanged(true) else engine.resumeFromWakeup(id, true)
                        }
                    }.awaitAll()
                }
                scope.coroutineContext.job.children.toList().joinAll()
            }
            val row = requireNotNull(rows.getById(id))
            assertEquals(DownloadStatus.COMPLETED, row.status)
            assertEquals(generation, row.createdAt)
            assertEquals(1, row.completedUnits)
            assertEquals(payload.size.toLong(), row.downloadedBytes)
            assertEquals(if (stage == Checkpoint.PUBLISHED) 0 else 1, fetches.get())
            assertEquals(1, completions.get())
            assertEquals(DownloadStatus.PAUSED, rows.getById(paused)?.status)
            assertNull(rows.getById(deleted))
            assertEquals(setOf(id, paused), rows.observeAll().first().map { it.id }.toSet())
            val file = File(requireNotNull(row.localPath), spec.units.single().fileName)
            assertFalse(staged(file).exists())
            verifyBytes(file)
        }
    }

    private suspend fun withDatabase(
        root: File,
        fresh: Boolean,
        test: suspend (StorageRootManager, DownloadStateRepository, CoroutineScope) -> Unit,
    ) {
        val database = root.resolve("raven.db")
        assertEquals(!fresh, database.isFile)
        NativeSqliteConnection.openForCutover(database.absolutePath).use { connection ->
            assertEquals(if (fresh) "created" else "up_to_date", connection.bootstrapSchema())
            val rows = DownloadStateRepository(transactionRunner = RustConnectionTransactionRunner(connection))
            assertTrue(rows.supportsFileExecutor)
            val offline = root.resolve("offline")
            if (fresh) check(offline.mkdir()) else assertTrue(offline.isDirectory)
            val storage = StorageRootManager(null, null, privateRootOverride = offline)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                test(storage, rows, scope)
            } finally {
                scope.coroutineContext.job.cancelAndJoin()
            }
            assertEquals("ok", connection.integrityCheck())
        }
    }

    private fun staged(target: File) = File(target.parentFile, ".raven-${StorageRootManager.sha256Hex(target.name)}.part")

    private fun verifyBytes(file: File) {
        val digest = MessageDigest.getInstance("SHA-256")
        assertArrayEquals(digest.digest(payload), digest.digest(file.readBytes()))
    }
}
