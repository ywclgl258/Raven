package com.raven.app.shared.bridge

import android.database.sqlite.SQLiteDatabase
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith

/** A disk fixture from an interrupted writer. Never contacts a site or touches either app. */
@RunWith(AndroidJUnit4::class)
class AudioQueueTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val root = File(context.cacheDir, "native-audio-queue")
    private val file = root.resolve("queue.db")
    private val site = "asmr100"
    private val media = "RJ01234567"
    private val id = "audio-v2-${hash("$site\u0000$media".toByteArray())}"
    private val folder = root.resolve("audio-downloads/$site/${hash(media.toByteArray())}")

    private fun hash(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun open() = RavenCoreBridge.open(file.absolutePath).also { it.configureAudioDownloads(root.absolutePath) }

    private fun update(sql: String, vararg args: Any) {
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL(sql, args)
        }
    }

    @Test
    fun recoverAudioQueue() = runBlocking {
        val phase = InstrumentationRegistry.getArguments().getString("audioPhase")
        instrumentation.sendStatus(2, Bundle().apply { putInt("audioPid", Process.myPid()) })
        if (phase != "reopen") {
            check(!root.exists() || root.deleteRecursively())
            check(root.mkdir())
            open().use { bridge ->
                val item = LibraryDownloadModel(
                    "old", site, media, "Album", "AUDIO", "RUNNING", 0.5f, false, "PRIVATE", 32L, null,
                )
                bridge.saveLibraryDownload(item)
                check(bridge.pendingAudioDownloads().isEmpty())
                check(runCatching { bridge.saveLibraryDownload(item.copy(id = id)) }.isFailure)
            }
            // Deliberately use only this test's private SQLite file to simulate a terminated writer.
            update("UPDATE download_items SET id=?,quality=?,total_units=2,completed_units=1", id, "0".repeat(64))
            open().use { bridge ->
                check(bridge.pendingAudioDownloads().single().id == id)
                val scheduled = Channel<Pair<String, Long>>()
                val finished = Channel<Unit>()
                repeat(2) {
                    val watch = launch(start = CoroutineStart.UNDISPATCHED) {
                        bridge.scheduleFileDownloads { key, delay ->
                            scheduled.send(key to delay)
                            finished.receive()
                        }
                    }
                    try {
                        check(withTimeout(5_000) { scheduled.receive() } == (id to 0L))
                        bridge.changeDownloadStatus(id, "PAUSED", 0f)
                        check(bridge.handleFileWakeup(id) { throw AssertionError("paused worker ran") })
                        bridge.changeDownloadStatus(id, "QUEUED", 0f)
                        check(scheduled.tryReceive().isFailure)
                        withTimeout(5_000) {
                            finished.send(Unit)
                            check(scheduled.receive() == (id to 0L))
                        }
                    } finally {
                        withTimeout(5_000) { watch.cancelAndJoin() }
                    }
                }
                bridge.changeDownloadStatus(id, "PAUSED", 0f)
                check(bridge.pendingAudioDownloads().isEmpty())
                check(bridge.handleFileWakeup(id) { throw AssertionError("paused job loaded a plugin") })
            }
            update("UPDATE download_items SET status='RETRY_WAIT',retry_at_epoch_ms=?", System.currentTimeMillis() + 60_000)
            open().use { bridge ->
                check(!bridge.handleFileWakeup(id) { throw AssertionError("retry is not due") })
                check(bridge.pendingAudioDownloads().single().delayMs > 0)
            }
            // Advance only this fixture's stored deadline. Pausing must not bypass Retry-After.
            update("UPDATE download_items SET retry_at_epoch_ms=? WHERE id=?", 1L, id)
            open().use { bridge ->
                check(bridge.pendingAudioDownloads().single().delayMs == 0L)
                bridge.changeDownloadStatus(id, "PAUSED", 0f)
            }
        }
        if (phase != "write") {
            try {
                open().use { bridge ->
                    check(bridge.pendingAudioDownloads().isEmpty())
                    check(bridge.listLibraryDownloads().single().status == "PAUSED")
                    bridge.changeDownloadStatus(id, "RUNNING", 0f)
                    bridge.setSiteHidden(site, true)
                    check(bridge.pendingAudioDownloads().isEmpty())
                    check(bridge.handleFileWakeup(id) { throw AssertionError("hidden job loaded a plugin") })
                    check(bridge.handleFileWakeup("missing") { throw AssertionError("stale wakeup loaded a plugin") })
                    bridge.setSiteHidden(site, false)
                    val job = bridge.pendingAudioDownloads().single()
                    check(job.delayMs == 0L && job.siteId == site)
                    try {
                        bridge.handleFileWakeup(id) { throw CancellationException("stopped") }
                        error("lost cancellation")
                    } catch (cancelled: CancellationException) {
                        check(cancelled.message == "stopped")
                    }
                    check(bridge.pendingAudioDownloads().size == 1)
                    check(bridge.handleFileWakeup(id) { error("unavailable guest") })
                    check(bridge.listLibraryDownloads().single().status == "FAILED")
                    bridge.changeDownloadStatus(id, "QUEUED", 0f)
                    check(bridge.listLibraryDownloads().single().progress == 0.5f)
                    check(bridge.pendingAudioDownloads().single().id == id)
                }
                verifyOfflineTracks()
            } finally {
                check(root.deleteRecursively())
            }
        }
    }

    private fun verifyOfflineTracks() {
        check(folder.mkdirs())
        val keys = listOf("1".repeat(64), "2".repeat(64))
        val units = keys.mapIndexed { index, key ->
            val name = "000${index + 1}.wav"
            val bytes = silentPcm(8000 * (index + 1))
            folder.resolve(name).writeBytes(bytes)
            JSONObject().put("file_name", name).put("label", "Track ${index + 1}").put("key", key)
                .put("completed", true).put("downloaded_bytes", bytes.size).put("sha256", hash(bytes))
        }
        val manifest = JSONObject().put("site_id", site).put("media_id", media).put("title", "Album")
            .put("kind", "AUDIO").put("units", JSONArray(units))
        folder.resolve("raven-download.json").writeText(manifest.toString())
        update(
            "UPDATE download_items SET status='COMPLETED',local_path=?,completed_units=2,quality=?",
            folder.absolutePath, hash(keys.joinToString("").toByteArray()),
        )
        update("INSERT INTO smart_shelves VALUES(?,?,'OFFLINE_UNSEEN','AUDIO',NULL,0,1,'')", "old", "离线未听")
        open().use { bridge ->
            check(bridge.pendingAudioDownloads().isEmpty())
            val snapshot = bridge.librarySnapshot()
            check(snapshot.favorites.isEmpty() && snapshot.stats.favoriteCount == 0)
            val key = ShelfItemKey(site, "AUDIO", media)
            val rule = snapshot.smartShelves.single()
            check(rule.matches == setOf(key) && rule.downloadIds == mapOf(key to id))
            bridge.setSiteHidden(site, true)
            val hidden = bridge.librarySnapshot().smartShelves.single()
            check(hidden.matches.isEmpty() && hidden.downloadIds.isEmpty())
            check(runCatching { bridge.openDownload(id) }.isFailure)
            bridge.setSiteHidden(site, false)
            bridge.openDownload(rule.downloadIds.getValue(key)).use { work ->
                check(work.route == WorkRoute.LOCAL_PLAYER && work.audioTracks.size == 2)
                check(work.url == work.audioTracks.first().url)
                work.audioTracks.forEachIndexed { index, track ->
                    val reader = MediaMetadataRetriever()
                    try {
                        reader.setDataSource(context, Uri.parse(track.url))
                        val duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        check(duration?.toLong() == (index + 1) * 1000L)
                    } finally {
                        reader.release()
                    }
                }
            }
            check(folder.resolve("0002.wav").delete())
            check(runCatching { bridge.openDownload(id) }.isFailure)
        }
    }

    private fun silentPcm(samples: Int): ByteArray = ByteBuffer.allocate(44 + samples * 2)
        .order(ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt(36 + samples * 2)
        .put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(8000)
        .putInt(16000).putShort(2).putShort(16).put("data".toByteArray()).putInt(samples * 2).array()
}
