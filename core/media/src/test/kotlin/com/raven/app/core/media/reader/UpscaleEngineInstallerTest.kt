package com.raven.app.core.media.reader

import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import com.raven.app.core.network.RavenHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpscaleEngineInstallerTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `selects the engine published for the preferred device abi`() {
        val arm64 = engine(abi = "arm64-v8a", sha256 = "AA")
        val v7a = engine(abi = "armeabi-v7a", sha256 = "BB")
        assertEquals(arm64, selectUpscaleEngine(listOf(v7a, arm64), listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals(v7a, selectUpscaleEngine(listOf(v7a, arm64), listOf("armeabi-v7a")))
        assertNull(selectUpscaleEngine(listOf(arm64), listOf("x86_64")))
    }

    @Test
    fun `only a fully sized artifact counts as installed`() {
        val entry = engine(abi = "arm64-v8a", sha256 = "AA")
        val partial = File(temp.root, "libncnn.so")
        partial.writeBytes(ByteArray(16))
        assertTrue(!upscaleEngineFileMatches(partial, entry))
        partial.writeBytes(ByteArray(entry.sizeBytes.toInt()))
        assertTrue(upscaleEngineFileMatches(partial, entry))
    }

    @Test
    fun `downloads verifies and installs the engine`() = runBlocking {
        val payload = ByteArray(4096) { (it % 251).toByte() }
        val entry = engine(abi = "arm64-v8a", sha256 = sha256Hex(payload), sizeBytes = payload.size.toLong())
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(payload)))
        server.start()
        try {
            val installer = installer(entry, server.url("/libncnn.so").toString())
            installer.download()
            val state = withTimeout(10_000L) {
                installer.state.first { it is UpscaleEngineState.Ready || it is UpscaleEngineState.Failed }
            }
            assertTrue("state=$state", state is UpscaleEngineState.Ready)
            val installed = File(requireNotNull(installer.verifiedPathForLoad()))
            assertArrayEquals(payload, installed.readBytes())
            installed.writeBytes(ByteArray(payload.size))
            assertNull(installer.verifiedPathForLoad())
            assertTrue(installer.state.value is UpscaleEngineState.Failed)
            assertNull(installer.installedPath())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `rejects an engine whose digest does not match`() = runBlocking {
        val payload = ByteArray(2048) { 7 }
        val entry = engine(abi = "arm64-v8a", sha256 = sha256Hex(payload), sizeBytes = payload.size.toLong())
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(Buffer().write(ByteArray(payload.size))))
        server.enqueue(MockResponse().setBody(Buffer().write(payload)))
        server.start()
        try {
            val installer = installer(entry, server.url("/libncnn.so").toString())
            withTimeout(10_000L) {
                val retry = async(Dispatchers.Unconfined) {
                    val failed = installer.state.first { it is UpscaleEngineState.Failed }
                    assertTrue((failed as UpscaleEngineState.Failed).message.contains("SHA-256"))
                    assertNull(installer.installedPath())
                    installer.download()
                }
                installer.download()
                retry.await()
            }
            withTimeout(10_000L) { installer.state.first { it is UpscaleEngineState.Ready } }
            assertEquals(2, server.requestCount)
            assertArrayEquals(payload, File(requireNotNull(installer.verifiedPathForLoad())).readBytes())
        } finally {
            server.shutdown()
        }
    }

    private fun installer(entry: UpscaleEngineEntry, url: String) = UpscaleEngineInstaller(
        engineRoot = File(temp.root, "engine"),
        cacheDir = File(temp.root, "cache"),
        supportedAbis = listOf("arm64-v8a"),
        catalog = UpscaleModelCatalog(
            version = 1,
            defaultModelId = "model",
            models = emptyList(),
            engines = listOf(entry.copy(url = url)),
        ),
        httpClient = RavenHttpClient(),
    )

    private fun engine(
        abi: String,
        sha256: String,
        sizeBytes: Long = 4096L,
    ) = UpscaleEngineEntry(
        abi = abi,
        libName = "libncnn.so",
        sizeBytes = sizeBytes,
        sha256 = sha256,
        url = "https://example.invalid/libncnn.so",
        license = "BSD-3-Clause",
    )

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02X".format(it) }
}
