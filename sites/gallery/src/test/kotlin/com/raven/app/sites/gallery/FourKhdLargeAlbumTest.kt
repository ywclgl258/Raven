package com.raven.app.sites.gallery

import com.raven.app.core.model.SiteException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FourKhdLargeAlbumTest {
    private val http = FakeHttpClientAdapter()
    private val source = FourKhdSitePlugin(http).gallerySource
    private val url = "https://www.4khd.com/content/14/large.html"

    @Test
    fun opensFortyPagesWithoutFetchingTheWholeAlbumAndRestoresTheLastImage() = runTest {
        http.stubHtml(url, article(1))
        val detail = source.loadGalleryDetail(url)
        assertEquals(781, detail.pageCount)
        assertEquals("20", detail.item.extra["albumBlockSize"])
        assertEquals(listOf(url), http.recordedRequests.map { it.url })
        assertEquals(20, detail.pages.count { it.imageUrl.isNotEmpty() })
        assertEquals("$url/40#781-40-0", detail.pages.last().pageUrl)
        http.stubHtml("$url/33", article(33))
        assertEquals(image(641), source.loadGalleryPage(detail, 641).imageUrl)
        assertEquals(image(660), source.resolvePageImage("$url/33#660-33-19").imageUrl)
        http.stubHtml("$url/40", article(40, 781..781))
        val restarted = FourKhdSitePlugin(http).gallerySource
        assertEquals(image(781), restarted.loadGalleryPage(detail, 781).imageUrl)
        assertEquals(listOf(url, "$url/33", "$url/40"), http.recordedRequests.map { it.url })
    }

    @Test
    fun rejectsBadBlocksAndRetriesWithoutShiftingOrCachingTheirImages() = runTest {
        http.stubHtml(url, article(1))
        val detail = source.loadGalleryDetail(url)
        for (invalid in listOf(article(2, 21..39), article(2, 1..20), article(3))) {
            http.stubHtml("$url/2", invalid)
            val failure = runCatching { source.loadGalleryPage(detail, 21) }.exceptionOrNull()
            assertTrue(failure is SiteException.ParseError)
        }
        http.stubHtml("$url/2", article(2))
        assertEquals(image(21), source.loadGalleryPage(detail, 21).imageUrl)
        assertEquals(5, http.recordedRequests.size)
    }

    @Test
    fun verifiesTheEmptyFooterWithoutDownloadingEveryBlock() = runTest {
        http.stubHtml(url, article(1, total = 80, linksCount = 5))
        http.stubHtml("$url/5", article(5, IntRange.EMPTY, total = 80, linksCount = 5))
        val detail = source.loadGalleryDetail(url)
        assertEquals(80, detail.pageCount)
        assertEquals(listOf(url, "$url/5"), http.recordedRequests.map { it.url })
        http.stubHtml("$url/4", article(4, total = 80, linksCount = 5))
        assertEquals(image(80), source.loadGalleryPage(detail, 80).imageUrl)
    }

    @Test
    fun extraPageWithPicturesIsNotDroppedWhenTheTitleUndercounts() = runTest {
        http.stubHtml(url, article(1, total = 20, linksCount = 2))
        http.stubHtml("$url/2", article(2, 21..23, total = 20, linksCount = 2))
        assertEquals(23, source.loadGalleryDetail(url).pageCount)
    }

    @Test
    fun smallAlbumWithExactPagerIndexesOnDemand() = runTest {
        http.stubHtml(url, article(1, total = 65, linksCount = 4))
        val detail = source.loadGalleryDetail(url)
        assertEquals(65, detail.pageCount)
        assertEquals(listOf(url), http.recordedRequests.map { it.url })
        assertEquals("$url/4#65-4-4", detail.pages.last().pageUrl)
    }

    @Test
    fun unverifiedLargeCountsCannotScheduleExtraRequests() = runTest {
        val first = article(1)
        for (invalid in listOf(
            first.replace("781photos", "8000photos"),
            first.replace("$url/33", "$url/34"),
            article(1, 1..19),
            first.replace("781photos", "unknown"),
        )) {
            http.stubHtml(url, invalid)
            assertTrue(runCatching { source.loadGalleryDetail(url) }.exceptionOrNull() is SiteException.ParseError)
        }
        assertTrue(http.recordedRequests.all { it.url == url })
    }

    private fun image(number: Int) = "https://i0.wp.com/pic.4khd.com/set/$number.webp"

    private fun article(
        page: Int,
        numbers: IntRange = (page - 1) * 20 + 1..page * 20,
        total: Int = 781,
        linksCount: Int = 40,
    ): String {
        val links = (1..linksCount).joinToString("") {
            if (it == page) """<li class="numpages current"><span>$it</span></li>"""
            else """<li class="numpages"><a class="page-numbers" href="$url/$it">$it</a></li>"""
        }
        val images = numbers.joinToString("") { """<img src="${image(it)}">""" }
        return """<title>Sample [804MB-${total}photos] - 4KHD</title>
            <div class="entry-content">$images</div><ul class="page-links">$links</ul>"""
    }
}
