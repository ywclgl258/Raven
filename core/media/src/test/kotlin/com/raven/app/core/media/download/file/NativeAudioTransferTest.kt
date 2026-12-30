package com.raven.app.core.media.download.file

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.RavenHttpClient
import java.io.File
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NativeAudioTransferTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun cancelClosesBlockedNetworkAndPreservesPublishedFile() = runBlocking {
        MockWebServer().use { origin ->
            origin.start(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0)
            origin.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val url = "http://127.0.0.1:" + origin.port + "/stream"
            val unit = FileUnit("cancel", "published.mp3", url)
            val target = temp.newFile(unit.fileName).apply { writeText("old audio") }
            val client = RavenHttpClient(proxy = Proxy.NO_PROXY)
            val download = launch(Dispatchers.IO) {
                downloadAudio(SiteId.ASMR100, unit, target) {
                    client.open(Request.Builder().url(url).build())
                }
            }
            assertTrue(origin.takeRequest(3, TimeUnit.SECONDS) != null)
            withTimeout(3_000) { download.cancelAndJoin() }
            assertEquals("old audio", target.readText())
        }
    }

    @Test
    fun resumesOnlyAnUnchangedRepresentation() = runBlocking {
        val client = RavenHttpClient(proxy = Proxy.NO_PROXY)
        val original = ByteArray(190_000) { (it % 241).toByte() }
        val replacement = ByteArray(original.size) { 42 }
        for (mode in listOf("resume", "changed", "ignored", "corrupt", "tail")) {
            MockWebServer().use { origin ->
                origin.start(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0)
                val url = "http://127.0.0.1:" + origin.port + "/track?key=fixture"
                val unit = FileUnit("track", "track.mp3", url)
                val folder = temp.newFolder(mode)
                val target = File(folder, unit.fileName)
                val requested = mutableListOf<Long>()
                suspend fun fetch() = downloadAudio(SiteId.ASMR100, unit, target) { offset ->
                    requested.add(offset)
                    val request = Request.Builder().url(url)
                    if (offset > 0) request.header("Range", "bytes=$offset-")
                    client.open(request.build())
                }
                origin.enqueue(
                    MockResponse()
                        .setBody(Buffer().write(original, 0, 95_000))
                        .setHeader("Content-Length", original.size)
                        .setHeader("ETag", "\"version-one\"")
                        .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END),
                )
                try {
                    fetch()
                    error("Truncated transfer was published")
                } catch (expected: SiteException.Network) {
                    assertFalse(target.exists())
                }
                val part = folder.listFiles().orEmpty().single { it.name.endsWith(".part") && !it.name.endsWith(".resume.part") }
                val offset = part.length().toInt()
                assertTrue(offset in 1..95_000)
                val marker = File(folder, part.name + ".resume.part").readBytes().decodeToString()
                assertFalse(marker.contains("fixture"))
                assertFalse(marker.contains("version-one"))
                if (mode == "corrupt") {
                    val bytes = part.readBytes()
                    bytes[0] = (bytes[0].toInt() xor 1).toByte()
                    part.writeBytes(bytes)
                }
                if (mode == "tail") part.appendBytes(byteArrayOf(1, 2, 3))
                val restart = mode == "changed" || mode == "corrupt"
                val replace = restart || mode == "ignored"
                if (mode != "ignored") {
                    val version = if (mode != "changed") "\"version-one\"" else "\"version-two\""
                    origin.enqueue(
                        MockResponse()
                            .setResponseCode(206)
                            .setHeader("Content-Range", "bytes $offset-189999/190000")
                            .setHeader("ETag", version)
                            .setBody(Buffer().write(original, offset, original.size - offset)),
                    )
                }
                if (replace) origin.enqueue(MockResponse().setBody(Buffer().write(replacement)))
                assertTrue(fetch())
                assertArrayEquals(if (replace) replacement else original, target.readBytes())
                assertEquals(listOf(target), folder.listFiles().orEmpty().toList())
                assertEquals(listOf(0L, offset.toLong()) + if (restart) listOf(0L) else emptyList<Long>(), requested)
            }
        }
    }
}
