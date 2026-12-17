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
import okhttp3.OkHttpClient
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

        val payloads = shipped.models.associate { entry ->
            val url = "https://models.raven.test/${entry.id}.zip"
            val bytes = checkpoint(entry.scale)
            url to (entry.copy(
                url = url,
                fallbackUrl = "",
                sizeBytes = bytes.size.toLong(),
                sha256 = sha256Hex(bytes),
            ) to bytes)
        }
        val localClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val bodyBytes = payloads[request.url.toString()]?.second
                    ?: error("Unexpected URL in offline test: ${request.url}")
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(bodyBytes.toResponseBody("application/zip".toMediaType()))
                    .build()
            }
            .build()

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
