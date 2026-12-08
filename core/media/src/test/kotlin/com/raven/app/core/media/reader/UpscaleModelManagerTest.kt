package com.raven.app.core.media.reader

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpscaleModelManagerTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `downloads verifies and unpacks the model package`() = runBlocking {
        val paramBytes = "param-data".toByteArray()
        val binBytes = ByteArray(2048) { (it % 251).toByte() }
        val packageBytes = buildZip(paramBytes, binBytes)
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(packageBytes)))
        server.start()

        try {
            val entry = UpscaleModelEntry(
                id = "test-model",
                displayName = "Test",
                description = "Test model",
                scale = 2,
                sizeBytes = packageBytes.size.toLong(),
                sha256 = sha256Hex(packageBytes),
                url = server.url("/model.zip").toString(),
                paramName = "model.param",
                binName = "model.bin",
                inputName = "in0",
                outputName = "out0",
                prePad = 18,
                internalCrop = true,
                license = "MIT",
            )
            val manager = UpscaleModelManager(
                modelRoot = File(temp.root, "models"),
                cacheDir = File(temp.root, "cache"),
                catalog = UpscaleModelCatalog(version = 1, defaultModelId = entry.id, models = listOf(entry)),
                httpClient = OkHttpClient(),
            )
            manager.download()
            val state = withTimeout(10_000L) {
                manager.state.first { it is UpscaleModelState.Ready || it is UpscaleModelState.Failed }
            }
            assertTrue("state=$state", state is UpscaleModelState.Ready)
            val ready = manager.readyModel()
            assertTrue(ready != null)
            assertArrayEquals(paramBytes, File(ready!!.paramPath).readBytes())
            assertArrayEquals(binBytes, File(ready.binPath).readBytes())
        } finally {
            server.shutdown()
        }
    }

    private fun buildZip(param: ByteArray, bin: ByteArray): ByteArray {
        val buffer = java.io.ByteArrayOutputStream()
        ZipOutputStream(buffer).use { zip ->
            zip.putNextEntry(ZipEntry("model.param"))
            zip.write(param)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("model.bin"))
            zip.write(bin)
            zip.closeEntry()
        }
        return buffer.toByteArray()
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02X".format(it) }
}
