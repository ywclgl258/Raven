package com.raven.app.core.media.download.file

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raven.app.core.media.playback.MediaTransportDataSourceFactory
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AudioFileDownloadSourceStreamingAndroidTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun stubClient(body: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain -> body(chain.request()) }
            .build()

    @Test
    fun interruptedOrCancelledAudioStreamLeavesZeroPartOrTargetFiles() = runBlocking {
        val dir = temp.newFolder("audio")
        val target = File(dir, "01.mp3")
        val part = File(dir, "01.mp3.part")

        var calls = 0
        val failingFactory = MediaTransportDataSourceFactory(
            mediaClient = stubClient { req ->
                calls++
                val failingSource = object : Source {
                    private var sent = false
                    override fun read(sink: Buffer, byteCount: Long): Long {
                        if (!sent) {
                            sent = true
                            val chunk = "first-audio-chunk".toByteArray()
                            sink.write(chunk)
                            return chunk.size.toLong()
                        }
                        throw IOException("stream severed mid-body")
                    }
                    override fun timeout(): Timeout = Timeout.NONE
                    override fun close() = Unit
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        object : ResponseBody() {
                            override fun contentType() = null
                            override fun contentLength() = -1L
                            override fun source() = failingSource.buffer()
                        },
                    )
                    .build()
            },
            siteRegistryProvider = { SiteRegistry(emptyList()) },
        )

        val ok = AudioFileDownloadSource(failingFactory).fetch(
            SiteId.ASMR100,
            FileUnit("t1", "01.mp3", url = "https://cdn.example.test/01.mp3"),
            target,
        )
        assertFalse(ok)
        assertEquals(1, calls)
        assertFalse("part file must be cleaned up on failure", part.exists())
        assertFalse("target file must not exist on failure", target.exists())

        val cancelTarget = File(dir, "02.mp3")
        val cancelPart = File(dir, "02.mp3.part")
        val cancellingFactory = MediaTransportDataSourceFactory(
            mediaClient = stubClient { req ->
                val cancelSource = object : Source {
                    private var sent = false
                    override fun read(sink: Buffer, byteCount: Long): Long {
                        if (!sent) {
                            sent = true
                            val chunk = "first-chunk".toByteArray()
                            sink.write(chunk)
                            return chunk.size.toLong()
                        }
                        throw CancellationException("caller cancelled")
                    }
                    override fun timeout(): Timeout = Timeout.NONE
                    override fun close() = Unit
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        object : ResponseBody() {
                            override fun contentType() = null
                            override fun contentLength() = -1L
                            override fun source() = cancelSource.buffer()
                        },
                    )
                    .build()
            },
            siteRegistryProvider = { SiteRegistry(emptyList()) },
        )
        val deferred = async {
            AudioFileDownloadSource(cancellingFactory).fetch(
                SiteId.ASMR100,
                FileUnit("t2", "02.mp3", url = "https://cdn.example.test/02.mp3"),
                cancelTarget,
            )
        }
        val cancelled = runCatching { deferred.await() }.exceptionOrNull()
        assertTrue(cancelled is CancellationException)
        assertFalse("part file must be cleaned up on cancel", cancelPart.exists())
        assertFalse("target file must not exist on cancel", cancelTarget.exists())
    }

    @Test
    fun range_ignored_restarts_without_append() = runBlocking {
        val dir = temp.newFolder("audio-range-ignored")
        val target = File(dir, "01.mp3")
        val part = File(dir, "01.mp3.part")
        part.writeText("stale-prefix-bytes")
        val payload = "clean-full-audio-payload"
        val factory = MediaTransportDataSourceFactory(
            mediaClient = stubClient { req ->
                val bytes = payload.toByteArray()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(
                        object : ResponseBody() {
                            override fun contentType() = null
                            override fun contentLength() = bytes.size.toLong()
                            override fun source() = Buffer().write(bytes)
                        },
                    )
                    .build()
            },
            siteRegistryProvider = { SiteRegistry(emptyList()) },
        )

        val ok = AudioFileDownloadSource(factory).fetch(
            SiteId.ASMR100,
            FileUnit("t1", "01.mp3", url = "https://cdn.example.test/01.mp3"),
            target,
        )
        assertTrue(ok)
        assertEquals(payload, target.readText())
        assertFalse("part file must be cleaned up after publish", part.exists())
    }
}
