package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class Manwa2ChapterPaginationTest {
    @Test
    fun migratedCataloguePinsTheApprovedDestinationBeforePost() = runTest {
        val http = FakeHttpClientAdapter()
        http.onMatch({ it.url == "https://manwauu.cc/cate?page=1" }) {
            FakeHttpClientAdapter.htmlResponse("https://www.manwacs.cc/cate?page=1", "<html></html>")
        }
        val plugin = Manwa2SitePlugin(http)
        assertEquals("www.manwacs.cc", plugin.resolveActualHost())
        assertEquals(false, plugin.descriptor.matchesHost("www.manwacs.cc.example.org"))
        val headers = plugin.apiHeaders("www.manwacs.cc")
        assertEquals(null, headers["Authorization"])
        assertEquals(null, headers["Cookie"])
    }

    @Test
    fun middlePageWithoutPaginationStillLoadsTheDeclaredLastPage() = runTest {
        val requestedPages = mutableListOf<Int>()
        val plugin = chapterPlugin { page ->
            requestedPages += page
            images(page, includePagination = page != 2)
        }

        val detail = plugin.gallerySource.loadGalleryDetail(CHAPTER_URL)
        assertEquals(listOf(1, 2, 3), detail.pages.map { it.index })
        assertEquals(listOf(1, 2, 3), requestedPages)

        plugin.gallerySource.loadGalleryDetail(CHAPTER_URL)
        assertEquals(listOf(1, 2, 3), requestedPages)
    }

    @Test
    fun missingOrEmptyLastPageDoesNotCacheThePrefixAndCanBeRetried() = runTest {
        for (incompletePage in listOf(PAGINATION_ONLY, """{"images":[],"pagination":{"totalPages":3}}""")) {
            var broken = true
            val requestedPages = mutableListOf<Int>()
            val plugin = chapterPlugin { page ->
                requestedPages += page
                if (page == 3 && broken) incompletePage else images(page)
            }

            val failure = runCatching { plugin.gallerySource.loadGalleryDetail(CHAPTER_URL) }.exceptionOrNull()
            assertEquals(SiteException.ParseError::class, failure?.let { it::class })
            assertEquals(listOf(1, 2, 3, 3, 3), requestedPages)

            broken = false
            requestedPages.clear()
            val recovered = plugin.gallerySource.loadGalleryDetail(CHAPTER_URL)
            assertEquals(listOf(1, 2, 3), recovered.pages.map { it.index })
            assertEquals(listOf(1, 2, 3), requestedPages)
        }
    }

    private fun chapterPlugin(responseData: (Int) -> String): Manwa2SitePlugin {
        val http = FakeHttpClientAdapter()
        http.onUrlText("https://manwauu.cc/cate?page=1", "<html></html>")
        http.onUrlText(
            "https://manwauu.cc/api/comic/777/chapters",
            """{"code":200,"data":[{"id":301,"title":"Chapter 1","sortId":"1"}]}""",
        )
        http.onMatch({ it.url.startsWith("https://manwauu.cc/api/comic/image/301?") }) { request ->
            val page = requireNotNull(ComicUrl.parse(request.url)?.queryParameter("page")?.toIntOrNull())
            FakeHttpClientAdapter.htmlResponse(request.url, """{"code":200,"data":${responseData(page)}}""")
        }
        return Manwa2SitePlugin(http)
    }

    private fun images(page: Int, includePagination: Boolean = true): String =
        """{"images":[{"url":"https://media.example/301/$page.webp"}]""" +
            (if (includePagination) ""","pagination":{"totalPages":3}""" else "") + "}"

    private companion object {
        const val CHAPTER_URL = "https://manwauu.cc/comic/777/301"
        const val PAGINATION_ONLY = """{"pagination":{"totalPages":3}}"""
    }
}
