package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpResponse
import java.nio.ByteBuffer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComicAccessRegressionTest {
    @Test
    fun wordPageMatchesSortedDistinctForDenseAndSparseIds() = runTest {
        val dense = List(137) { (it * 41 % 89) + 1 }
        val sparse = dense + listOf(Int.MAX_VALUE, Int.MAX_VALUE, 500_000)
        for (ids in listOf(emptyList(), dense, sparse, listOf(63, 1), listOf(64, 1))) {
            val data = ByteBuffer.allocate((ids.size + 1) * 4).putInt(ids.size)
            ids.forEach(data::putInt)
            val unique = ids.distinct().sorted()
            for (oldest in listOf(false, true)) {
                val ordered = if (oldest) unique else unique.asReversed()
                for (offset in listOf(0, 12, 84, unique.size, Int.MAX_VALUE)) {
                    val page = pageWordMatches(data.array(), offset, oldest)
                    assertEquals(ordered.drop(offset).take(HitomiSitePlugin.PAGE_SIZE), page.ids)
                    assertEquals(unique.size, page.totalCount)
                }
            }
        }
    }

    @Test
    fun largeWordResultsStayPackedAndPageInBothDirections() = runTest {
        val count = 510_000
        val data = ByteBuffer.allocate((count + 1) * 4).putInt(count)
        repeat(count) { data.putInt(it + 1) }
        val page = pageWordMatches(data.array(), 12, oldest = false)
        assertEquals(count, page.totalCount)
        assertEquals((count - 12 downTo count - 23).toList(), page.ids)
        val repeated = ByteBuffer.allocate(20).putInt(4).putInt(3).putInt(2).putInt(2).putInt(1)
        assertEquals(listOf(1, 2, 3), pageWordMatches(repeated.array(), 0, true).ids)
        val huge = ByteBuffer.allocate(4).putInt(Int.MAX_VALUE).array()
        for (invalid in listOf(ByteBuffer.allocate(8).putInt(1).putInt(-1).array(), huge, byteArrayOf())) {
            assertTrue(runCatching { pageWordMatches(invalid, 0, false) }.exceptionOrNull() is SiteException.ParseError)
        }
    }

    @Test
    fun chapterWithOnlyPaymentNoticeIsNotReportedAsLayoutDamage() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText("https://jmcomic-zzz.one/photo/500010", """
            <h1 class="pull-left">Example</h1>
            <div class="scramble-page thewayhome"><span><a href="/payment?from=reader"><img src="/notice.jpg"></a></span></div>
        """)
        val plugin = JmcomicSitePlugin(http)
        val error = runCatching { plugin.loadChapter("500010", false) }.exceptionOrNull()
        assertTrue(error is SiteException.Unsupported)
    }

    @Test
    fun invalidSearchRedirectIsNotAMirrorOutage() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ it.url.contains("/search/photos") }) { request ->
            SiteHttpResponse(301, request.url, mapOf("Location" to listOf("/error/invalid_search")))
        }
        val plugin = JmcomicSitePlugin(http)
        val error = runCatching { plugin.executeFeed(FeedRequest(SiteId.JMCOMIC, query = "a")) }.exceptionOrNull()
        assertTrue(error is SiteException.Unsupported)
        assertEquals(1, http.recordedRequests.count { it.url.contains("/search/photos") })
    }
}
