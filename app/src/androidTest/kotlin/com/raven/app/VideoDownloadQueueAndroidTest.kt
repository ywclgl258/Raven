package com.raven.app

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.media3.database.DatabaseProvider
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.NativeSqliteConnection
import com.raven.app.core.database.RavenDatabase
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.media.download.VideoDownloadEngine
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.playback.LocalSeekPreviewDecoder
import com.raven.app.core.media.playback.MediaTransportDataSourceFactory
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.VideoSource
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import com.raven.app.core.network.RavenHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoDownloadQueueAndroidTest {
    @Test
    fun repairingCompletedIndexEntryPreservesRecordAndRequeuesSameId() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = context.cacheDir.resolve("video-repair-${UUID.randomUUID()}").apply { check(mkdir()) }
        val index = object : SQLiteOpenHelper(context, null, null, 1), DatabaseProvider {
            override fun onCreate(db: SQLiteDatabase) = Unit
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val db = Room.inMemoryDatabaseBuilder(context, RavenDatabase::class.java).build()
        val repository = DownloadStateRepository(db.downloadItemDao(), transactionRunner = TestRoomTransactionRunner(db))
        val id = "r34v:repair:test"
        val url = "https://video.example/repair.mp4"
        val nativeUrl = "https://video.example/site-file.mp4"
        val entered = CompletableDeferred<Unit>()
        val refreshed = CompletableDeferred<Unit>()
        val plugin = object : SitePlugin {
            override val descriptor = SiteDescriptor(SiteId.R34V, "Test", primaryKind = MediaKind.VIDEO, defaultHost = "video.example")
            override val videoSource = object : VideoSource {
                override suspend fun loadVideoDetail(url: String): VideoDetail = error("unused")
                override suspend fun refreshDownloadStreams(url: String): List<VideoStream> {
                    entered.complete(Unit)
                    refreshed.await()
                    return listOf(VideoStream("test", "test", url), VideoStream("test", "test", nativeUrl, isSiteDownload = true))
                }
            }
        }
        val registry = SiteRegistry(listOf(plugin))
        val transport = MediaTransportDataSourceFactory(RavenHttpClient()) { registry }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val storage = StorageRootManager(context = null, settingsDataStore = null, privateRootOverride = root)
        val caches = DownloadCaches(context, storage, transport, scope, databaseProvider = index)
        lateinit var engine: VideoDownloadEngine
        var submissions = 0
        val isolatedService = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun startService(service: Intent): ComponentName? {
                check(service.action == DownloadService.ACTION_ADD_DOWNLOAD)
                @Suppress("DEPRECATION")
                val request = requireNotNull(service.getParcelableExtra<DownloadRequest>(DownloadService.KEY_DOWNLOAD_REQUEST))
                engine.manager.addDownload(request, service.getIntExtra(DownloadService.KEY_STOP_REASON, 0))
                submissions++
                return service.component
            }
        }
        engine = VideoDownloadEngine(isolatedService, caches, transport, storage, repository, { registry }, scope)
        try {
            val oldRequest = DownloadRequest.Builder(id, Uri.parse(url)).setCustomCacheKey(id)
                .setData("""{"siteId":"r34v","mediaId":"repair","quality":"test","title":"Repair","url":"$url"}""".toByteArray()).build()
            DefaultDownloadIndex(index).putDownload(Download(oldRequest, Download.STATE_COMPLETED, 1L, 1L, 4096L, 0, 0))
            repository.upsert(DownloadItem(id, SiteId.R34V, "repair", url, "Repair", kind = DownloadKind.VIDEO, status = DownloadStatus.FAILED))
            withContext(Dispatchers.Main) {
                engine.manager.requirements = Requirements(0)
                withTimeout(10_000) { while (!engine.manager.isInitialized) delay(20) }
                engine.manager.pauseDownloads()
            }
            val retry = async { engine.retryFailed(id) }
            withTimeout(10_000) { entered.await() }
            assertEquals(Download.STATE_COMPLETED, engine.manager.downloadIndex.getDownload(id)?.state)
            assertTrue(repository.getById(id) != null)
            refreshed.complete(Unit)
            assertTrue(retry.await())
            withTimeout(10_000) {
                while (engine.manager.downloadIndex.getDownload(id)?.state != Download.STATE_STOPPED) delay(20)
            }
            assertEquals(1, submissions)
            assertEquals(0L, engine.generationGuard.currentGeneration(id))
            assertTrue(repository.getById(id) != null)

            val roomOnlyId = "r34v:room-only:test"
            repository.upsert(
                DownloadItem(
                    roomOnlyId, SiteId.R34V, "room-only", url, "Room only", kind = DownloadKind.VIDEO,
                    status = DownloadStatus.FAILED, quality = "test", isSiteDownload = true,
                ),
            )
            assertTrue(engine.retryFailed(roomOnlyId))
            withTimeout(10_000) {
                while (engine.manager.downloadIndex.getDownload(roomOnlyId)?.state != Download.STATE_STOPPED) delay(20)
            }
            assertEquals(nativeUrl, engine.manager.downloadIndex.getDownload(roomOnlyId)?.request?.uri.toString())
            assertEquals(true, repository.getById(roomOnlyId)?.isSiteDownload)
        } finally {
            refreshed.complete(Unit)
            withContext(NonCancellable + Dispatchers.Main) { engine.manager.release() }
            engine.shutdown()
            scope.coroutineContext[Job]?.cancelAndJoin()
            caches.close()
            db.close()
            index.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun movingAndPromotingWaitingVideosChangesWhichDownloadActuallyStarts() = verifyQueueRestart(useRust = false)

    @Test
    fun rustQueueAndMedia3ReopenInPriorityOrderWithoutResumingManualPauses() = verifyQueueRestart(useRust = true)

    private class QueueDatabase(val repository: DownloadStateRepository, val close: () -> Unit)

    private fun verifyQueueRestart(useRust: Boolean) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val payload = InstrumentationRegistry.getInstrumentation().context.assets.open("player-viewport.mp4").use { it.readBytes() }
        val root = context.cacheDir.resolve("video-queue-${UUID.randomUUID()}").apply { check(mkdir()) }
        val databaseName = "${root.name}.db"
        fun openDatabase(): QueueDatabase {
            if (useRust) {
                val file = root.resolve("raven.db")
                val existing = file.isFile
                val connection = NativeSqliteConnection.openForCutover(file.absolutePath)
                assertEquals(if (existing) "up_to_date" else "created", connection.bootstrapSchema())
                val runner = RustConnectionTransactionRunner(connection)
                return QueueDatabase(DownloadStateRepository(transactionRunner = runner), connection::close)
            }
            val room = Room.databaseBuilder(context, RavenDatabase::class.java, databaseName).build()
            val rows = DownloadStateRepository(room.downloadItemDao(), transactionRunner = TestRoomTransactionRunner(room))
            return QueueDatabase(rows, room::close)
        }
        var db = openDatabase()
        var repository = db.repository
        val index = object : SQLiteOpenHelper(context, root.resolve("media3.db").path, null, 1), DatabaseProvider {
            override fun onCreate(db: SQLiteDatabase) = Unit
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val first = CountDownLatch(1)
        val second = CountDownLatch(1)
        val third = CountDownLatch(1)
        val served = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val server = ControlledLoopback.socket(backlog = 8)
        val serverThread = Thread {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                Thread {
                    runCatching {
                        socket.use { s ->
                            val reader = s.getInputStream().bufferedReader()
                            val path = reader.readLine()?.split(' ')?.getOrNull(1).orEmpty()
                            served.add(path)
                            reader.lineSequence().firstOrNull(String::isEmpty)
                            val gate = when (path) {
                                "/active-1" -> first
                                "/active-2" -> second
                                "/C" -> third
                                else -> null
                            }
                            check(gate == null || gate.await(25, TimeUnit.SECONDS))
                            val out = s.getOutputStream()
                            out.write("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            out.write(payload)
                            out.flush()
                        }
                    }
                }.apply { isDaemon = true; start() }
            }
        }.apply { isDaemon = true; start() }
        val client = RavenHttpClient()
        var scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val registry = SiteRegistry(emptyList())
        val transport = MediaTransportDataSourceFactory(client) { registry }
        val storage = StorageRootManager(context = null, settingsDataStore = null, privateRootOverride = root)
        var caches = DownloadCaches(context, storage, transport, scope, databaseProvider = index)
        var engine = VideoDownloadEngine(context, caches, transport, storage, repository, { registry }, scope)

        fun request(id: String) = DownloadRequest.Builder(id, Uri.parse("http://127.0.0.1:${server.localPort}/$id"))
            .setCustomCacheKey(id)
            .setData("""{"siteId":"r34v","mediaId":"$id","title":"$id","url":"https://raven-queue.example/$id","quality":"test"}""".toByteArray())
            .build()

        suspend fun await(assertion: suspend () -> Boolean) {
            withTimeout(15_000) { while (!assertion()) delay(20) }
        }

        try {
            withContext(Dispatchers.Main) {
                engine.manager.requirements = Requirements(0)
            }
            await { withContext(Dispatchers.Main) { engine.manager.isInitialized && !engine.manager.downloadsPaused } }
            withContext(Dispatchers.Main) {
                engine.manager.addDownload(request("active-1"))
                engine.manager.addDownload(request("active-2"))
            }
            await {
                withContext(Dispatchers.Main) {
                    engine.manager.currentDownloads.count { it.state == Download.STATE_DOWNLOADING } == 2
                }
            }
            withContext(Dispatchers.Main) {
                listOf("A", "B", "C").forEach { engine.manager.addDownload(request(it), 2) }
            }
            await { listOf("A", "B", "C").all { repository.getById(it)?.status == DownloadStatus.QUEUED } }
            engine.movePriority("C", +1)
            engine.movePriority("A", -1)
            engine.prioritize("B")
            engine.prioritize("C")
            assertEquals(listOf("C", "B", "A"), listOf("A", "B", "C")
                .map { requireNotNull(repository.getById(it)) }.sortedByDescending { it.priority }.map { it.id })

            val nextStarted = java.util.concurrent.LinkedBlockingQueue<String>()
            fun observeStarts() {
                engine.manager.addListener(object : androidx.media3.exoplayer.offline.DownloadManager.Listener {
                    // Media3 also reports size and progress updates while a download stays active.
                    private val states = mutableMapOf<String, Int>()

                    override fun onDownloadChanged(
                        downloadManager: androidx.media3.exoplayer.offline.DownloadManager,
                        download: Download,
                        finalException: Exception?,
                    ) {
                        val previous = states.put(download.request.id, download.state)
                        if (previous != download.state && download.state == Download.STATE_DOWNLOADING &&
                            download.request.id in setOf("A", "B", "C")
                        ) {
                            nextStarted.add(download.request.id)
                        }
                    }
                })
            }
            withContext(Dispatchers.Main) { observeStarts() }
            first.countDown()
            assertEquals("C", nextStarted.poll(12, TimeUnit.SECONDS))
            assertEquals(Download.STATE_DOWNLOADING, withContext(Dispatchers.Main) {
                engine.manager.currentDownloads.single { it.request.id == "active-2" }.state
            })

            withContext(Dispatchers.Main) {
                engine.manager.pauseDownloads()
                engine.manager.setStopReason("active-2", VideoDownloadEngine.STOP_REASON_MANUAL_PAUSE)
                engine.manager.setStopReason("C", VideoDownloadEngine.STOP_REASON_MANUAL_PAUSE)
            }
            second.countDown()
            third.countDown()
            await { listOf("active-2", "C").all { repository.getById(it)?.status == DownloadStatus.PAUSED } }
            withContext(Dispatchers.Main) { engine.manager.release() }
            engine.shutdown()
            scope.coroutineContext[Job]?.cancelAndJoin()
            caches.close()
            index.close()
            val beforeRestart = repository.observeAll().first().sortedBy { it.id }
            db.close()

            db = openDatabase()
            repository = db.repository
            assertEquals(beforeRestart, repository.observeAll().first().sortedBy { it.id })
            val reopenedIndex = DefaultDownloadIndex(index)
            for (id in listOf("active-2", "C")) {
                assertEquals(VideoDownloadEngine.STOP_REASON_MANUAL_PAUSE, reopenedIndex.getDownload(id)?.stopReason)
            }
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
            caches = DownloadCaches(context, storage, transport, scope, databaseProvider = index)
            engine = VideoDownloadEngine(context, caches, transport, storage, repository, { registry }, scope)
            nextStarted.clear()
            withContext(Dispatchers.Main) {
                observeStarts()
                engine.manager.requirements = Requirements(0)
            }
            assertEquals("B", nextStarted.poll(12, TimeUnit.SECONDS))
            assertEquals("A", nextStarted.poll(12, TimeUnit.SECONDS))
            await { listOf("A", "B").all { repository.getById(it)?.status == DownloadStatus.COMPLETED } }
            assertTrue("unexpected state transitions: $nextStarted", nextStarted.isEmpty())
            assertEquals(mapOf("/A" to 1, "/B" to 1), served.filter { it == "/A" || it == "/B" }.groupingBy { it }.eachCount())
            for (id in listOf("active-2", "C")) {
                assertEquals(DownloadStatus.PAUSED, repository.getById(id)?.status)
            }
            server.close()
            val digest = MessageDigest.getInstance("SHA-256")
            for (id in listOf("B", "A")) {
                assertEquals(Download.STATE_COMPLETED, reopenedIndex.getDownload(id)?.state)
                requireNotNull(caches.openOfflineMp4MediaDataSource(id)).use { source ->
                    val offline = ByteArray(payload.size)
                    assertEquals(payload.size.toLong(), source.size)
                    assertEquals(payload.size, source.readAt(0, offline, 0, offline.size))
                    assertArrayEquals(digest.digest(payload), digest.digest(offline))
                }
            }
            val decoder = requireNotNull(LocalSeekPreviewDecoder.forOfflineMp4(caches, "B"))
            try {
                requireNotNull(decoder.frameAt(500L)) { "No decodable frame after the server stopped" }.recycle()
            } finally {
                decoder.close()
            }
        } finally {
            withContext(NonCancellable) {
                first.countDown()
                second.countDown()
                third.countDown()
                runCatching { withContext(Dispatchers.Main) { engine.manager.release() } }
                engine.shutdown()
                scope.coroutineContext[Job]?.cancelAndJoin()
                runCatching { caches.close() }
                runCatching { index.close() }
                runCatching { db.close() }
                runCatching { server.close() }
                serverThread.join(1_000)
                context.deleteDatabase(databaseName)
                root.deleteRecursively()
            }
        }
    }
}
