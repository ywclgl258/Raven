package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteOriginalImage
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EhOriginalImageTest {
    @Test
    fun `E-Hentai retrieves the advertised original bytes in one account-scoped GET`() = runTest {
        val http = FakeHttpClientAdapter()
        val store = testSession()
        val source = EhentaiSitePlugin(http, store).gallerySource
        val originalBytes = byteArrayOf(
            0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 1, 0, 1, 0, 0x80.toByte(), 0, 0,
            0, 0, 0, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 2, 0x44, 0x01, 0, 0x3B,
        )
        http.onUrlText(PAGE, pageHtml(ORIGINAL))
        http.onUrl(ORIGINAL, SiteHttpResponse(200, ORIGINAL, body = originalBytes))

        val page = source.resolvePageImage(PAGE)
        val result = requireNotNull(source.originalImageSource).fetchOriginalImage(page, MAX_BYTES)

        assertArrayEquals(originalBytes, (result as SiteOriginalImage.Bytes).bytes)
        assertEquals(listOf(PAGE, ORIGINAL), http.recordedRequests.map { it.url })
        val request = http.recordedRequests.last()
        assertEquals(SiteHttpMethod.GET, request.method)
        assertEquals(SiteRequestKind.API, request.kind)
        assertEquals(RequestSessionScope.SITE, request.sessionScope)
        assertEquals(store.authEpoch(SiteId.EHENTAI), request.authEpoch)
        assertEquals(MAX_BYTES, request.maxResponseBytes)
        assertTrue(request.allowCookies)
        assertFalse(request.followRedirects)
        assertFalse(request.allowRetry)
        assertFalse(request.allowCache)
        assertFalse(request.headers.keys.any { it.equals("Cookie", true) || it.equals("Authorization", true) })
    }

    @Test
    fun `ExHentai shares the account epoch and returns a signed declared CDN URL without following it`() = runTest {
        val http = FakeHttpClientAdapter()
        val store = testSession()
        val source = ExhentaiSitePlugin(http, store).gallerySource
        val pageUrl = PAGE.replace("e-hentai.org", "exhentai.org")
        val originalUrl = ORIGINAL.replace("e-hentai.org", "exhentai.org")
        val location = "//img.hath.network/file.png?sig=a%2Bb%2Fc&part=1&part=2"
        http.onUrlText(pageUrl, pageHtml(originalUrl))
        http.onUrl(originalUrl, SiteHttpResponse(302, originalUrl, headers = mapOf("Location" to listOf(location))))

        val page = source.resolvePageImage(pageUrl)
        val result = requireNotNull(source.originalImageSource).fetchOriginalImage(page, MAX_BYTES)

        assertEquals("https:$location", (result as SiteOriginalImage.Location).url)
        assertEquals(listOf(pageUrl, originalUrl), http.recordedRequests.map { it.url })
        assertEquals(SiteId.EXHENTAI, http.recordedRequests.last().siteId)
        assertEquals(store.authEpoch(SiteId.EHENTAI), http.recordedRequests.last().authEpoch)
    }

    @Test
    fun `missing and mismatched advertisements never dispatch the origin GET`() = runTest {
        val advertisements = listOf(
            null,
            ORIGINAL.replace("https:", "http:"),
            ORIGINAL.replace("e-hentai.org", "exhentai.org"),
            ORIGINAL.replace("e-hentai.org", "e-hentai.org:8443"),
            ORIGINAL.replace("fullimg.php", "images/fullimg.php"),
            ORIGINAL.replace("gid=42", "gid=43"),
            ORIGINAL.replace("page=3", "page=4"),
            "$ORIGINAL&%70age=4",
            ORIGINAL.substringBefore("&key="),
        )
        for (advertisement in advertisements) {
            val http = FakeHttpClientAdapter()
            val source = EhentaiSitePlugin(http, testSession()).gallerySource
            http.onUrlText(PAGE, pageHtml(advertisement))

            val page = source.resolvePageImage(PAGE)
            val failure = runCatching {
                requireNotNull(source.originalImageSource).fetchOriginalImage(page, MAX_BYTES)
            }.exceptionOrNull()

            assertTrue("Unexpected result for $advertisement: $failure", failure is SiteException.NotFound)
            assertEquals(listOf(PAGE), http.recordedRequests.map { it.url })
        }
    }

    @Test
    fun `a page response from a different origin or work cannot advertise the native original`() = runTest {
        for (finalUrl in listOf(PAGE.replace("e-hentai.org", "outside.test"), PAGE.replace("42-3", "43-3"))) {
            val http = FakeHttpClientAdapter()
            val source = EhentaiSitePlugin(http, testSession()).gallerySource
            http.onUrlText(PAGE, pageHtml(ORIGINAL), finalUrl = finalUrl)

            val page = source.resolvePageImage(PAGE)

            assertNull(page.originalImageUrl)
            assertEquals(listOf(PAGE), http.recordedRequests.map { it.url })
        }
    }

    @Test
    fun `the original response rejects undeclared insecure and same-origin redirects`() = runTest {
        for (location in listOf(
            "https://hath.network.outside.test/image.png",
            "https://img.hath.network:8443/image.png",
            "https://user@img.hath.network/image.png",
            "http://img.hath.network/image.png",
            "/sign-in",
        )) {
            val http = FakeHttpClientAdapter()
            val source = EhentaiSitePlugin(http, testSession()).gallerySource
            http.onUrlText(PAGE, pageHtml(ORIGINAL))
            http.onUrl(ORIGINAL, SiteHttpResponse(302, ORIGINAL, headers = mapOf("Location" to listOf(location))))

            val page = source.resolvePageImage(PAGE)
            val failure = runCatching {
                requireNotNull(source.originalImageSource).fetchOriginalImage(page, MAX_BYTES)
            }.exceptionOrNull()

            assertTrue("Unexpected result for $location: $failure", failure is SiteException.ParseError)
            assertEquals(listOf(PAGE, ORIGINAL), http.recordedRequests.map { it.url })
        }
    }

    @Test
    fun `the original endpoint's rate limit quota and missing responses remain terminal site errors`() = runTest {
        val responses = listOf(
            SiteHttpResponse(429, ORIGINAL, headers = mapOf("Retry-After" to listOf("17"))),
            SiteHttpResponse(404, ORIGINAL),
            SiteHttpResponse(200, ORIGINAL, body = "<html>Image View Limit Exceeded</html>".encodeToByteArray()),
            SiteHttpResponse(302, ORIGINAL, headers = mapOf("Location" to listOf("https://ehgt.org/img/509s.gif"))),
        )
        for ((index, response) in responses.withIndex()) {
            val http = FakeHttpClientAdapter()
            val source = EhentaiSitePlugin(http, testSession()).gallerySource
            http.onUrlText(PAGE, pageHtml(ORIGINAL))
            http.onUrl(ORIGINAL, response)

            val page = source.resolvePageImage(PAGE)
            val failure = runCatching {
                requireNotNull(source.originalImageSource).fetchOriginalImage(page, MAX_BYTES)
            }.exceptionOrNull()

            when (index) {
                0 -> assertEquals(17L, (failure as SiteException.RateLimited).retryAfterSeconds)
                1 -> assertTrue(failure is SiteException.NotFound)
                else -> assertTrue(failure is SiteException.QuotaExceeded)
            }
            assertEquals(listOf(PAGE, ORIGINAL), http.recordedRequests.map { it.url })
        }
    }

    private fun pageHtml(original: String?): String =
        """<html><body><img id="img" src="https://img.hath.network/display.png">""" +
            original?.let { """<a href="${it.replace("&", "&amp;")}">Download original</a>""" }.orEmpty() +
            "</body></html>"

    private fun testSession() = InMemorySiteSessionStore().apply {
        saveCookies(SiteId.EHENTAI, mapOf("ipb_member_id" to "42", "ipb_pass_hash" to "fixture_cookie_value"))
    }

    private companion object {
        const val PAGE = "https://e-hentai.org/s/abcd1234/42-3"
        const val ORIGINAL = "https://e-hentai.org/fullimg.php?gid=42&page=3&key=fixture"
        const val MAX_BYTES = 24L * 1024L * 1024L
    }
}
