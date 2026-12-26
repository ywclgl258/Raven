package com.raven.app.sites.audio

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteParsedResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class Asmr100TrackPipelineTest {
    @Test
    fun trackProjectionKeepsImageOnlyWorkAndDoesNotReplayDeclinedBody() = runTest {
        assumeTrue(RustParsers.load())
        val requests = mutableListOf<String>()
        val http = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse = error("Unexpected additional GET")

            override suspend fun fetchAndParse(
                request: SiteHttpRequest, parseOp: Int, bodyMode: Int, parsePrefix: ByteArray,
                parseSuffix: ByteArray, parseArgument: Long, parseLimit: Int, parseAscending: Boolean,
            ): SiteParsedResponse {
                assertEquals(46, parseOp)
                assertEquals(0, bodyMode)
                requests += request.url
                if (requests.size == 2) {
                    val body = """[{"type":"image","title":"Cover.jpg"}]""".encodeToByteArray()
                    return SiteParsedResponse(SiteHttpResponse(200, request.url, body = body), null)
                }
                val frame = RustParsers.encodePacket {
                    flag(true)
                    flag(true)
                    int(0)
                    int(0)
                    int(3)
                    int(0)
                    int(0)
                    int(0)
                }
                return SiteParsedResponse(SiteHttpResponse(200, request.url), frame)
            }
        }
        val plugin = Asmr100SitePlugin(http)
        val projected = plugin.loadTracks(123)
        assertTrue(projected.imageOnly)
        assertEquals(3, projected.summary.imageCount)
        val original = plugin.loadTracks(124)
        assertTrue(original.imageOnly)
        assertEquals(1, original.summary.imageCount)
        assertEquals(listOf("123?v=2", "124?v=2"), requests.map { it.substringAfter("/api/tracks/") })
    }
}
