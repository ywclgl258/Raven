package com.raven.app.core.media.reader

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import com.raven.app.core.network.RavenHttpClient
import java.net.InetAddress
import java.net.ServerSocket
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UpscaleModelManagerAndroidTest {
    @Test
    fun downloadsVerifiesAndUnpacksTheDefaultModel() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shipped = checkNotNull(UpscaleModelCatalogLoader.load(context))
        assertEquals(setOf(2, 4), shipped.models.map { it.scale }.toSet())
        assertNotNull(shipped.defaultModel())

        val server = ServerSocket(0, 4, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        val payloadsByPath = shipped.models.associate { entry ->
            val bytes = checkpoint(entry.scale)
            val path = "/${entry.id}.zip"
            path to bytes
        }
        val thread = Thread {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    socket.use { s ->
                        val reader = s.getInputStream().bufferedReader()
                        val line = reader.readLine() ?: return@use
                        val path = line.split(' ').getOrNull(1).orEmpty()
                        while (reader.readLine().orEmpty().isNotEmpty()) Unit
                        val data = payloadsByPath[path]
                        val out = s.getOutputStream()
                        if (data == null) {
                            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        } else {
                            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Length: ${data.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            out.write(data)
                        }
                        out.flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val payloads = shipped.models.associate { entry ->
            val bytes = payloadsByPath.getValue("/${entry.id}.zip")
            val url = "http://127.0.0.1:${server.localPort}/${entry.id}.zip"
            url to (entry.copy(
                url = url,
                fallbackUrl = "",
                sizeBytes = bytes.size.toLong(),
                sha256 = sha256Hex(bytes),
            ) to bytes)
        }
        val localClient = RavenHttpClient()

        val manager = UpscaleModelManager(
            modelRoot = File(context.applicationContext.filesDir, "raven_sr/models"),
            cacheDir = context.applicationContext.cacheDir,
            catalog = shipped.copy(models = payloads.values.map { it.first }),
            httpClient = localClient,
        )
        try {
            manager.delete()
            manager.download()
            val state = withTimeout(30_000L) {
                manager.state.first {
                    it is UpscaleModelState.Ready || it is UpscaleModelState.Failed
                }
            }
            assertTrue("state=$state", state is UpscaleModelState.Ready)
            for (scale in listOf(2, 4)) {
                val ready = checkNotNull(manager.readyModel(scale))
                assertTrue(File(ready.paramPath).length() > 0L)
                assertTrue(File(ready.binPath).length() > 0L)
            }
        } finally {
            manager.delete()
            runCatching { server.close() }
            thread.join(1_000)
        }
    }

    private fun checkpoint(scale: Int): ByteArray {
        val output = ByteArrayOutputStream()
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
