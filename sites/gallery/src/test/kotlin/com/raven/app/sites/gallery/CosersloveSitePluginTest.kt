package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.GalleryUnlockCache
import com.raven.app.core.sitespi.UnlockedGallery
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
        val page = plugin().loadFeed(FeedRequest(siteId = SiteId.RETIRED_COSERSLOVE, page = 1))

        assertEquals(1, page.items.size)
        assertEquals("https://coserslove.com/album/7efee96a-7835-5cca-94a5-c250f39b4510", page.items.single().url)
        assertEquals("Album One", page.items.single().title)
        assertTrue(page.hasMore)
    }

    @Test
    fun `related albums remain separate from the current page table`() = runBlocking {
        val other = feed.substringBefore("<a rel=").replace(albumId, imageE)
        val html = albumPage1.replace("</body>", "${feed.substringBefore("<a rel=")}$other$other</body>")
        val http = FakeHttp(mapOf(canonical to html, "$canonical/2" to albumPage2), defaultContinue)
        val detail = CosersloveSitePlugin(http).loadGalleryDetail(canonical)
        assertEquals(imageE, detail.related.single().id)
        assertEquals(5, detail.pageCount)
        assertTrue(detail.pages.all { CosersloveParsers.parseImageUrl(it.imageUrl)?.first == albumId })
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
                mapOf("https://coserslove.com/album/$albumId" to albumPage1),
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
        // Videos resolve to playback, not to a photo gallery: the HLS playlist is challenge-free.
        val video = resolver.resolve("https://coserslove.com/video/22222222-2222-2222-2222-222222222222") as ResolvedLink.Video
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

    @Test
    fun `search rejects malformed json instead of pretending there are no hits`() {
        try {
            CosersloveParsers.parseSearchResults("<html>blocked</html>")
            throw AssertionError("expected ParseError")
        } catch (error: SiteException.ParseError) {
            assertEquals(SiteId.RETIRED_COSERSLOVE, error.siteId)
        }
        assertTrue(CosersloveParsers.parseSearchResults("""{"data":[],"pagination":{"total_pages":0}}""").items.isEmpty())
    }
    private val searchJson = """
        {"data":[
          {"id":"$albumId","title":"Album One",
           "cover_cf_image_id":"https://img.coserslove.com/covers/$albumId.avif",
           "image_count":20,"view_count":8,"like_count":2,"has_video":true,
           "coser":{"id":"65ae2025-e828-4665-b9f1-855c179e8d33","name":"Coser One"}},
          {"id":"not-a-uuid","title":"Bad"},
          {"id":"11111111-2222-5333-8444-555555555555","title":"Insecure","cover_cf_image_id":"https://evil.test/cover.avif"}
        ],"pagination":{"page":1,"per_page":24,"total":50,"total_pages":3,"has_next":true}}
    """.trimIndent()

    @Test
    fun `search maps the site json endpoint`() = runBlocking {
        val http = FakeHttp(mapOf("https://coserslove.com/api/search.json?q=album+one" to searchJson))
        val page = CosersloveSitePlugin(http).search(FeedRequest(siteId = SiteId.RETIRED_COSERSLOVE, query = "album one"))

        assertEquals(2, page.items.size)
        val album = page.items.first()
        assertEquals(albumId, album.id)
        assertEquals(CosersloveParsers.canonicalAlbumUrl(albumId), album.url)
        assertEquals("Album One", album.title)
        assertEquals("https://img.coserslove.com/covers/$albumId.avif", album.coverUrl)
        assertEquals(20, album.pageCount)
        assertEquals(8L, album.views)
        assertEquals("Coser One", album.author?.name)
        assertEquals(GALLERY_VIDEO_BADGE, album.extra["badge"])
        assertEquals("", page.items[1].coverUrl)
        assertEquals(3, page.totalPages)
        assertEquals(2, page.nextPage)
        assertTrue(page.hasMore)
    }

    @Test
    fun `search pages follow the server page count`() = runBlocking {
        val http = FakeHttp(mapOf("https://coserslove.com/api/search.json?q=album+one&page=3" to searchJson))
        val page = CosersloveSitePlugin(http).search(FeedRequest(siteId = SiteId.RETIRED_COSERSLOVE, query = "album one", page = 3))

        assertEquals(null, page.nextPage)
        assertTrue(!page.hasMore)
        assertEquals("https://coserslove.com/api/search.json?q=album+one&page=3", http.requests.last().url)
    }

    @Test
    fun `author scope opens the coser feed by UUID or searches the readable name`() = runBlocking {
        val coserId = "65ae2025-e828-4665-b9f1-855c179e8d33"
        val coserPage = """
            <article class="masonry-item">
              <img src="https://img.coserslove.com/pic/$albumId/$imageA/md.avif" alt="Album One">
            </article>
        """.trimIndent()
        val http = FakeHttp(
            mapOf(
                "$COSERSLOVE_BASE_URL/api/search.json?q=album+one" to searchJson,
                "$COSERSLOVE_BASE_URL/coser/$coserId" to coserPage,
            ),
        )
        val site = CosersloveSitePlugin(http)

        // A clicked author carries the raw coser UUID: open the coser feed instead of a 0-result search.
        val byId = site.searchSource.search(
            FeedRequest(siteId = SiteId.RETIRED_COSERSLOVE, query = coserId, scope = SearchScope.AUTHOR),
        )
        assertEquals("Album One", byId.items.single().title)
        assertEquals(
            ResolvedLink.Feed(
                FeedRequest(siteId = SiteId.RETIRED_COSERSLOVE, section = "coser", category = coserId, page = 1),
            ),
            site.linkResolver.resolve("$COSERSLOVE_BASE_URL/coser/$coserId"),
        )

        // A readable coser name still uses the keyword endpoint.
        val named = site.searchSource.search(
            FeedRequest(siteId = SiteId.RETIRED_COSERSLOVE, query = "album one", scope = SearchScope.AUTHOR),
        )
        assertEquals(2, named.items.size)

        try {
            site.searchSource.search(FeedRequest(siteId = SiteId.RETIRED_COSERSLOVE, query = "x", scope = SearchScope.CHARACTER))
            throw AssertionError("expected Unsupported")
        } catch (error: SiteException.Unsupported) {
            assertEquals("CosersLove 仅支持关键词搜索", error.message)
        }
    }

    @Test
    fun `json search payloads that mention the challenge phrase stay valid`() {
        val json = """{"data":[{"id":"$albumId","title":"Just a moment later"}]}"""
        val response = SiteHttpResponse(
            code = 200,
            finalUrl = "$COSERSLOVE_BASE_URL/api/search.json?q=just",
            headers = mapOf("Content-Type" to listOf("application/json; charset=utf-8")),
            body = json.toByteArray(),
        )
        assertEquals(json, response.cosersloveText())

        val interstitial = SiteHttpResponse(
            code = 200,
            finalUrl = "$COSERSLOVE_BASE_URL/",
            body = "Just a moment".toByteArray(),
        )
        val error = runCatching { interstitial.cosersloveText() }.exceptionOrNull() as SiteException.Forbidden
        assertTrue(error.isChallenge)
    }

    @Test
    fun `blank search never calls the json endpoint`() = runBlocking {
        val http = FakeHttp(emptyMap())
        val page = CosersloveSitePlugin(http).search(FeedRequest(siteId = SiteId.RETIRED_COSERSLOVE, query = " "))

        assertTrue(page.items.isEmpty())
        assertTrue(http.requests.isEmpty())
    }
    private val canonical = CosersloveParsers.canonicalAlbumUrl(albumId)

    @Test fun tenPageUnionHasTheDeclaredCountAndFinalContinueImage() = runBlocking {
        val ids = List(148) { java.util.UUID.nameUUIDFromBytes("fixture-$it".toByteArray()).toString() }
        val chunks = ids.chunked(15)
        val bodies = mutableMapOf<Int, String>()
        val pages = chunks.mapIndexed { index, chunk ->
            val page = index + 1
            val last = """<a aria-label="Last page" href="/album/$albumId/10">end</a>"""
            val inline = chunk.take(6).joinToString("") { "<img src='${CosersloveParsers.imageUrl(albumId, it, "lg")}'>" }
            bodies[page] = chunk.drop(5).joinToString(",", "{\"ids\":[", "]}") { "\"$it\"" }
            CosersloveParsers.albumPageUrl(albumId, page) to (inline + last)
        }.toMap()
        val search = "$COSERSLOVE_BASE_URL/api/search.json?q=album" to searchJson.replace(":20,", ":148,")
        val site = CosersloveSitePlugin(FakeHttp(pages + search, bodies))
        val album = site.search(FeedRequest(site.id, query = "album")).items.first()
        val detail = site.loadGalleryDetail(album.url)
        assertEquals(album.pageCount, detail.pageCount)
        assertEquals(ids, detail.pages.map { CosersloveParsers.parseImageUrl(it.imageUrl)?.second })
        assertEquals(CosersloveParsers.imageUrl(albumId, ids.last(), "xl"), site.loadGalleryPage(detail, 148, false).originalImageUrl)
    }

    @Test fun incompletePaginationOrBrokenContinuationCannotBecomeAPreviewOnlyDetail() = runBlocking {
        val incomplete = albumPage1.replace("Last page", "missing")
        val singlePage = incomplete.replace("Next page", "missing")
        for ((html, extra) in listOf(
            incomplete to defaultContinue,
            singlePage to mapOf(1 to """{"error":"failed"}"""),
            singlePage to mapOf(1 to """{"ids":["bad"]}"""),
        )) {
            val site = CosersloveSitePlugin(FakeHttp(mapOf(canonical to html), extra))
            assertTrue(runCatching { site.loadGalleryDetail(canonical) }.exceptionOrNull() is SiteException.ParseError)
        }
    }

    @Test fun emptyOrDuplicatePageCannotSeedTheImageCache() = runBlocking {
        for (invalid in listOf("<html/>", albumPage1)) {
            val pages = mutableMapOf(canonical to albumPage1, "$canonical/2" to invalid)
            val site = CosersloveSitePlugin(FakeHttp(pages, defaultContinue))
            val failure = runCatching { site.loadGalleryDetail(canonical) }.exceptionOrNull()
            assertTrue(failure is SiteException.ParseError && failure.message.contains("第 2 页"))
            pages["$canonical/2"] = albumPage2
            val last = site.resolvePageImage(DirectImageGallery.pageUrl(canonical, 5), false, false)
            assertEquals(CosersloveParsers.imageUrl(albumId, imageD, "lg"), last.imageUrl)
        }
    }

    @Test fun declaredCountAppliesToDirectAndVisibleUnlockBeforeCaching() = runBlocking {
        val pages = mapOf(canonical to albumPage1, "$canonical/2" to albumPage2,
            "$COSERSLOVE_BASE_URL/api/search.json?q=album" to searchJson)
        val site = CosersloveSitePlugin(FakeHttp(pages, defaultContinue))
        site.search(FeedRequest(site.id, query = "album"))
        val urls = listOf(imageA, imageB).map { CosersloveParsers.imageUrl(albumId, it, "lg") }
        try {
            GalleryUnlockCache.put(UnlockedGallery(site.id, albumId, imageUrls = urls))
            for (count in listOf(2, 5)) {
                val failure = runCatching { site.loadGalleryDetail(canonical) }.exceptionOrNull()
                assertTrue(failure is SiteException.ParseError && "$count/20" in failure.message)
            }
        } finally {
            GalleryUnlockCache.clear()
        }
    }

    @Test fun visibleUnlockDoesNotRebaseForeignImagesOntoRequestedAlbum() = runBlocking {
        val site = plugin()
        val urls = listOf(albumId, imageB).map { CosersloveParsers.imageUrl(it, imageA, "lg") }
        try {
            GalleryUnlockCache.put(UnlockedGallery(site.id, albumId, imageUrls = urls))
            assertTrue(runCatching { site.loadGalleryDetail(canonical) }.exceptionOrNull() is SiteException.ParseError)
        } finally {
            GalleryUnlockCache.clear()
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
