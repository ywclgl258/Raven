package com.raven.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.NativeDrainableResponseBody
import com.raven.app.core.common.NativeHttpBridge
import com.raven.app.core.common.ResponseLimitExceeded
import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.reader.GalleryExporter
import com.raven.app.core.media.storage.DuplicateBookCandidate
import com.raven.app.core.media.storage.DuplicateScanner
import com.raven.app.core.media.storage.DuplicateSource
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.MediaRedirectCache
import com.raven.app.core.network.RavenHttpCache
import com.raven.app.core.network.RavenHttpClient
import com.raven.app.core.security.BackupCodec
import com.raven.app.core.security.BackupCodecException
import com.raven.app.core.security.BackupFormat
import com.raven.app.core.security.BackupValidator
import com.raven.app.core.security.LanSyncCrypto
import com.raven.app.core.security.verifyManifestSignature
import com.raven.app.core.sitespi.SiteRegistry
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device ARM64 verification of the M2–M4 native core capabilities against the real
 * `libraven_parsers.so`. Every test runs inside its own isolated cache subdirectory and removes
 * it in `finally`, never touching real app databases or user data.
 */
@RunWith(AndroidJUnit4::class)
class M2ToM4NativeCoreAndroidTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun withTempRoot(prefix: String, block: (File) -> Unit) {
        val root = File(context.cacheDir, "$prefix-${System.nanoTime()}")
        root.mkdirs()
        try {
            block(root)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun requireNative() {
        RustParsers.loadOrThrow()
        assertTrue("Rust native core must be loaded on device", RustParsers.available)
    }

    // --- 1. M2: MediaRedirectCache (624..628) + RavenHttpCache (620..623) ---

    @Test
    fun m2_httpAndRedirectCache_roundTripOnDevice() = withTempRoot("m2-http-cache") { root ->
        requireNative()
        val loopbackDns = Dns { listOf(InetAddress.getByName("127.0.0.1")) }

        var epoch = 1L
        val redirectCache = MediaRedirectCache(
            ttlMs = 60_000L,
            maxEntries = 8,
            eligible = { true },
            accountResolver = { SiteId.R34V },
            credentialEpochProvider = { epoch },
        )
        val cdn = LoopbackServer { _, index ->
            HttpResponse(
                status = 200,
                reason = "OK",
                headers = listOf("Content-Type" to "application/octet-stream"),
                body = "stream-$index".toByteArray(Charsets.UTF_8),
            )
        }
        val origin = LoopbackServer { _, index ->
            HttpResponse(
                status = 302,
                reason = "Found",
                headers = listOf("Location" to "http://cdn.test:${cdn.port}/media-$index"),
                body = ByteArray(0),
            )
        }
        try {
            val redirectClient = RavenHttpClient(
                dns = loopbackDns,
                proxy = Proxy.NO_PROXY,
                mediaRedirectCache = redirectCache,
            )
            val originUrl = "http://origin.test:${origin.port}/get-file/1"

            val first = redirectClient.open(Request.Builder().url(originUrl).build()).execute()
                .use { it.body.string() }
            assertEquals("stream-1", first)
            assertEquals(
                "http://cdn.test:${cdn.port}/media-1",
                redirectCache.getCachedRedirect(originUrl)?.toString(),
            )
            assertEquals(1, redirectCache.size())
            assertEquals(1, origin.requestCount)
            assertEquals(1, cdn.requestCount)

            // Second request must hit the cached CDN redirect without revisiting origin.
            val second = redirectClient.open(Request.Builder().url(originUrl).build()).execute()
                .use { it.body.string() }
            assertEquals("stream-2", second)
            assertEquals(1, origin.requestCount)
            assertEquals(2, cdn.requestCount)
            assertEquals(MediaRedirectCache.LookupStats(hits = 1L, misses = 1L), redirectCache.lookupStats())

            // Account epoch move invalidates the signed URL minted under the previous epoch.
            epoch = 2L
            assertNull(redirectCache.getCachedRedirect(originUrl))
            val third = redirectClient.open(Request.Builder().url(originUrl).build()).execute()
                .use { it.body.string() }
            assertEquals("stream-3", third)
            assertEquals(2, origin.requestCount)
            assertEquals(3, cdn.requestCount)
            assertEquals(
                "http://cdn.test:${cdn.port}/media-2",
                redirectCache.getCachedRedirect(originUrl)?.toString(),
            )

            redirectCache.clear()
            assertEquals(0, redirectCache.size())
            assertNull(redirectCache.getCachedRedirect(originUrl))

            val fourth = redirectClient.open(Request.Builder().url(originUrl).build()).execute()
                .use { it.body.string() }
            assertEquals("stream-4", fourth)
            assertEquals(3, origin.requestCount)
            assertEquals(4, cdn.requestCount)
            assertNotNull(redirectCache.getCachedRedirect(originUrl))

            redirectCache.invalidateForSite(SiteId.R34V)
            assertNull(redirectCache.getCachedRedirect(originUrl))
            assertEquals(0, redirectCache.size())
        } finally {
            origin.close()
            cdn.close()
        }

        // Disk HTTP cache (ops 620..623) against a real loopback origin.
        val cacheDir = File(root, "http-cache")
        val cache = RavenHttpCache(cacheDir, 1L shl 20)
        val cacheServer = LoopbackServer { _, _ ->
            HttpResponse(
                status = 200,
                reason = "OK",
                headers = listOf(
                    "Cache-Control" to "max-age=60",
                    "ETag" to "\"v1\"",
                    "Content-Type" to "text/plain",
                ),
                body = "cached-body".toByteArray(Charsets.UTF_8),
            )
        }
        try {
            val cachingClient = RavenHttpClient(proxy = Proxy.NO_PROXY, cache = cache)
            val cacheUrl = "http://127.0.0.1:${cacheServer.port}/resource"
            val firstBody = cachingClient.open(Request.Builder().url(cacheUrl).build()).execute()
                .use { it.body.string() }
            assertEquals("cached-body", firstBody)
            assertEquals(1, cacheServer.requestCount)

            val secondBody = cachingClient.open(Request.Builder().url(cacheUrl).build()).execute()
                .use { it.body.string() }
            assertEquals("cached-body", secondBody)
            assertEquals("second request must be served from disk cache", 1, cacheServer.requestCount)

            cache.evictAll()
            assertEquals(0, cacheDir.listFiles().orEmpty().count { it.isFile })

            val thirdBody = cachingClient.open(Request.Builder().url(cacheUrl).build()).execute()
                .use { it.body.string() }
            assertEquals("cached-body", thirdBody)
            assertEquals("evicted cache must refetch from origin", 2, cacheServer.requestCount)
        } finally {
            cacheServer.close()
        }
    }

    // --- 2. M2: zero-copy native file drain (op 630) ---

    @Test
    fun m2_zeroCopyFileDrain_verifiesSha256AndCleansUpOnLimit() = withTempRoot("m2-drain") { root ->
        requireNative()
        val payload = ByteArray(150_000) { (it % 251).toByte() }
        val expectedSha = MessageDigest.getInstance("SHA-256").digest(payload)
            .joinToString("") { "%02x".format(it) }

        val server = LoopbackServer { _, _ ->
            HttpResponse(
                status = 200,
                reason = "OK",
                headers = listOf("Content-Type" to "application/octet-stream"),
                body = payload,
            )
        }
        try {
            val client = RavenHttpClient(proxy = Proxy.NO_PROXY)
            val url = "http://127.0.0.1:${server.port}/file"
            client.open(Request.Builder().url(url).build()).execute().use { response ->
                val body = requireNotNull(response.body as? NativeDrainableResponseBody) {
                    "Expected native drainable response body"
                }
                assertTrue(body.canDrainDirectly)
                val target = File(root, "nested/body.bin")
                val result = body.drainToFile(
                    target,
                    maxBytes = -1L,
                    expectedBytes = payload.size.toLong(),
                    computeSha256 = true,
                    allowEmpty = false,
                )
                assertEquals(payload.size.toLong(), result.bytesWritten)
                assertEquals(expectedSha, result.sha256Hex)
                assertArrayEquals(payload, target.readBytes())
            }

            client.open(Request.Builder().url(url).build()).execute().use { response ->
                val body = requireNotNull(response.body as? NativeDrainableResponseBody) {
                    "Expected native drainable response body"
                }
                val limited = File(root, "limit.bin")
                assertThrows(ResponseLimitExceeded::class.java) {
                    body.drainToFile(
                        limited,
                        maxBytes = 16L,
                        computeSha256 = false,
                        allowEmpty = false,
                    )
                }
                assertFalse("limit failure must clean up the temp file", limited.exists())
            }
        } finally {
            server.close()
        }
    }

    // --- 3. M2: DuplicateScanner (op 740) + GalleryExporter CBZ packing (op 741) ---

    @Test
    fun m2_duplicateScannerAndCbzPacker_workOnDevice() = withTempRoot("m2-duplicates-cbz") { root ->
        requireNative()
        val pageA = validPng("A-content")
        val pageB = validPng("B-content-longer")
        val pageUnique = validPng("Unique-page-xyz-999")

        fun writeBook(name: String, pages: List<ByteArray>): List<File> {
            val dir = File(root, name).apply { mkdirs() }
            return pages.mapIndexed { index, bytes ->
                File(dir, "$index.png").apply { writeBytes(bytes) }
            }
        }

        val copy1 = writeBook("book-copy-1", listOf(pageA, pageB))
        val copy2 = writeBook("book-copy-2", listOf(pageA, pageB))
        val unique = writeBook("book-unique", listOf(pageUnique))

        val report = DuplicateScanner().scanCandidates(
            listOf(
                DuplicateBookCandidate(
                    source = DuplicateSource.DOWNLOAD,
                    id = "ehentai:100",
                    siteId = SiteId.EHENTAI,
                    mediaId = "100",
                    title = "Downloaded Book",
                    pageFiles = copy1,
                    sourceRoot = "/private",
                ),
                DuplicateBookCandidate(
                    source = DuplicateSource.LOCAL,
                    id = "sha256-copy-2",
                    siteId = SiteId.LOCAL,
                    mediaId = "sha256-copy-2",
                    title = "Imported Copy",
                    pageFiles = copy2,
                    sourceRoot = "/local",
                ),
                DuplicateBookCandidate(
                    source = DuplicateSource.LOCAL,
                    id = "sha256-unique",
                    siteId = SiteId.LOCAL,
                    mediaId = "sha256-unique",
                    title = "Unique Book",
                    pageFiles = unique,
                ),
            ),
        )
        assertEquals(1, report.groups.size)
        val group = report.groups.single()
        assertEquals(2, group.copies.size)
        assertEquals(setOf("Downloaded Book", "Imported Copy"), group.copies.map { it.title }.toSet())
        assertEquals((pageA.size + pageB.size).toLong(), group.unitBytes)

        val staging = File(root, "staging")
        val exporter = GalleryExporter(
            stagingRoot = staging,
            requireAndroidImageDecoder = false,
        )
        val prepared = runBlocking {
            exporter.prepareCbzFromFiles(
                title = "M2 To M4 Book",
                entries = listOf(1 to copy1[0], 2 to copy2[1]),
                validateImages = true,
            )
        }
        try {
            assertEquals(1, prepared.files.size)
            val cbz = prepared.files.single().file
            assertEquals(GalleryExporter.CBZ_MIME_TYPE, prepared.files.single().mimeType)
            ZipFile(cbz).use { zip ->
                val entries = zip.entries().toList()
                assertEquals(listOf("000001.png", "000002.png"), entries.map { it.name })
                entries.zip(listOf(pageA, pageB)).forEach { (entry, expected) ->
                    val actual = zip.getInputStream(entry).use { it.readBytes() }
                    assertArrayEquals(expected, actual)
                }
            }
        } finally {
            exporter.removeStagingFolder(prepared.folder)
        }
    }

    // --- 4. M3: PIN KDF (op 760) + BackupCodec Argon2id RVNBK02 (ops 761/762) ---

    @Test
    fun m3_pinKdfAndBackupCodec_argon2idRoundTripOnDevice() = withTempRoot("m3-pin-backup") {
        requireNative()
        val pin = "2580".toByteArray(Charsets.UTF_8)
        val salt = ByteArray(16) { (it + 1).toByte() }
        val iterations = 2_000

        fun derivePinKdf(version: Int): ByteArray {
            val derived = RustParsers.request(760, {
                int(version)
                int(iterations)
                int(32)
                bytes(pin)
                bytes(salt)
            }) { bytes() }
            return requireNotNull(derived) { "Rust PIN KDF (op 760) unavailable" }
        }

        val v1 = derivePinKdf(1)
        val v1Again = derivePinKdf(1)
        val v2 = derivePinKdf(2)
        assertEquals(32, v1.size)
        assertEquals(32, v2.size)
        assertArrayEquals("PBKDF2-HMAC-SHA1 derivation must be deterministic", v1, v1Again)
        assertFalse("v1 and v2 must use distinct PRFs", v1.contentEquals(v2))

        val registry = SiteRegistry(emptyList())
        val codec = BackupCodec(validator = BackupValidator(registry), siteRegistry = registry)
        val payload = RavenBackupPayload(
            exportedAt = 1_730_000_000_000L,
            appVersion = "1.0.0",
        )
        val password = "raven-device-test-pass".toCharArray()
        val wrongPassword = "raven-device-wrong-pass".toCharArray()

        val wire = codec.encode(payload, password)
        assertArrayEquals("RVNBK02\u0000".toByteArray(), wire.copyOfRange(0, 8))
        assertEquals(BackupFormat.RAVEN_V2, codec.detectFormat(wire))

        val decoded = codec.decode(wire, password)
        assertEquals(BackupFormat.RAVEN_V2, decoded.format)
        assertEquals(payload, decoded.payload)
        assertThrows(BackupCodecException::class.java) {
            codec.decode(wire, wrongPassword)
        }
    }

    // --- 5. M3: LanSyncCrypto (ops 765..770) + RSA manifest signature (op 771) ---

    @Test
    fun m3_lanSyncCryptoAndRsaManifest_verifyOnDevice() = withTempRoot("m3-lan-sync") {
        requireNative()

        val ecdhSecret = LanSyncCrypto.randomBytes(LanSyncCrypto.KEY_BYTES)
        val trustedSecret = LanSyncCrypto.randomBytes(LanSyncCrypto.KEY_BYTES)
        val transcript = LanSyncCrypto.sha256(ecdhSecret, trustedSecret)
        val keys = LanSyncCrypto.deriveTrustedSessionKeys(ecdhSecret, trustedSecret, transcript)
        try {
            assertEquals(32, keys.sessionKey.size)
            assertEquals(32, keys.clientAuthTag.size)
            assertEquals(32, keys.serverAuthTag.size)
            assertFalse(keys.sessionKey.contentEquals(keys.clientAuthTag))
            assertFalse(keys.sessionKey.contentEquals(keys.serverAuthTag))
            assertFalse(keys.clientAuthTag.contentEquals(keys.serverAuthTag))
            assertNull(keys.trustedSharedSecret)
        } finally {
            keys.wipe()
        }

        val frameKey = LanSyncCrypto.randomBytes(LanSyncCrypto.KEY_BYTES)
        val iv = LanSyncCrypto.randomBytes(LanSyncCrypto.IV_BYTES)
        val aad = "1|5|1|client|server".toByteArray(Charsets.UTF_8)
        val plaintext = "Raven encrypted sync snapshot".toByteArray(Charsets.UTF_8)
        val ciphertext = LanSyncCrypto.encryptFrame(frameKey, iv, aad, plaintext)
        assertArrayEquals(plaintext, LanSyncCrypto.decryptFrame(frameKey, iv, aad, ciphertext))
        val tamperedAad = aad.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 0x01).toByte() }
        assertThrows(GeneralSecurityException::class.java) {
            LanSyncCrypto.decryptFrame(frameKey, iv, tamperedAad, ciphertext)
        }

