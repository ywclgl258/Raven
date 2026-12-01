package com.raven.app.core.media.playback

import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StreamSubtitle
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class AudioSubtitleLoaderTest {
    private val source = StreamSubtitle("https://cdn.example/sub.lrc", "sub.lrc", "lrc")
    private val site = SiteId.of("asmr100")

    private fun loader(response: (SiteHttpRequest) -> SiteHttpResponse): AudioSubtitleLoader =
        AudioSubtitleLoader(object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest) = response(request)
        }, CustomAppDispatchers(Dispatchers.Unconfined))

    @Test fun decodesRangeFromIsolatedMediaRequest() = runTest {
        val text = "[00:01.00]字幕"
        val bytes = ("\uFEFF" + text).toByteArray(Charsets.UTF_16LE)
        val loader = loader { request ->
            assertEquals(site, request.siteId)
            assertEquals(SiteRequestKind.MEDIA, request.kind)
            assertEquals(RequestSessionScope.ISOLATED, request.sessionScope)
            assertFalse(request.allowCookies)
            assertEquals("bytes=0-2097152", request.rangeHeader)
            SiteHttpResponse(206, source.url, mapOf("Content-Range" to listOf("bytes 0-${bytes.lastIndex}/${bytes.size}")), bytes)
        }
        assertEquals(text, loader.load(site, source))
    }

    @Test fun decodesFullUtf8ResponseFromServerIgnoringRange() = runTest {
        val bytes = "\uFEFFWEBVTT\n\n00:00:00.000 --> 00:00:01.000\n字幕".toByteArray()
        val loader = loader { SiteHttpResponse(200, source.url, body = bytes) }
        assertEquals(bytes.toString(Charsets.UTF_8).drop(1), loader.load(site, source))
    }

    @Test fun rejectsIncompleteSubtitleAndHttpFailure() {
        for (response in listOf(
            SiteHttpResponse(206, source.url, mapOf("Content-Range" to listOf("bytes 0-1/100")), byteArrayOf(65, 66)),
            SiteHttpResponse(200, source.url, body = ByteArray(MAX_SUBTITLE_BYTES + 1)),
            SiteHttpResponse(403, source.url),
        )) {
            assertThrows(IOException::class.java) { runTest { loader { response }.load(site, source) } }
        }
    }
}
