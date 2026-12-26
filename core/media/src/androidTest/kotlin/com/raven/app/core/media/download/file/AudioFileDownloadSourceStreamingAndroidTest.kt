package com.raven.app.core.media.download.file

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.playback.MediaTransportDataSourceFactory
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.RavenHttpClient
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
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
        handler: (java.io.OutputStream, String?) -> Unit,
        block: suspend (baseUrl: String, client: RavenHttpClient) -> Unit,
    ) {
        val server = ServerSocket(0, 4, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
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
    fun range_ignored_restarts_without_append() = runBlocking {
        val dir = temp.newFolder("audio-range-ignored")
        val target = File(dir, "01.mp3")
        val payload = "clean-full-audio-payload".toByteArray()
        val requests = java.util.concurrent.CopyOnWriteArrayList<String?>()
        withServer(
            handler = { out, range ->
                requests.add(range)
                if (requests.size == 1) {
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 190000\r\nETag: \"old\"\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(ByteArray(95_000) { 42 })
                } else {
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray())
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
            assertEquals(listOf(null, "bytes=$offset-"), requests.toList())
            assertEquals(payload.decodeToString(), target.readText())
            assertEquals(listOf(target), dir.listFiles().orEmpty().toList())
        }
    }
}
