package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HipmhChapterCatalogTest {
    private fun page(vararg ids: String, pages: Int? = null): String {
        val items = ids.joinToString(",") { """{"hid":"$it"}""" }
        val total = pages?.let { ""","total_pages":$it""" }.orEmpty()
        return """{"code":200,"data":{"items":[$items]$total}}"""
    }

    private fun site(respond: (Int) -> String): HipmhSitePlugin {
        var page = 0
        return HipmhSitePlugin(FakeHttpClientAdapter { request ->
            FakeHttpClientAdapter.htmlResponse(request.url, respond(++page))
        })
    }

    @Test
    fun onlyAnExplicitEmptyItemsArrayCanEstablishAnEmptyFirstBatch() = runTest {
        val invalid = listOf(
            "", "{", "[]", """{"code":200}""", """{"data":{}}""", """{"data":{"items":null}}""",
            """{"data":{"items":{}}}""", """{"code":403,"data":{"items":[]}}""",
            """{"data":{"items":[],"total":1}}""", """{"data":{"page":2,"items":[]}}""",
        )
        invalid.forEach { body ->
            val plugin = site { body }
            val error = suspendRunCatching { plugin.seriesSource.loadChapters("work") }.exceptionOrNull()
            assertTrue(error is SiteException.TruncatedCatalog)
            assertTrue(plugin.loadChapters("work").isEmpty())
        }
        assertTrue(site { page() }.seriesSource.loadChapters("work").isEmpty())
    }

    @Test
    fun missingOrRepeatedPromisedPageIsNotASuccessfulRefresh() = runTest {
        for (last in listOf(page(), """{"code":200}""", page("A", "B", "D"))) {
            val plugin = site { if (it == 1) page("A", "B", "D", pages = 2) else last }
            val error = suspendRunCatching { plugin.seriesSource.loadChapters("work") }.exceptionOrNull()
            assertTrue("Expected incomplete Hipmh catalogue, got $error", error is SiteException.TruncatedCatalog)
            assertEquals(SiteId.HIPMH, (error as SiteException).siteId)
        }
    }

    @Test
    fun missingChapterIdAmongValidOnesRejectsTheBaselineButStillAllowsPreview() = runTest {
        val plugin = site { page("A", " ", "C", "C", pages = 1) }
        val error = suspendRunCatching { plugin.seriesSource.loadChapters("work") }.exceptionOrNull()
        assertTrue("Expected incomplete Hipmh catalogue, got $error", error is SiteException.TruncatedCatalog)
        assertEquals(listOf("A", "C"), plugin.loadChapters("work").map { it.hid })
        val recovered = site { page("A", "B", "C", "C", pages = 1) }
        assertEquals(listOf("A", "B", "C"), recovered.seriesSource.loadChapters("work").map { it.id })
    }

    @Test
    fun earlierPageCountIsRememberedAndTheLimitCannotSilentlyTruncate() = runTest {
        val complete = site { page("h$it", pages = if (it == 1) 3 else null) }
        assertEquals(listOf("h1", "h2", "h3"), complete.seriesSource.loadChapters("work").map { it.id })
        val long = site { page("h$it", pages = HipmhSitePlugin.MAX_CHAPTER_PAGES + 1) }
        val error = suspendRunCatching { long.seriesSource.loadChapters("work") }.exceptionOrNull()
        assertTrue(error is SiteException.TruncatedCatalog)
    }

    @Test
    fun emptyFirstPageAndLenientDetailRemainReadable() = runTest {
        assertTrue(site { page(pages = 1) }.seriesSource.loadChapters("work").isEmpty())
        val partial = site { if (it == 1) page("A", pages = 2) else page() }
        assertEquals(listOf("A"), partial.loadChapters("work").map { it.hid })
    }

    @Test
    fun repeatedTitlesAndAppendicesRetainIdsAcrossTheHundredChapterBoundary() = runTest {
        val plugin = site { n ->
            val rows = if (n == 1) 1..100 else 101..102
            val items = rows.joinToString(",") { id ->
                val title = if (id == 102) "附录" else "同名"
                """{"hid":"c$id","title":"$title"}"""
            }
            """{"code":200,"data":{"items":[$items],"total_pages":2}}"""
        }
        val tail = plugin.seriesSource.loadChapters("work").drop(99)
        assertEquals(listOf("c100", "c101", "c102"), tail.map { it.id })
        assertEquals(listOf("同名", "同名", "附录"), tail.map { it.title })
    }
}
