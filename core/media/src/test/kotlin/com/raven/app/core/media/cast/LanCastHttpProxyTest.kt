package com.raven.app.core.media.cast

import com.raven.app.core.common.RustParsers
import com.raven.app.core.network.RavenHttpClient
import com.raven.app.core.network.drainToCast
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import kotlinx.coroutines.Dispatchers
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LanCastHttpProxyTest {
    @Test
    fun nativeTransportBodyReachesRendererWithoutMedia3Reads() {
        val bytes = ByteArray(260_000) { it.toByte() }
        val loopback = ipv4(127, 0, 0, 1)
        MockWebServer().use { origin ->
            origin.start(loopback, 0)
            origin.enqueue(MockResponse().setBody(Buffer().write(bytes)))
            val client = RavenHttpClient(proxy = Proxy.NO_PROXY)
            val opener = object : LanCastSourceOpener {
                override val rootUri = "http://127.0.0.1:${origin.port}/movie.mp4"
                override val isHls = false
                override fun knownLength(uri: String) = bytes.size.toLong()
                override fun close() = Unit
                override fun open(uri: String, position: Long, length: Long): LanCastByteSource {
                    val response = client.open(Request.Builder().url(uri).build()).execute()
                    return object : LanCastByteSource {
                        override val availableLength = response.body.contentLength()
                        override val totalLength = availableLength
                        override val contentType = "video/mp4"
                        override val resolvedUri = uri
                        override fun drainToCast(requestId: Long) = response.body.drainToCast(requestId)
                        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                            error("The V2 body must stay in Rust")
                        override fun close() = response.close()
                    }
                }
            }
            LanCastHttpProxy(Dispatchers.IO) { loopback }.start(opener, null, loopback).use { session ->
                assertArrayEquals(bytes, get(session.url).body)
                assertEquals(1, origin.requestCount)
            }
        }
    }

    @Test
    fun rejectsUnsafeHlsResourceSchemesCredentialsAndDowngrades() {
        val root = "https://origin.example/list.m3u8"
        for (uri in listOf("file:///hidden", "http://cdn.example/seg.ts", "https://user:pass@cdn.example/key")) {
            val source = MemorySource(root, true, mapOf(root to "#EXTM3U\n$uri\n".toByteArray()))
            start(source).use { assertEquals(502, get(it.url).status) }
        }
    }

    @Test
    fun manifestPlansPreserveVariantContextAndNeverReplayCallbackFailures() {
        val playlist = "\uFEFF#EXTM3U\r\n#EXT-X-STREAM-INF:BANDWIDTH=42\r#memo\n?next=1\n" +
            "#EXT-X-MEDIA:URI=\"../a.m3u8\",URI=\"DATA:audio/basic,abc\"\nseg.ts#anchor"
        val base = "https://example.test/list/index.m3u8?current=1"
        if (RustParsers.available) {
            val parts = requireNotNull(LanCastHlsPlaylist.nativePlan(playlist))
            assertEquals(listOf(true, true, false), parts.filter { it.reference != null }.map { it.manifest })
        }
        val refs = mutableListOf<Pair<String, Boolean>>()
        val mapped = LanCastHlsPlaylist.rewrite(playlist, base) { child, isPlaylist ->
            refs.add(child to isPlaylist)
            "local${refs.size}"
        }
        assertEquals(
            listOf("https://example.test/list/index.m3u8?next=1" to true, "https://example.test/a.m3u8" to true,
                "https://example.test/list/seg.ts" to false),
            refs,
        )
        assertEquals(
            "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=42\n#memo\nlocal1\n" +
                "#EXT-X-MEDIA:URI=\"local2\",URI=\"DATA:audio/basic,abc\"\nlocal3\n",
            mapped,
        )
        var calls = 0
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            LanCastHlsPlaylist.rewrite(playlist, base) { _, _ ->
                calls++
                throw IllegalArgumentException("Registration failed")
            }
        }
        assertEquals(1, calls)
    }

    @Test
    fun `streams full and ranged bytes and closes its source and port`() {
        val bytes = ByteArray(64) { it.toByte() }
        val source = MemorySource("https://cdn.example/video.mp4", false, mapOf("https://cdn.example/video.mp4" to bytes))
        val session = start(source)
        session.use {
            val full = get(it.url)
            assertEquals(200, full.status)
            assertArrayEquals(bytes, full.body)
            assertEquals("64", full.length)
            assertEquals("bytes", full.acceptRanges)

            val head = get(it.url, method = "HEAD")
            assertEquals(200, head.status)
            assertEquals("64", head.length)
            assertEquals(0, head.body.size)

            val bounded = get(it.url, range = "bytes=10-19")
            assertEquals(206, bounded.status)
            assertEquals("bytes 10-19/64", bounded.contentRange)
            assertArrayEquals(bytes.copyOfRange(10, 20), bounded.body)

            val open = get(it.url, range = "bytes=61-")
            assertEquals(206, open.status)
            assertEquals("bytes 61-63/64", open.contentRange)
            assertArrayEquals(bytes.copyOfRange(61, 64), open.body)

            val suffix = get(it.url, range = "bytes=-4")
            assertEquals(206, suffix.status)
            assertArrayEquals(bytes.copyOfRange(60, 64), suffix.body)

            val invalid = get(it.url, range = "bytes=64-")
            assertEquals(416, invalid.status)
            assertEquals("bytes */64", invalid.contentRange)
        }
        assertTrue(source.closed)
        assertTrue(runCatching { get(session.url) }.exceptionOrNull() is IOException)
    }

    @Test
    fun `requires a scoped token and rejects traversal and disallowed peers`() {
        val root = "https://cdn.example/media.mp4"
        val source = MemorySource(root, false, mapOf(root to ByteArray(32)))
        start(source).use { session ->
            val token = URI(session.url).path.split('/')[2]
            assertEquals(32, token.length)
            val altered = (if (token[0] == '0') '1' else '0') + token.drop(1)
            assertEquals(403, get(session.url.replace(token, altered)).status)
            assertEquals(404, get(session.url.substringBeforeLast('/') + "/%2e%2e/media.mp4").status)
            assertEquals(405, get(session.url, method = "POST").status)
        }
        val denied = MemorySource(root, false, mapOf(root to ByteArray(32)))
        start(denied, renderer = ipv4(127, 0, 0, 2)).use { assertEquals(403, get(it.url).status) }
    }

    @Test
    fun `nested extensionless playlists and their key and segments stay on the relay`() {
        val root = "https://origin.example/hls/start"
        val redirected = "https://cdn.example/path/master"
        val variant = "https://cdn.example/path/variant"
        val key = "https://cdn.example/key"
        val segment = "https://cdn.example/path/segment.png?sig=secret"
        val bytes = byteArrayOf(0x47, 1, 2, 3)
        val source = MemorySource(
            root,
            true,
            mapOf(
                root to "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nvariant\n".toByteArray(),
                variant to "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"/key\"\n#EXTINF:4.0,\nsegment.png?sig=secret\n".toByteArray(),
                key to byteArrayOf(9, 8, 7),
                segment to bytes,
            ),
            mapOf(root to redirected),
        )
        start(source).use { session ->
            val master = get(session.url, range = "bytes=0-")
            assertEquals(200, master.status)
            val masterText = master.body.decodeToString()
            val variantUrl = masterText.lineSequence().single { it.startsWith("http://") }
            assertTrue(variantUrl.endsWith(".m3u8"))
            assertFalse(masterText.contains("cdn.example"))

            val response = get(variantUrl, range = "bytes=0-10")
            val media = response.body.decodeToString()
            assertEquals(200, response.status)
            assertFalse(media.contains("sig=secret"))
            val keyUrl = media.substringAfter("URI=\"").substringBefore('"')
            val segmentUrl = media.lineSequence().single { it.startsWith("http://") }
            assertArrayEquals(byteArrayOf(9, 8, 7), get(keyUrl).body)
            assertArrayEquals(bytes, get(segmentUrl).body)
        }
    }

    private fun start(source: MemorySource, renderer: Inet4Address = ipv4(127, 0, 0, 1)): LanCastHttpProxy.Session =
        LanCastHttpProxy(
            io = Dispatchers.IO,
            bindForRenderer = { ipv4(127, 0, 0, 1) },
        ).start(source, null, renderer)

    private fun ipv4(vararg octets: Int): Inet4Address =
        InetAddress.getByAddress(ByteArray(octets.size) { octets[it].toByte() }) as Inet4Address

    private class MemorySource(
        override val rootUri: String,
        override val isHls: Boolean,
        private val bodies: Map<String, ByteArray>,
        private val redirects: Map<String, String> = emptyMap(),
    ) : LanCastSourceOpener {
        var closed = false
            private set

        override fun knownLength(uri: String): Long = bodies[uri]?.size?.toLong() ?: -1L

        override fun open(uri: String, position: Long, length: Long): LanCastByteSource {
            val bytes = bodies[uri] ?: throw IOException("Missing test resource")
            val start = position.coerceAtMost(bytes.size.toLong()).toInt()
            val available = bytes.size - start
            val count = if (length >= 0) minOf(available.toLong(), length).toInt() else available
            val input = bytes.inputStream(start, count)
            return object : LanCastByteSource {
                override val availableLength = count.toLong()
                override val totalLength = bytes.size.toLong()
                override val contentType: String? = null
                override val resolvedUri = redirects[uri]
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = input.read(buffer, offset, length)
                override fun close() = input.close()
            }
        }

        override fun close() {
            closed = true
        }
    }

    private data class Response(
        val status: Int,
        val body: ByteArray,
        val length: String?,
        val contentRange: String?,
        val acceptRanges: String?,
    )

    private fun get(url: String, method: String = "GET", range: String? = null): Response {
        val connection = (URI(url).toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 1_000
            readTimeout = 2_000
            if (range != null) setRequestProperty("Range", range)
        }
        try {
            val status = connection.responseCode
            val input = if (status < 400) connection.inputStream else connection.errorStream
            return Response(
                status,
                input?.use { it.readBytes() } ?: ByteArray(0),
                connection.getHeaderField("Content-Length"),
                connection.getHeaderField("Content-Range"),
                connection.getHeaderField("Accept-Ranges"),
            )
        } finally {
            connection.disconnect()
        }
    }
}
