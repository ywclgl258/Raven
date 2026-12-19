package com.raven.app.shared.bridge

import com.raven.app.shared.bridge.port.WindowsDpapiVaultPort
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.util.Base64
import kotlin.io.path.deleteIfExists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout

class RavenCoreBridgeP1GoldenTest {
    @Test
    fun dpapi_vault_roundtrip_and_aad_isolation_across_reopen() {
        val tempDir = Files.createTempDirectory("raven_p1_dpapi_")
        val keyFile = tempDir.resolve("master.dpapi")
        val dbFile = tempDir.resolve("raven.db")
        try {
            val sealed: String
            RavenCoreBridge.open(dbFile.toString(), WindowsDpapiVaultPort(keyFile)).use { bridge ->
                assertTrue(bridge.hasVaultPort())
                // Master key file is lazily initialized on first encrypt/decrypt call.
                sealed = bridge.vaultSealUtf8("sid=secret-cookie", "raven-session-vault:v1:hanime1")
                assertTrue(Files.isRegularFile(keyFile))
                assertEquals(
                    "sid=secret-cookie",
                    bridge.vaultOpenUtf8(sealed, "raven-session-vault:v1:hanime1"),
                )
            }

            // Re-opening with a fresh WindowsDpapiVaultPort instance must unprotect the master key via DPAPI.
            RavenCoreBridge.open(dbFile.toString(), WindowsDpapiVaultPort(keyFile)).use { bridge ->
                assertEquals(
                    "sid=secret-cookie",
                    bridge.vaultOpenUtf8(sealed, "raven-session-vault:v1:hanime1"),
                )
                assertFailsWith<Exception> {
                    bridge.vaultOpenUtf8(sealed, "raven-session-vault:v1:ehentai")
                }
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun backup_v2_and_real_v1_bouncycastle_golden_and_pin_v2_roundtrip() {
        val dbFile = Files.createTempFile("raven_p1_crypto_", ".db")
        try {
            RavenCoreBridge.open(dbFile.toString()).use { bridge ->
                // Exact BouncyCastle 1.87 RVNBK02 golden vector from raven-crypto.
                val rvnbk02Hex =
                    "52564e424b303200000102030405060708090a0b0c0d0e0f101112131415161718191a1b" +
                        "4d0a2f8bd0bf658777f67f2b43d114333bfc816ee627ea58644cfec1fd1a0a40eb70c228"
                val goldenBytes = hexToBytes(rvnbk02Hex)
                assertEquals(
                    """{"hello":"raven-v2"}""",
                    bridge.decryptBackupAny(goldenBytes, "correct-horse-battery"),
                )

                val payload = """{"schema":21,"app":"raven"}"""
                val encrypted = bridge.encryptBackupV2(payload, "strong-passphrase-1234")
                assertEquals(payload, bridge.decryptBackupAny(encrypted, "strong-passphrase-1234"))

                val pinRecord = bridge.hashPinV2("246810")
                assertTrue(bridge.verifyPin("246810", pinRecord))
                assertFalse(bridge.verifyPin("000000", pinRecord))
            }
        } finally {
            cleanupDb(dbFile)
        }
    }

    @Test
    fun db_invalidation_fts4_cjk_incognito_and_settings_roundtrip() = runTest {
        val dbFile = Files.createTempFile("raven_p1_db_", ".db")
        try {
            RavenCoreBridge.open(dbFile.toString()).use { bridge ->
                assertEquals(21, bridge.healthCheck().dbUserVersion)
                assertFalse(bridge.isDatastoreV1Migrated())
                bridge.markDatastoreV1Migrated()
                assertTrue(bridge.isDatastoreV1Migrated())

                bridge.settingPutString("active_site_id", "hanime1")
                assertEquals("hanime1", bridge.settingGetString("active_site_id"))
                bridge.settingPutBool("stream_cache_enabled", false)
                assertEquals(false, bridge.settingGetBool("stream_cache_enabled"))

                val eventDeferred = CompletableDeferred<DbInvalidationEventModel>()
                val collector = CoroutineScope(Dispatchers.Default).launch {
                    val event = bridge.dbInvalidations.first { it.tables.contains("favorites") }
                    eventDeferred.complete(event)
                }
                // Wait briefly using real time (not virtual test clock) for SharedFlow subscription.
                runBlocking {
                    withTimeout(3_000) {
                        while (eventDeferred.isActive) {
                            bridge.upsertFavorite(
                                FavoriteRecordModel(
                                    siteId = "ehentai",
                                    kind = "COMIC",
                                    targetId = "g-42",
                                    title = "渡鸦星空幻想曲",
                                    url = "https://example.test/g/42",
                                    addedAt = 1_700_000_000L,
                                ),
                            )
                            delay(25)
                        }
                    }
                }
                val event = withTimeout(3_000) { eventDeferred.await() }
                collector.cancel()
                assertTrue(event.tables.contains("favorites"))

                val hits = bridge.searchLibrary("星空", 10)
                assertEquals(1, hits.size)
                assertEquals("g-42", hits.first().targetId)

                bridge.setSiteIncognito("hanime1", true)
                assertTrue(bridge.isIncognito("hanime1"))
                assertFalse(bridge.isIncognito("ehentai"))
                bridge.setGlobalIncognito(true)
                assertTrue(bridge.isIncognito("ehentai"))
            }
        } finally {
            cleanupDb(dbFile)
        }
    }

    @Test
    fun image_validation_and_loopback_media_proxy_roundtrip() = runTest {
        val dbFile = Files.createTempFile("raven_p1_proxy_", ".db")
        val pngBytes = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
        )
        val upstream = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val mediaBody = "raven-proxy-stream-body".encodeToByteArray()
        upstream.createContext("/video.mp4") { exchange ->
            exchange.responseHeaders.add("Content-Type", "video/mp4")
            exchange.sendResponseHeaders(200, mediaBody.size.toLong())
            exchange.responseBody.use { it.write(mediaBody) }
        }
        upstream.start()
        try {
            RavenCoreBridge.open(dbFile.toString()).use { bridge ->
                val validated = bridge.validateImageBytes(pngBytes)
                assertEquals("png", validated.format)
                assertEquals("image/png", validated.mimeType)

                val status = bridge.startMediaProxy()
                assertTrue(status.running)
                assertTrue(status.port > 0)

                val proxyUrl = bridge.registerProxyStream(
                    ProxyStreamRequest(
                        streamId = "s1",
                        targetUrl = "http://127.0.0.1:${upstream.address.port}/video.mp4",
                        contentType = "video/mp4",
                    ),
                )
                val httpClient = HttpClient.newHttpClient()
                val okResp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(proxyUrl)).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray(),
                )
                assertEquals(200, okResp.statusCode())
                assertEquals("raven-proxy-stream-body", okResp.body().decodeToString())

                val unauthUrl = proxyUrl.substringBefore("?token=")
                val forbiddenResp = httpClient.send(
                    HttpRequest.newBuilder(URI.create(unauthUrl)).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray(),
                )
                assertEquals(403, forbiddenResp.statusCode())

                bridge.unregisterProxyStream("s1")
                bridge.stopMediaProxy()
            }
        } finally {
            upstream.stop(0)
            cleanupDb(dbFile)
        }
    }

    private fun hexToBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { i ->
        hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }

    private fun cleanupDb(dbFile: java.nio.file.Path) {
        dbFile.deleteIfExists()
        dbFile.resolveSibling("${dbFile.fileName}-wal").deleteIfExists()
        dbFile.resolveSibling("${dbFile.fileName}-shm").deleteIfExists()
    }
}
