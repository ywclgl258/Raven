package com.raven.app.core.media.playback

import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StreamSubtitle
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class RemoteSubtitleLoaderTest {
    private val site = SiteId.of("r34v")
    private val vtt = "WEBVTT\n\n00:00:00.000 --> 00:00:01.000\n字幕\n"

    private fun loader(response: (SiteHttpRequest) -> SiteHttpResponse): RemoteSubtitleLoader =
        RemoteSubtitleLoader(object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest) = response(request)
        }, CustomAppDispatchers(Dispatchers.Unconfined))

    @Test fun fetchesHttpsSubtitleBytes() = runTest {
        val subtitle = StreamSubtitle("https://cdn.example/sub.vtt", "中文", "vtt")
        val result = loader { request ->
            assertEquals(site, request.siteId)
            assertEquals("bytes=0-$MAX_SUBTITLE_BYTES", request.rangeHeader)
            SiteHttpResponse(200, subtitle.url, body = vtt.toByteArray())
        }.fetch(site, subtitle, emptyMap())
        assertEquals("text/vtt", result.mime)
        assertEquals(vtt.length, String(result.bytes).length)
    }

    @Test fun infersVttMimeWhenExtensionIsMissing() = runTest {
        val subtitle = StreamSubtitle("https://cdn.example/sub", "", "")
        val result = loader { SiteHttpResponse(200, subtitle.url, body = vtt.toByteArray()) }
            .fetch(site, subtitle, emptyMap())
        assertEquals("text/vtt", result.mime)
    }

    @Test fun rejectsPlainHttpSubtitle() {
        val subtitle = StreamSubtitle("http://cdn.example/sub.vtt", "中文", "vtt")
        assertThrows(IOException::class.java) {
            runTest { loader { SiteHttpResponse(200, subtitle.url, body = vtt.toByteArray()) }.fetch(site, subtitle, emptyMap()) }
        }
    }

    @Test fun rejectsOversizedSubtitle() {
        val subtitle = StreamSubtitle("https://cdn.example/sub.srt", "中文", "srt")
        assertThrows(IOException::class.java) {
            runTest {
                loader { SiteHttpResponse(200, subtitle.url, body = ByteArray(MAX_SUBTITLE_BYTES + 1)) }
                    .fetch(site, subtitle, emptyMap())
            }
        }
    }
}
