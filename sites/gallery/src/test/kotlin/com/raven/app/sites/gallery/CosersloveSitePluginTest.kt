package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CosersloveSitePluginTest {

    private val albumId = "7efee96a-7835-5cca-94a5-c250f39b4510"
    private val imageA = "b33d3a2e-df1d-556c-a396-8db37397ae04"
    private val imageB = "f0d44009-2613-5515-8304-49cdef122449"
    private val imageC = "75ce374c-c656-5eca-adf0-68fb79de27fc"
    private val imageD = "e59209be-d356-52f5-a86a-5ca1ffcb260c"

    private val feed = """
        <article class="masonry-item">
          <a href="/video/11111111-1111-1111-1111-111111111111">
            <img src="https://img.coserslove.com/pic/7efee96a-7835-5cca-94a5-c250f39b4510/b33d3a2e-df1d-556c-a396-8db37397ae04/md.avif" alt="Album One">
          </a>
        </article>
        <a rel="next" href="/page/2">next</a>
    """.trimIndent()

    private val albumPage1 = """
        <html><head><title>Album One - Cosers Love</title><meta name="description" content="desc"></head>
        <body>
          <h1>Album One</h1>
          <a href="/coser/65ae2025-e828-4665-b9f1-855c179e8d33">Coser One</a>
          <a href="/tag/rem">雷姆</a>
          <img src="https://img.coserslove.com/pic/7efee96a-7835-5cca-94a5-c250f39b4510/b33d3a2e-df1d-556c-a396-8db37397ae04/md.avif">
          <img src="https://img.coserslove.com/pic/7efee96a-7835-5cca-94a5-c250f39b4510/f0d44009-2613-5515-8304-49cdef122449/lg.avif">
          <a aria-label="Next page" href="/album/7efee96a-7835-5cca-94a5-c250f39b4510/2">next</a>
          <a aria-label="Last page" href="/album/7efee96a-7835-5cca-94a5-c250f39b4510/2">last</a>
        </body></html>
    """.trimIndent()

    private val albumPage2 = """
        <html><body>
          <img src="https://img.coserslove.com/pic/7efee96a-7835-5cca-94a5-c250f39b4510/75ce374c-c656-5eca-adf0-68fb79de27fc/md.avif">
          <img src="https://img.coserslove.com/pic/7efee96a-7835-5cca-94a5-c250f39b4510/e59209be-d356-52f5-a86a-5ca1ffcb260c/lg.avif">
          <img src="https://img.coserslove.com/pic/7efee96a-7835-5cca-94a5-c250f39b4510/b33d3a2e-df1d-556c-a396-8db37397ae04/md.avif">
        </body></html>
    """.trimIndent()

    private fun plugin(continueBodies: Map<Int, String> = defaultContinue): CosersloveSitePlugin = CosersloveSitePlugin(
        FakeHttp(
            mapOf(
                "https://coserslove.com/" to feed,
                "https://coserslove.com/album/7efee96a-7835-5cca-94a5-c250f39b4510" to albumPage1,
                "https://coserslove.com/album/7efee96a-7835-5cca-94a5-c250f39b4510/2" to albumPage2,
            ),
            continueBodies,
        ),
    )

    private val imageE = "11111111-2222-5333-8444-555555555555"
    private val defaultContinue = mapOf(
        1 to """{"html":"<img src='/pic/$albumId/$imageE/md.avif'>"}""",
    )

    @Test
    fun `feed cards map to album links`() = runBlocking {
        val page = plugin().loadFeed(FeedRequest(siteId = SiteId.COSERSLOVE, page = 1))

        assertEquals(1, page.items.size)
        assertEquals("https://coserslove.com/album/7efee96a-7835-5cca-94a5-c250f39b4510", page.items.single().url)
        assertEquals("Album One", page.items.single().title)
        assertTrue(page.hasMore)
    }

    @Test
    fun `album detail merges every page and deduplicates images`() = runBlocking {
        val detail = plugin().loadGalleryDetail("https://coserslove.com/album/7efee96a-7835-5cca-94a5-c250f39b4510")

        assertEquals(5, detail.pageCount)
        assertEquals(listOf(1, 2, 3, 4, 5), detail.pages.map { it.index })
        assertEquals(listOf(imageA, imageB, imageE, imageC, imageD), detail.pages.map { CosersloveParsers.parseImageUrl(it.imageUrl)?.second })
        val first = detail.pages.first()
        assertEquals(CosersloveParsers.imageUrl(albumId, imageA, "lg"), first.imageUrl)
        assertEquals(CosersloveParsers.imageUrl(albumId, imageA, "md"), first.thumbUrl)
        assertEquals(CosersloveParsers.imageUrl(albumId, imageA, "xl"), first.originalImageUrl)
        assertEquals("Album One", detail.item.title)
        assertEquals("Coser One", detail.authors.single().name)
    }

    @Test
    fun `continue api accepts escaped slashes and bare uuid payloads`() {
        val escaped = """{"x":"\/pic\/$albumId\/$imageE\/lg.avif"}"""
        assertEquals(listOf(imageE), CosersloveParsers.extractContinueImageIds(escaped, albumId))
        val bare = """{"ids":["$imageE","$imageA"],"albumId":"$albumId"}"""
        assertEquals(listOf(imageE, imageA), CosersloveParsers.extractContinueImageIds(bare, albumId))
        assertTrue(CosersloveParsers.extractContinueImageIds("", albumId).isEmpty())
    }

    @Test
    fun `resolve page image uses cache and honours preferOriginal`() = runBlocking {
        val http = FakeHttp(
            mapOf(
                "https://coserslove.com/album/7efee96a-7835-5cca-94a5-c250f39b4510" to albumPage1,
                "https://coserslove.com/album/7efee96a-7835-5cca-94a5-c250f39b4510/2" to albumPage2,
            ),
            defaultContinue,
        )
        val plugin = CosersloveSitePlugin(http)
        val detail = plugin.loadGalleryDetail("https://coserslove.com/album/$albumId")
        val requestsAfterDetail = http.requests.size

        val lg = plugin.resolvePageImage(detail.pages[2].pageUrl, preferOriginal = false, forceReload = false)
        val xl = plugin.resolvePageImage(detail.pages[2].pageUrl, preferOriginal = true, forceReload = false)

        assertEquals(requestsAfterDetail, http.requests.size)
        assertEquals(3, lg.index)
        assertEquals(CosersloveParsers.imageUrl(albumId, imageE, "lg"), lg.imageUrl)
        assertEquals(CosersloveParsers.imageUrl(albumId, imageE, "xl"), xl.imageUrl)

        plugin.resolvePageImage(detail.pages[2].pageUrl, preferOriginal = false, forceReload = true)
        assertTrue(http.requests.size > requestsAfterDetail)
    }

    @Test
    fun `continue api challenge surfaces as forbidden`() = runBlocking {
        val plugin = CosersloveSitePlugin(
            FakeHttp(
                mapOf("https://coserslove.com/album/$albumId" to albumPage1.replace("Last page", "x")),
                continueBodies = emptyMap(),
                continueStatus = 403,
            ),
        )
        try {
            plugin.loadGalleryDetail("https://coserslove.com/album/$albumId")
            throw AssertionError("expected Forbidden")
        } catch (error: SiteException.Forbidden) {
            assertTrue(error.isChallenge)
        }
    }

    @Test
    fun `transient server error on a page is retried once`() = runBlocking {
        val http = FakeHttp(
            mapOf(
                "https://coserslove.com/album/$albumId" to albumPage1,
                "https://coserslove.com/album/$albumId/2" to albumPage2,
            ),
            defaultContinue,
            failOnceUrls = mutableSetOf("https://coserslove.com/album/$albumId/2"),
        )
        val detail = CosersloveSitePlugin(http).loadGalleryDetail("https://coserslove.com/album/$albumId")

        assertEquals(5, detail.pageCount)
    }

    @Test
    fun `link resolver recognises album feed and video pages`() {
        val resolver = plugin()

        val album = resolver.resolve("https://coserslove.com/album/7efee96a-7835-5cca-94a5-c250f39b4510/3") as ResolvedLink.Gallery
        assertEquals(albumId, album.id)
        val feedLink = resolver.resolve("https://coserslove.com/page/2") as ResolvedLink.Feed
        assertEquals(2, feedLink.request.page)
        val video = resolver.resolve("https://coserslove.com/video/22222222-2222-2222-2222-222222222222") as ResolvedLink.Gallery
        assertTrue(video.canonicalUrl.contains("/video/"))
    }

    @Test
    fun `challenge response surfaces as forbidden`() = runBlocking {
        val failing = CosersloveSitePlugin(FakeHttp(emptyMap()))

        try {
            failing.loadGalleryDetail("https://coserslove.com/album/7efee96a-7835-5cca-94a5-c250f39b4510")
            throw AssertionError("expected Forbidden")
        } catch (error: SiteException.Forbidden) {
            assertTrue(error.isChallenge)
        }
    }

    private class FakeHttp(
        private val pages: Map<String, String>,
        private val continueBodies: Map<Int, String> = emptyMap(),
        private val continueStatus: Int = 200,
        private val failOnceUrls: MutableSet<String> = mutableSetOf(),
    ) : HttpClientAdapter {
        val requests = java.util.Collections.synchronizedList(mutableListOf<SiteHttpRequest>())

        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            requests += request
            if (request.method == SiteHttpMethod.POST) {
                if (continueStatus != 200) return SiteHttpResponse(continueStatus, request.url, body = "Just a moment".toByteArray())
                val page = Regex("\"page\":(\\d+)").find(request.body?.toString(Charsets.UTF_8).orEmpty())
                    ?.groupValues?.get(1)?.toIntOrNull()
                val body = continueBodies[page] ?: return SiteHttpResponse(404, request.url)
                return SiteHttpResponse(200, request.url, body = body.toByteArray())
            }
            if (failOnceUrls.remove(request.url)) return SiteHttpResponse(500, request.url)
            val body = pages[request.url]
            return if (body == null) {
                SiteHttpResponse(403, request.url, body = "Just a moment".toByteArray())
            } else {
                SiteHttpResponse(200, request.url, body = body.toByteArray())
            }
        }
    }
}
