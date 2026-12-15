package com.raven.app.sites.comic

import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** S1: serial chapter identity comes from the site uuid, never from a list position. */
class MangacopyChapterIdentityTest {

    private fun jsonResp(req: SiteHttpRequest, body: String): SiteHttpResponse =
        FakeHttpClientAdapter.htmlResponse(
            url = req.url,
            html = body,
            code = 200,
            headers = mapOf("Content-Type" to listOf("application/json")),
        )

    @Test
    fun `serial chapter ids stay site native across reordered and reversed catalogues`() = runTest {
        val http = FakeHttpClientAdapter()
        var reversed = false
        http.onMatch({ req -> req.url.contains("/api/v3/comic2/stable-work") }) { req ->
            jsonResp(
                req,
                """{"code":200,"results":{"comic":{"name":"Stable","path_word":"stable-work","cover":""},"groups":{"default":{"path_word":"default"}}}}""",
            )
        }
        http.onMatch({ req -> req.url.contains("/api/v3/comic/stable-work/group/default/chapters") }) { req ->
            val rows = (1..3).map { """{"uuid":"uuid-$it","name":"第 $it 话"}""" }
            val ordered = if (reversed) rows.reversed() else rows
            jsonResp(req, """{"code":200,"results":{"total":3,"offset":0,"list":[${ordered.joinToString(",")}]}}""")
        }
        val mangacopy = MangacopySitePlugin(http)

        val forward = mangacopy.seriesSource.loadChapters("stable-work")
        assertEquals(listOf("stable-work:uuid-1", "stable-work:uuid-2", "stable-work:uuid-3"), forward.map { it.id })

        reversed = true
        val backward = mangacopy.seriesSource.loadChapters("stable-work")
        assertEquals(forward.map { it.id }.toSet(), backward.map { it.id }.toSet())
        assertEquals("stable-work:uuid-1", backward.last().id)
        assertEquals("uuid-3", backward.first().extra["chapterUuid"])
    }
}
