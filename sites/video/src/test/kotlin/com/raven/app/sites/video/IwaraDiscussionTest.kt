package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteException
import kotlinx.serialization.json.jsonObject
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IwaraDiscussionTest {
    private val http = FakeHttpClientAdapter()
    private val site = IwaraSitePlugin(http, InMemorySiteSessionStore())

    @Test
    fun videoPagesUseRawOffsetsAndKeepImageIdsSeparate() = runTest {
        val rows = (1..11).joinToString(",") { """{"id":"$it","body":"row $it"}""" }
        val api = "https://apiq.iwara.tv"
        val video = "https://www.iwara.tv/video/vid123"
        http.onGet("$api/video/vid123/comments?limit=12&page=0", body = """{"count":13,"results":[{},$rows]}""")
        http.onGet("$api/video/vid123/comments?limit=12&page=1", body = """{"count":13,"results":[{"body":"last"}]}""")
        http.onGet("$api/image/vid123/comments?limit=12&page=0", body = """{"results":[{"id":"1","body":"photo"}]}""")
        val source = requireNotNull(site.workFeatures().comments)
        val first = source.loadComments(video, 0)
        assertEquals("video/vid123", first.targets?.subjectId)
        assertEquals(11, first.comments.size)
        assertEquals(12, first.nextOffset)
        assertEquals(13, first.total)
        assertEquals("11", source.loadComments(video, 11).comments.single().id)
        val last = source.loadComments(video, 12)
        assertEquals("last", last.comments.single().body)
        assertTrue(requireNotNull(last.targets).replyCounts.isEmpty())
        assertNull(last.nextOffset)
        val photo = source.loadComments("https://www.iwara.tv/image/vid123", 0)
        assertEquals("image/vid123", photo.targets?.subjectId)
        assertEquals(setOf("1"), photo.targets?.replyCounts?.keys)
    }

    @Test
    fun publicDiscussionFramesKeepOriginalRowIdsAvatarsAndNextOffset() {
        val rows = (1..10).joinToString(",") { """{"id":"$it","body":"ignored"}""" }
        val raw = """{"count":25,"results":[$rows,{},
            {"body":"  final   row ","createdAt":"2024-01-01T12:34","user":{"username":"A",
            "avatar":{"id":"picture","name":"a b.jpg"}}}]}"""
        val expected = iwaraDiscussion(IwaraPayloadParser.parseJson(raw).jsonObject, "image/123", 22)
        assertEquals("row:23", expected.comments.single().id)
        assertEquals(24, expected.nextOffset)
        assertEquals("final row", expected.comments.single().body)
        assertTrue(requireNotNull(expected.targets).replyCounts.isEmpty())
        if (RustParsers.available) {
            assertEquals(expected, nativeIwaraDiscussion(raw, "image/123", 22))
            assertNull(nativeIwaraDiscussion("""{"results":{}}""", "image/123", 0))
        }
    }

    @Test
    fun rejectsUnrelatedHostsAndMalformedResults() = runTest {
        http.onGet("https://apiq.iwara.tv/video/vid123/comments?limit=12&page=0", body = """{"count":0}""")
        val source = requireNotNull(site.workFeatures().comments)
        listOf("example.org", "www.iwara.tv").forEach { host ->
            val failure = runCatching { source.loadComments("https://$host/video/vid123", 0) }
            assertTrue(failure.exceptionOrNull() is SiteException.ParseError)
        }
    }
}
