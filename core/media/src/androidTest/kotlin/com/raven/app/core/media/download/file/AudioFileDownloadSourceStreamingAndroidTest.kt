package com.raven.app.core.media.download.file

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raven.app.core.media.playback.MediaTransportDataSourceFactory
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import com.raven.app.core.network.RavenHttpClient
import java.net.InetAddress
import java.net.ServerSocket
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AudioFileDownloadSourceStreamingAndroidTest {
    @get:Rule
    val temp = TemporaryFolder()

    private suspend fun withServer(
        handler: (java.io.OutputStream) -> Unit,
        block: suspend (baseUrl: String, client: RavenHttpClient) -> Unit,
    ) {
        val server = ServerSocket(0, 4, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        val thread = Thread {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    socket.use { s ->
                        val reader = s.getInputStream().bufferedReader()
                        while (!reader.readLine().isNullOrEmpty()) {}
                        handler(s.getOutputStream())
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
        val part = File(dir, "01.mp3.part")

        var calls = 0
        withServer(
            handler = { out ->
                calls++
                out.write("HTTP/1.1 200 OK\r\nContent-Length: 4096\r\nConnection: close\r\n\r\nfirst-audio-chunk".toByteArray())
                out.flush()
            },
        ) { baseUrl, client ->
            val failingFactory = MediaTransportDataSourceFactory(client) { SiteRegistry(emptyList()) }
            val ok = AudioFileDownloadSource(failingFactory).fetch(
                SiteId.ASMR100,
                FileUnit("t1", "01.mp3", url = "$baseUrl/01.mp3"),
                target,
            )
            assertFalse(ok)
            assertEquals(1, calls)
            assertFalse("part file must be cleaned up on failure", part.exists())
            assertFalse("target file must not exist on failure", target.exists())
        }

        val cancelTarget = File(dir, "02.mp3")
        val cancelPart = File(dir, "02.mp3.part")
        val latch = java.util.concurrent.CountDownLatch(1)
        withServer(
            handler = { out ->
                out.write("HTTP/1.1 200 OK\r\nContent-Length: 4096\r\nConnection: close\r\n\r\nfirst-chunk".toByteArray())
                out.flush()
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
                kotlinx.coroutines.delay(150L)
                deferred.cancel()
                val cancelled = runCatching { deferred.await() }.exceptionOrNull()
                assertTrue(cancelled is CancellationException)
                assertFalse("part file must be cleaned up on cancel", cancelPart.exists())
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
        val part = File(dir, "01.mp3.part")
        part.writeText("stale-prefix-bytes")
        val payload = "clean-full-audio-payload".toByteArray()
        withServer(
            handler = { out ->
                out.write("HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(payload)
                out.flush()
            },
        ) { baseUrl, client ->
            val factory = MediaTransportDataSourceFactory(client) { SiteRegistry(emptyList()) }
            val ok = AudioFileDownloadSource(factory).fetch(
                SiteId.ASMR100,
                FileUnit("t1", "01.mp3", url = "$baseUrl/01.mp3"),
                target,
            )
            assertTrue(ok)
            assertEquals(payload.decodeToString(), target.readText())
            assertFalse("part file must be cleaned up after publish", part.exists())
        }
    }
}
