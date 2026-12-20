package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class Manwa2ChapterPaginationTest {
    @Test
    fun migratedCataloguePinsTheApprovedDestinationBeforePost() = runTest {
        for (host in listOf("www.manwacx.cc", "www.manwacs.cc")) {
            val http = FakeHttpClientAdapter()
            http.onMatch({ it.url == "https://manwauu.cc/cate?page=1" }) {
                FakeHttpClientAdapter.htmlResponse("https://$host/cate?page=1", "<html></html>")
            }
            val plugin = Manwa2SitePlugin(http)
            assertEquals(host, plugin.resolveActualHost())
            assertEquals(host, plugin.resolveActualHost())
            assertEquals(1, http.recordedRequests.size)
            assertEquals(false, plugin.descriptor.matchesHost("$host.example.org"))
            val headers = plugin.apiHeaders(host)
            assertEquals(null, headers["Authorization"])
            assertEquals(null, headers["Cookie"])
        }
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

    @Test
    fun thirdPageKeepsTheSwitchedCdnDuringForcedReload() = runTest {
        val source = chapterPlugin { images(it) }.gallerySource
        val original = source.loadGalleryDetail(CHAPTER_URL).pages[2]
        val switched = requireNotNull(source.reloadUrlOnError(SiteException.Network("offline"), original))
        val detail = source.loadGalleryDetail(switched)
        val page = source.loadGalleryPage(detail, 3, forceReload = true)
        assertEquals(3, page.index)
        assertEquals(switched, page.pageUrl)
        assertEquals(Manwa2SitePlugin.CDN_HOSTS[1], ComicUrl.parse(page.imageUrl)?.host)
        assertEquals("/301/3.webp", ComicUrl.parse(page.imageUrl)?.encodedPath)
    }

    @Test
    fun declaredEleventhPageCannotCompleteOrCacheTheFirstTen() = runTest {
        var overLimit = true
        val requests = mutableListOf<Int>()
        val source = chapterPlugin { page ->
            requests += page
            if (overLimit) images(page).replace(":3}", ":11}") else images(page)
        }.gallerySource
        val failure = runCatching { source.loadGalleryDetail(CHAPTER_URL) }.exceptionOrNull()
        assertEquals((1..10).toList(), requests)
        assertEquals(true, failure is SiteException.ParseError && failure.message.orEmpty().contains("不完整"))
        overLimit = false
        requests.clear()
        assertEquals(3, source.loadGalleryDetail(CHAPTER_URL).pages.size)
        assertEquals(listOf(1, 2, 3), requests)
    }
}