        val sample = ("Raven-Sync-Chunk-" + "A".repeat(200)).toByteArray(Charsets.UTF_8)
        val compressed = LanSyncCrypto.gzipCompress(sample)
        assertArrayEquals(sample, LanSyncCrypto.gzipDecompressBounded(compressed, maxPlainBytes = 4096))
        assertThrows(IOException::class.java) {
            LanSyncCrypto.gzipDecompressBounded(compressed, maxPlainBytes = 32)
        }

        val digest = LanSyncCrypto.sha256("ab".toByteArray(Charsets.UTF_8))
        assertEquals(32, digest.size)
        assertArrayEquals(
            digest,
            LanSyncCrypto.sha256("a".toByteArray(Charsets.UTF_8), "b".toByteArray(Charsets.UTF_8)),
        )
        assertTrue(LanSyncCrypto.constantTimeEquals(digest, digest.copyOf()))
        val flipped = digest.copyOf().also { it[0] = (it[0].toInt() xor 0x01).toByte() }
        assertFalse(LanSyncCrypto.constantTimeEquals(digest, flipped))
        assertTrue(
            LanSyncCrypto.deviceFingerprint("device-1").matches(Regex("^[0-9A-F]{4}-[0-9A-F]{4}$")),
        )

        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val message = """{"schema":1,"publishedAt":1730000000000,"sites":{}}""".toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance("SHA256withRSA").apply {
            initSign(keyPair.private)
            update(message)
        }
        val signature = signer.sign()
        assertEquals(256, signature.size)
        verifyManifestSignature(message, signature, keyPair.public.encoded)

