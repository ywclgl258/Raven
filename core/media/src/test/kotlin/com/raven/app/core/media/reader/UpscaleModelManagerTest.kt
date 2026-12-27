package com.raven.app.core.media.reader

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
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

class UpscaleModelManagerTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun installsBothScalesAndRejectsTampering() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val two = checkpoint(2)
            val four = checkpoint(4)
            val entries = listOf(2 to two, 4 to four).map { (scale, bytes) ->
                UpscaleModelEntry(
                    id = "quick-$scale", displayName = "QuickSRNet", description = "", scale = scale,
                    sizeBytes = bytes.size.toLong(), sha256 = sha256Hex(bytes),
                    url = server.url("/$scale").toString(), paramName = "quick.param", binName = "quick.bin",
                    inputName = "x0", outputName = "output", prePad = 4, internalCrop = false, license = "",
                )
            }
            val manager = UpscaleModelManager(
                File(temp.root, "models"), File(temp.root, "cache"),
                UpscaleModelCatalog(defaultModelId = entries.first().id, models = entries), RavenHttpClient(),
            )
            assertEquals(UpscaleModelState.NotDownloaded, manager.state.value)
            assertEquals((two.size + four.size).toLong(), manager.packageSizeBytes)
            server.enqueue(MockResponse().setBody(Buffer().write(two)))
            server.enqueue(MockResponse().setBody(Buffer().write(four.clone().also { it[0] = 0 })))
            server.enqueue(MockResponse().setBody(Buffer().write(four)))
            withTimeout(10_000L) {
                // Retry inline when the failure is published, before the failed coroutine can return.
                val retry = async(Dispatchers.Unconfined) {
                    val failed = manager.state.first { it is UpscaleModelState.Failed }
                    assertTrue((failed as UpscaleModelState.Failed).message.contains("SHA-256"))
                    assertNull(manager.readyModel(4))
                    manager.download()
                }
                manager.download()
                retry.await()
            }
            withTimeout(10_000L) { manager.state.first { it is UpscaleModelState.Ready } }
            assertEquals(3, server.requestCount)
            for (scale in listOf(2, 4)) {
                val ready = checkNotNull(manager.readyModel(scale))
                val graph = File(ready.paramPath).readText()
                assertTrue(graph.contains("x3 x4 0=${3 * scale * scale} "))
                assertTrue(graph.endsWith("PixelShuffle up 1 1 x4 output 0=$scale 1=0\n"))
                val weights = File(ready.binPath).readBytes()
                assertEquals(if (scale == 2) 91456 else 133072, weights.size)
                assertArrayEquals(byteArrayOf(0, 0, 0, 0, 1, 1), weights.copyOfRange(0, 6))
                assertEquals(8, weights.last().toInt())
            }
            manager.delete()
            assertNull(manager.readyModel(2))
            assertNull(manager.readyModel(4))
        } finally {
            server.shutdown()
        }
    }

    private fun checkpoint(scale: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val channels = 3 * scale * scale
        val sizes = listOf(3456, 128, 36864, 128, 36864, 128, channels * 32 * 36, channels * 4)
        ZipOutputStream(output).use { zip ->
            sizes.forEachIndexed { i, size ->
                zip.putNextEntry(ZipEntry("archive/data/$i"))
                zip.write(ByteArray(size) { (i + 1).toByte() })
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02X".format(it) }
}
