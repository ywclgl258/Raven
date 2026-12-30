package com.raven.app.core.media.download.file

import android.os.Bundle
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.playback.MediaTransportDataSourceFactory
import com.raven.app.core.media.reader.GalleryStorageException
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.RavenHttpClient
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AudioFileDownloadSourceStreamingAndroidTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Before
    fun loadNativeTransport() = RustParsers.loadOrThrow()

    private suspend fun withServer(
        port: Int = 0,
        handler: (java.io.OutputStream, String?) -> Unit,
        block: suspend (baseUrl: String, client: RavenHttpClient) -> Unit,
    ) {
        val server = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port), 4)
        }
        val thread = Thread {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    socket.use { s ->
                        val reader = s.getInputStream().bufferedReader()
                        val range = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }
                            .toList().firstOrNull { it.startsWith("Range:", ignoreCase = true) }
                        handler(s.getOutputStream(), range?.substringAfter(':')?.trim())
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            block("http://127.0.0.1:${server.localPort}", RavenHttpClient())
        } finally {
            runCatching { server.close() }
            thread.join(1_000)
        }
    }

    /** The HTTP server is in the same disposable process. Rebind the original loopback
     * port after a force-stop so both the source and response URL remain identical. */
    @Test
    fun resumeAcrossProcessDeath() = runBlocking {
        val mode = InstrumentationRegistry.getArguments().getString("recoveryMode", "local")
        require(mode in listOf("local", "interrupt", "recover"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "com.raven.app.core.media.test")
        val root = context.filesDir.resolve("restart-HTTP")
        val pid = root.resolve("checkpoint")
        val port = root.resolve("port")
        val target = root.resolve("01.mp3")
        val payload = ByteArray(600_000) { (it % 239).toByte() }
        val part = root.resolve(".raven-${StorageRootManager.sha256Hex(target.name)}.part")

        fun clientSource(client: RavenHttpClient) =
            AudioFileDownloadSource(MediaTransportDataSourceFactory(client) { SiteRegistry(emptyList()) })

        fun offset(unit: FileUnit) = checkNotNull(RustParsers.request(851, {
            text(part.absolutePath)
            text(unit.url)
            long(payload.size.toLong())
        }) { long() })

        if (mode != "recover") {
            check(!root.exists() || root.deleteRecursively())
            check(root.mkdir())
            target.writeText("previous")
            val release = java.util.concurrent.CountDownLatch(1)
            withServer(handler = { out, _ ->
                out.write((
                    "HTTP/1.1 200 OK\r\nETag: \"stable\"\r\nContent-Length: ${payload.size}\r\n" +
                        "Connection: close\r\n\r\n"
                ).toByteArray())
                out.write(payload, 0, payload.size / 2)
                out.flush()
                release.await(60, java.util.concurrent.TimeUnit.SECONDS)
            }) { baseUrl, client ->
                port.writeText(baseUrl.substringAfterLast(':'))
                val unit = FileUnit("1", target.name, "$baseUrl/track", expectedBytes = payload.size.toLong())
                val job = async(Dispatchers.IO) { clientSource(client).fetch(SiteId.ASMR100, unit, target) }
                try {
                    withTimeout(12_000) {
                        while (offset(unit) == 0L) delay(25)
                    }
                    assertEquals("previous", target.readText())
                    pid.writeText(Process.myPid().toString())
                    if (mode == "interrupt") {
                        withTimeout(45_000) { job.await() }
                        error("Transfer completed before process stop")
                    }
                } finally {
                    job.cancelAndJoin()
                    release.countDown()
                }
            }
        } else {
            check(pid.readText().toInt() != Process.myPid())
        }
        assertEquals("previous", target.readText())
        val requests = java.util.concurrent.CopyOnWriteArrayList<String?>()
        withServer(port = port.readText().toInt(), handler = { out, range ->
            requests.add(range)
            val start = range?.removePrefix("bytes=")?.removeSuffix("-")?.toIntOrNull() ?: 0
            val count = payload.size - start
            out.write((
                "HTTP/1.1 206 Partial Content\r\nETag: \"stable\"\r\nContent-Length: $count\r\n" +
                    "Content-Range: bytes $start-${payload.lastIndex}/${payload.size}\r\nConnection: close\r\n\r\n"
            ).toByteArray())
            out.write(payload, start, count)
            out.flush()
        }) { baseUrl, client ->
            val unit = FileUnit("1", target.name, "$baseUrl/track", expectedBytes = payload.size.toLong())
            val start = offset(unit)
            check(start in 1L..payload.size / 2L)
            assertTrue(clientSource(client).fetch(SiteId.ASMR100, unit, target))
            assertEquals(listOf("bytes=$start-"), requests.toList())
            assertArrayEquals(payload, target.readBytes())
            assertFalse(root.listFiles().orEmpty().any { it.name.endsWith(".part") })
            InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
                putString("ravenTransfer", "${pid.readText()}/${Process.myPid()}/$start/${payload.size}")
            })
        }
        check(root.deleteRecursively())
    }

    @Test
    fun interruptedOrCancelledAudioStreamLeavesZeroPartOrTargetFiles() = runBlocking {
        val dir = temp.newFolder("audio")
        val target = File(dir, "01.mp3")

        var calls = 0
        withServer(
            handler = { out, _ ->
                calls++
                out.write("HTTP/1.1 200 OK\r\nContent-Length: 4096\r\nConnection: close\r\n\r\nfirst-audio-chunk".toByteArray())
                out.flush()
            },
        ) { baseUrl, client ->
            val failingFactory = MediaTransportDataSourceFactory(client) { SiteRegistry(emptyList()) }
            try {
                AudioFileDownloadSource(failingFactory).fetch(
                    SiteId.ASMR100,
                    FileUnit("t1", "01.mp3", url = "$baseUrl/01.mp3"),
                    target,
                )
                error("Truncated audio must fail")
            } catch (expected: SiteException.Network) {
                assertTrue(dir.listFiles().orEmpty().isEmpty())
            }
            assertEquals(1, calls)
            assertFalse("target file must not exist on failure", target.exists())
        }

        val cancelTarget = File(dir, "02.mp3")
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val latch = java.util.concurrent.CountDownLatch(1)
        withServer(
            handler = { out, _ ->
                out.write("HTTP/1.1 200 OK\r\nContent-Length: 4096\r\nConnection: close\r\n\r\nfirst-chunk".toByteArray())
                out.flush()
                started.complete(Unit)
                latch.await(5L, java.util.concurrent.TimeUnit.SECONDS)
            },
        ) { baseUrl, client ->
            val cancellingFactory = MediaTransportDataSourceFactory(client) { SiteRegistry(emptyList()) }
            val deferred = async(Dispatchers.IO) {
                AudioFileDownloadSource(cancellingFactory).fetch(
                    SiteId.ASMR100,
                    FileUnit("t2", "02.mp3", url = "$baseUrl/02.mp3"),
                    cancelTarget,
                )
            }
            try {
                kotlinx.coroutines.withTimeout(5_000L) { started.await() }
                deferred.cancel()
                val cancelled = runCatching { deferred.await() }.exceptionOrNull()
                assertTrue(cancelled is CancellationException)
                assertFalse("part file must be cleaned up on cancel", dir.listFiles().orEmpty().any { it.name.endsWith(".part") })
                assertFalse("target file must not exist on cancel", cancelTarget.exists())
            } finally {
                latch.countDown()
            }
        }
    }

    @Test
    fun range_ignored_restarts_without_append() = resumeInterruptedTransfer(changedEtag = false)

    @Test
    fun changed_etag_on_valid_range_discards_old_prefix_and_requests_whole_file() =
        resumeInterruptedTransfer(changedEtag = true)

    private fun resumeInterruptedTransfer(changedEtag: Boolean) = runBlocking {
        val dir = temp.newFolder("audio-resume")
        val target = File(dir, "01.mp3")
        val payload = if (changedEtag) ByteArray(190_000) { (it * 31).toByte() } else "clean-full-audio-payload".toByteArray()
        val requests = java.util.concurrent.CopyOnWriteArrayList<String?>()
        withServer(
            handler = { out, range ->
                requests.add(range)
                if (requests.size == 1) {
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 190000\r\nETag: \"old\"\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(ByteArray(95_000) { 42 })
                } else if (changedEtag && range != null) {
                    val start = range.removePrefix("bytes=").removeSuffix("-").toInt()
                    val count = payload.size - start
                    out.write((
                        "HTTP/1.1 206 Partial Content\r\nETag: \"new\"\r\nContent-Length: $count\r\n" +
                            "Content-Range: bytes $start-${payload.lastIndex}/${payload.size}\r\nConnection: close\r\n\r\n"
                    ).toByteArray())
                    out.write(payload, start, count)
                } else {
                    out.write("HTTP/1.1 200 OK\r\nETag: \"new\"\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(payload)
                }
                out.flush()
            },
        ) { baseUrl, client ->
            val source = AudioFileDownloadSource(MediaTransportDataSourceFactory(client) { SiteRegistry(emptyList()) })
            val unit = FileUnit("t1", "01.mp3", url = "$baseUrl/01.mp3")
            try {
                source.fetch(SiteId.ASMR100, unit, target)
                error("Partial download published")
            } catch (expected: SiteException.Network) {
                assertFalse(target.exists())
            }
            val part = dir.listFiles().orEmpty().single { it.name.endsWith(".part") && !it.name.endsWith(".resume.part") }
            val offset = part.length()
            assertTrue(offset in 1L..95_000L)
            assertTrue(source.fetch(SiteId.ASMR100, unit, target))
            val resumed = listOf(null, "bytes=$offset-")
            assertEquals(if (changedEtag) resumed + listOf(null) else resumed, requests.toList())
            assertArrayEquals(payload, target.readBytes())
            assertEquals(listOf(target), dir.listFiles().orEmpty().toList())
        }
    }

    @Test
    fun temporary_directory_permission_loss_preserves_target_until_retry() = runBlocking {
        val dir = temp.newFolder("audio-permission")
        val target = File(dir, "01.mp3").apply { writeText("previous") }
        val payload = "replacement".toByteArray()
        withServer(
            handler = { out, _ ->
                out.write("HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(payload)
                out.flush()
            },
        ) { baseUrl, client ->
            val source = AudioFileDownloadSource(MediaTransportDataSourceFactory(client) { SiteRegistry(emptyList()) })
            val unit = FileUnit("t1", target.name, url = "$baseUrl/01.mp3", expectedBytes = payload.size.toLong())
            assertTrue(dir.setWritable(false, false))
            try {
                assertFalse(dir.canWrite())
                source.fetch(SiteId.ASMR100, unit, target)
                error("Storage permission loss must prevent publication")
            } catch (expected: GalleryStorageException) {
                assertEquals("previous", target.readText())
                assertEquals(listOf(target), dir.listFiles().orEmpty().toList())
            } finally {
                assertTrue(dir.setWritable(true, true))
            }
            assertTrue(source.fetch(SiteId.ASMR100, unit, target))
            assertArrayEquals(payload, target.readBytes())
            assertEquals(listOf(target), dir.listFiles().orEmpty().toList())
        }
    }
}