        val tamperedMessage = message.copyOf().also { it[0] = (it[0].toInt() xor 0x01).toByte() }
        assertThrows(IllegalArgumentException::class.java) {
            verifyManifestSignature(tamperedMessage, signature, keyPair.public.encoded)
        }
    }

    // --- 6. M4: single-call native fetch + parse pipeline (op 635) ---

    @Test
    fun m4_fetchAndParsePipeline_runsInSingleNativeCall() = withTempRoot("m4-pipeline") {
        requireNative()
        val html = """
            <div class="changed"><h2><a href="../1.html">One &amp; <b>Two</b></a></h2>
            <img class="cover" data-src="covers/a.jpg" src="placeholder"></div>
            <a class="next" href="page/2"></a>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val server = LoopbackServer { path, _ ->
            if (path == "/feed") {
                HttpResponse(
                    status = 200,
                    reason = "OK",
                    headers = listOf("Content-Type" to "text/html; charset=utf-8", "X-Pipeline" to "yes"),
                    body = html,
                )
            } else {
                HttpResponse(
                    status = 404,
                    reason = "Not Found",
                    headers = listOf("Content-Type" to "text/plain", "X-Missing" to "yes"),
                    body = "nope!".toByteArray(Charsets.UTF_8),
                )
            }
        }
        try {
            val base = "https://photos.example/archive/"
            val prefix = concatBytes(
                be32(0),
                lengthPrefixedText(base),
            )
            val suffix = concatBytes(
                lengthPrefixedText("div.changed"),
                lengthPrefixedText("h2 a"),
                lengthPrefixedText("img.cover"),
                lengthPrefixedText("a.next"),
            )

            val feedUrl = "http://127.0.0.1:${server.port}/feed"
            val result = NativeHttpBridge.fetchAndParse(
                packet = loopbackPacket(feedUrl),
                parseOp = 264,
                bodyMode = NativeHttpBridge.PIPELINE_BODY_LENGTH_PREFIXED,
                parsePrefix = prefix,
                parseSuffix = suffix,
            )
            assertEquals(200, result.statusCode)
            assertFalse(result.h2)
            assertTrue("peer=${result.peer}", result.peer.startsWith("127.0.0.1:"))
            assertTrue(String(result.headersRaw, Charsets.UTF_8).contains("x-pipeline"))
            val parsed = requireNotNull(result.parsedFrame) { "Expected parsed frame" }
            val frame = ByteBuffer.wrap(parsed)
            assertEquals(1, frame.int)
            assertEquals("https://photos.example/1.html", readText(frame))
            assertEquals("One & Two", readText(frame))
            assertEquals("https://photos.example/archive/covers/a.jpg", readText(frame))
            assertEquals(1, frame.int)
            assertEquals("https://photos.example/archive/page/2", readText(frame))
            assertFalse(frame.hasRemaining())

            val missingUrl = "http://127.0.0.1:${server.port}/missing"
            val missing = NativeHttpBridge.fetchAndParse(
                packet = loopbackPacket(missingUrl),
                parseOp = 264,
            )
            assertEquals(404, missing.statusCode)
            assertTrue(String(missing.headersRaw, Charsets.UTF_8).contains("x-missing"))
            assertNull(missing.parsedFrame)
        } finally {
            server.close()
        }
    }

    // --- Helpers ---

    private data class HttpResponse(
        val status: Int,
        val reason: String,
        val headers: List<Pair<String, String>> = emptyList(),
        val body: ByteArray = ByteArray(0),
    )

    /** Minimal single-threaded loopback HTTP/1.1 server that always closes the connection. */
    private class LoopbackServer(
        private val handler: (path: String, index: Int) -> HttpResponse,
    ) : AutoCloseable {
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val executor = Executors.newSingleThreadExecutor()
        private val accepted = AtomicInteger(0)

        val port: Int get() = server.localPort
        val requestCount: Int get() = accepted.get()

        private val future = executor.submit {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                socket.use { client ->
                    client.soTimeout = 5_000
                    val path = readPath(client)
                    val index = accepted.incrementAndGet()
                    val response = handler(path, index)
                    val head = buildString {
                        append("HTTP/1.1 ${response.status} ${response.reason}\r\n")
                        response.headers.forEach { (name, value) -> append("$name: $value\r\n") }
                        append("Content-Length: ${response.body.size}\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    val output = client.getOutputStream()
                    output.write(head.toByteArray(Charsets.UTF_8))
                    output.write(response.body)
                    output.flush()
                }
            }
        }

        override fun close() {
            runCatching { server.close() }
            runCatching { future.get(2, TimeUnit.SECONDS) }
            executor.shutdownNow()
        }

        private fun readPath(socket: Socket): String {
            val reader = socket.getInputStream().bufferedReader(Charsets.UTF_8)
            val requestLine = reader.readLine().orEmpty()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
            }
            return requestLine.split(' ').getOrNull(1).orEmpty()
        }
    }

    private fun loopbackPacket(url: String): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { data ->
            data.writeInt(NativeHttpBridge.MODE_LAN_OR_LOOPBACK_HTTP)
            writeText(data, url)
            writeText(data, "GET")
            for (n in intArrayOf(1000, 5000, 0, 0, 0)) data.writeInt(n)
            data.writeLong(NativeHttpBridge.currentGeneration())
            data.writeLong(0L)
            data.writeInt(0)
            writeText(data, "")
            data.writeInt(1)
            writeText(data, "127.0.0.1")
            data.writeInt(0)
            data.writeInt(0)
        }
        return out.toByteArray()
    }

    private fun writeText(data: DataOutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        data.writeInt(bytes.size)
        data.write(bytes)
    }

    private fun be32(value: Int): ByteArray = ByteBuffer.allocate(Int.SIZE_BYTES).putInt(value).array()

    private fun lengthPrefixedText(value: String): ByteArray {
        val data = value.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(Int.SIZE_BYTES + data.size).putInt(data.size).put(data).array()
    }

    private fun concatBytes(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach(out::write)
        return out.toByteArray()
    }

    private fun readText(frame: ByteBuffer): String {
        val size = frame.int
        require(size in 0..frame.remaining())
        val value = ByteArray(size)
        frame.get(value)
        return String(value, Charsets.UTF_8)
    }

    /** Valid minimal PNG fixture matching the host `TestMediaFixtures.validPng` layout. */
    private fun validPng(tag: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        writePngChunk(out, "IHDR", byteArrayOf(0, 0, 0, 1, 0, 0, 0, 1, 8, 2, 0, 0, 0))
        writePngChunk(out, "IDAT", "idat-payload-$tag".toByteArray(Charsets.UTF_8))
        writePngChunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun writePngChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        writeBigEndianInt(out, data.size)
        out.write(typeBytes)
        out.write(data)
        val crc = CRC32().apply {
            update(typeBytes)
            update(data)
        }.value.toInt()
        writeBigEndianInt(out, crc)
    }

    private fun writeBigEndianInt(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }
}
