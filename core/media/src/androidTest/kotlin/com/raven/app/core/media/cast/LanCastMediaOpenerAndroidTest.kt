@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.raven.app.core.media.cast

import android.net.Uri
import androidx.media3.common.MimeTypes
import androidx.media3.database.DatabaseProvider
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.playback.DownloadCaches
import com.raven.app.core.media.playback.HlsDownloadSupport
import com.raven.app.core.media.playback.MediaTransportDataSourceFactory
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.sitespi.MediaTransportHook
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import com.raven.app.core.network.RavenHttpClient
import okhttp3.Dns
import java.net.ServerSocket
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LanCastMediaOpenerAndroidTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)) as Inet4Address

    @Test
    fun importedFileRelaysPrivateBytesAndClosesItsListener() = withFixture { root, caches, transport ->
        val bytes = ByteArray(64) { it.toByte() }
        val file = File(root, "private-import.mp4").apply { writeBytes(bytes) }
        val source = LanCastSource.LocalFile(file.absolutePath)
        val url = relay(caches, transport, source).use { session ->
            assertFalse(session.url.contains(file.name))
            assertArrayEquals(bytes, get(session.url).body)
            val partial = get(session.url, range = "bytes=10-19")
            assertEquals(206, partial.status)
            assertTrue("Content-Range: bytes 10-19/64" in partial.headers)
            assertArrayEquals(bytes.copyOfRange(10, 20), partial.body)
            session.url
        }
        assertThrows(IOException::class.java) { get(url) }
    }

    @Test
    fun cachedProgressiveFileServesSuffixRangeWithOriginUnavailable() = withFixture { _, caches, transport ->
        val origin = "http://127.0.0.1:1/media/progressive.mp4"
        val key = "local:offline-progressive:720p"
        val bytes = ByteArray(64) { it.toByte() }
        seedDownload(
            caches,
            DownloadRequest.Builder(key, Uri.parse(origin)).setCustomCacheKey(key).build(),
            mapOf("/media/progressive.mp4" to bytes),
        )
        relay(caches, transport, LanCastSource.Cached(key)).use { session ->
            assertFalse(session.url.contains(key))
            val partial = get(session.url, range = "bytes=-8")
            assertEquals(206, partial.status)
            assertTrue("Content-Range: bytes 56-63/64" in partial.headers)
            assertArrayEquals(bytes.copyOfRange(56, 64), partial.body)
        }
    }

    @Test
    fun cachedHlsManifestAndRangedSegmentsRemainAvailableWithoutAnOrigin() = withFixture { _, caches, transport ->
        val manifestUrl = "http://127.0.0.1:1/media/index.m3u8"
        val segment = ByteArray(128) { it.toByte() }
        val manifest = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:4
            #EXTINF:4,
            segment.ts
            #EXT-X-ENDLIST
        """.trimIndent().toByteArray()
        val key = "local:offline-hls:720p"
        seedDownload(
            caches,
            DownloadRequest.Builder(key, Uri.parse(manifestUrl)).setMimeType(MimeTypes.APPLICATION_M3U8).build(),
            mapOf("/media/index.m3u8" to manifest, "/media/segment.ts" to segment),
        )

        relay(caches, transport, LanCastSource.Cached(key)).use { session ->
            val playlist = get(session.url, range = "bytes=0-8")
            assertEquals(200, playlist.status)
            val text = playlist.body.decodeToString()
            assertFalse(text.contains("fixture.invalid"))
            assertFalse(text.contains("segment.ts"))
            val child = text.lineSequence().single { it.isNotBlank() && !it.startsWith('#') }
            assertEquals(URI(session.url).authority, URI(child).authority)
            val partial = get(child, range = "bytes=12-23")
            assertEquals(206, partial.status)
            assertTrue("Content-Range: bytes 12-23/128" in partial.headers)
            assertArrayEquals(segment.copyOfRange(12, 24), partial.body)
        }
    }

    private fun seedDownload(caches: DownloadCaches, download: DownloadRequest, bodies: Map<String, ByteArray>) {
        val server = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        val serverThread = Thread {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    socket.use { s ->
                        val reader = s.getInputStream().bufferedReader()
                        val requestLine = reader.readLine() ?: return@use
                        val path = requestLine.split(' ').getOrNull(1).orEmpty()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val payload = bodies[path]
                        val out = s.getOutputStream()
                        if (payload == null) {
                            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        } else {
                            out.write("HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            out.write(payload)
                        }
                        out.flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val localUri = download.uri.buildUpon().encodedAuthority("127.0.0.1:${server.localPort}").build()
        val localDownload = DownloadRequest.Builder(download.id, localUri)
            .setCustomCacheKey(download.customCacheKey)
            .setMimeType(download.mimeType)
            .build()
        val fixtureTransport = MediaTransportDataSourceFactory(RavenHttpClient()) { SiteRegistry(emptyList()) }
        val executor = Executors.newSingleThreadExecutor()
        try {
            HlsDownloadSupport.createDownloaderFactory(
                cache = caches.downloadCache(),
                upstreamFactoryProvider = { fixtureTransport.createFactory() },
                hookProvider = { MediaTransportHook.None },
                executor = executor,
            ).createDownloader(localDownload).download(null)
        } finally {
            executor.shutdownNow()
            runCatching { server.close() }
            serverThread.join(1_000)
        }
        assertTrue(caches.isCached(download.id))
    }

    private fun withFixture(block: (File, DownloadCaches, MediaTransportDataSourceFactory) -> Unit) {
        val strict = InstrumentationRegistry.getArguments().getString("ravenStrictNative").toBoolean()
        val before = if (strict) {
            check(RustParsers.load()) { "Expected the ARM64 media test library" }
            checkNotNull(RustParsers.operationCounts())
        } else null
        val root = File.createTempFile("cast-fixture-", null, context.cacheDir)
        check(root.delete() && root.mkdir())
        val index = object : android.database.sqlite.SQLiteOpenHelper(context, root.resolve("media3.db").path, null, 1),
            DatabaseProvider {
            override fun onCreate(db: android.database.sqlite.SQLiteDatabase) = Unit
            override fun onUpgrade(db: android.database.sqlite.SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val transport = MediaTransportDataSourceFactory(
            RavenHttpClient(dns = Dns { throw AssertionError("A local or offline cast attempted a network request") }),
        ) { SiteRegistry(emptyList()) }
        val storage = StorageRootManager(context = null, settingsDataStore = null, privateRootOverride = root)
        val scope = CoroutineScope(Dispatchers.IO)
        try {
            DownloadCaches(context, storage, transport, scope, databaseProvider = index).use { block(root, it, transport) }
            if (before != null) {
                val after = checkNotNull(RustParsers.operationCounts())
                for (op in listOf(708, 709, 710, 806)) {
                    val (returned, failed) = after.getValue(op)
                    assertTrue("Expected native cast operation $op", returned > (before[op]?.first ?: 0))
                    assertEquals("Failed cast operation $op", before[op]?.second ?: 0, failed)
                    assertEquals("Rejected cast operation $op", 0, RustParsers.rejectedFrames()[op] ?: 0)
                }
            }
        } finally {
            scope.cancel()
            index.close()
            root.deleteRecursively()
        }
    }

    private fun relay(
        caches: DownloadCaches,
        transport: MediaTransportDataSourceFactory,
        source: LanCastSource,
    ): LanCastHttpProxy.Session {
        val opener = LanCastMediaOpener.prepare(context, caches, transport, source)
        return LanCastHttpProxy(
            io = Dispatchers.IO,
            bindForRenderer = { loopback },
        ).start(opener, source.mimeType, loopback)
    }

    private fun get(url: String, range: String? = null): HttpResponse {
        val uri = URI(url)
        check(uri.host == loopback.hostAddress)
        return Socket().use { socket ->
            socket.connect(InetSocketAddress(loopback, uri.port), 2_000)
            socket.soTimeout = 3_000
            val request = buildString {
                append("GET ${uri.rawPath} HTTP/1.1\r\nHost: ${uri.authority}\r\nConnection: close\r\n")
                if (range != null) append("Range: $range\r\n")
                append("\r\n")
            }
            socket.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
            val response = socket.getInputStream().readBytes().toString(Charsets.ISO_8859_1)
            val headers = response.substringBefore("\r\n\r\n").split("\r\n")
            HttpResponse(
                headers.first().split(' ')[1].toInt(),
                headers.drop(1),
                response.substringAfter("\r\n\r\n").toByteArray(Charsets.ISO_8859_1),
            )
        }
    }

    private data class HttpResponse(val status: Int, val headers: List<String>, val body: ByteArray)
}
