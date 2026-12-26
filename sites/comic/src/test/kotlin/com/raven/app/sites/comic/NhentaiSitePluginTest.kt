package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteParsedResponse
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class NhentaiSitePluginTest {

    @Test
    fun publicListingsReuseFramesAndRetainedBodiesWithoutReplayingRequests() = runTest {
        org.junit.Assume.assumeTrue(RustParsers.available)
        var calls = 0
        val http = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse = error("Unexpected second GET")

            override suspend fun fetchAndParse(
                request: SiteHttpRequest, parseOp: Int, bodyMode: Int, parsePrefix: ByteArray, parseSuffix: ByteArray,
                parseArgument: Long, parseLimit: Int, parseAscending: Boolean,
            ): SiteParsedResponse {
                assertEquals(366, parseOp)
                assertEquals(0, bodyMode)
                assertEquals(SiteRequestKind.API, request.kind)
                assertTrue(request.allowCache)
                return when (++calls) {
                    1 -> SiteParsedResponse(SiteHttpResponse(200, request.url), RustParsers.encodePacket {
                        int(0)
                        int(2)
                        int(0)
                    })
                    2 -> SiteParsedResponse(
                        SiteHttpResponse(200, request.url, body = """{"num_pages":3,"result":[]}""".toByteArray()), null,
                    )
                    else -> SiteParsedResponse(403, mapOf("cf-mitigated" to listOf("challenge")), null)
                }
            }
        }
        val plugin = NhentaiSitePlugin(http)
        val url = "${plugin.descriptor.baseUrl}/api/v2/galleries?page="
        repeat(2) { assertEquals(2, plugin.fetchListing(url + 1).totalPages) }
        assertEquals(3, plugin.fetchListing(url + 2).totalPages)
        val error = runCatching { plugin.fetchListing(url + 3) }.exceptionOrNull()
        assertTrue(error is SiteException.Forbidden && error.isChallenge)
        assertEquals(3, calls)
    }

    private val cdnJson = """
        {
          "image_servers": [
            "https://evil.example.com/",
            "https://i1.nhentai.net/",
            "https://i2.nhentai.net/"
          ],
          "thumb_servers": [
            "https://t1.nhentai.net/",
            "http://insecure.nhentai.net/"
          ]
        }
    """.trimIndent()

    private fun gallerySummaryJson(id: Int, mediaId: Int, title: String, duplicateExt: Boolean = false): String {
        val thumbPath = if (duplicateExt) "galleries/$mediaId/thumb.webp.webp" else "galleries/$mediaId/thumb.webp"
        return """
            {
              "id": $id,
              "media_id": "$mediaId",
              "english_title": "$title",
              "japanese_title": "別名 $id",
              "thumbnail": { "path": "$thumbPath", "width": 350, "height": 500 },
              "num_pages": 3,
              "num_favorites": 120
            }
        """.trimIndent()
    }

    private fun galleryDetailJson(id: Int = 550001, mediaId: Int = 990001): String = """
        {
          "id": $id,
          "media_id": "$mediaId",
          "title": { "english": "[ArtistA] Sample Book", "japanese": "[作家A] サンプル本" },
          "thumbnail": { "path": "galleries/$mediaId/cover.jpg.jpg", "width": 350, "height": 495 },
          "num_pages": 3,
          "num_favorites": 888,
          "tags": [
            { "type": "artist", "name": "artist_a", "count": 42 },
            { "type": "character", "name": "heroine", "count": 100 },
            { "type": "category", "name": "doujinshi", "count": 5000 },
            { "type": "language", "name": "chinese", "count": 2000 },
            { "type": "tag", "name": "full color", "count": 900 }
          ],
          "pages": [
            { "number": 1, "path": "galleries/$mediaId/1.webp.webp", "width": 1280, "height": 1800 },
            { "number": 2, "path": "galleries/$mediaId/2.png", "width": 1280, "height": 1800 },
            { "number": 3, "path": "galleries/$mediaId/3.jpg", "width": 1280, "height": 1800 }
          ]
        }
    """.trimIndent()

    @Test
    fun `pacing uses the mobile browser profile and paces cdn image hosts`() = runTest {
        val plugin = NhentaiSitePlugin(FakeHttpClientAdapter())
        val profile = plugin.descriptor.networkProfile
        assertEquals(SiteNetworkProfile.DEFAULT_MOBILE_UA, profile.userAgent)
        assertEquals(1_000L, profile.pageIntervalMs)
        assertEquals(300L, profile.imageIntervalMs)
        assertTrue(plugin.pacingPolicy.paceImageHosts)
        assertTrue(plugin.pacingPolicy.paceMediaRequests)
        assertEquals(NhentaiSitePlugin.RATE_LIMIT_COOLDOWN_MS, plugin.pacingPolicy.rateLimitCooldownMs)
    }

    @Test
    fun `feed pages reuse the short lived json cache and expire after ttl`() = runTest {
        var now = 1_000_000L
        val http = FakeHttpClientAdapter()
        val feedUrl = "https://nhentai.net/api/v2/galleries?page=1"
        http.onUrlText("https://nhentai.net/api/v2/cdn", cdnJson)
        http.onUrlText(feedUrl, """{"num_pages": 2, "result": [${gallerySummaryJson(8101, 8102, "Cached Book")}]}""")
        val plugin = NhentaiSitePlugin(http, clockMs = { now })
        val request = FeedRequest(SiteId.NHENTAI, page = 1)
        plugin.feedSource.loadFeed(request)
        plugin.feedSource.loadFeed(request)
        assertEquals(1, http.recordedRequests.count { it.url == feedUrl })
        now += NhentaiSitePlugin.API_RESPONSE_CACHE_TTL_MS
        plugin.feedSource.loadFeed(request)
        assertEquals(2, http.recordedRequests.count { it.url == feedUrl })
    }

    @Test
    fun `page reload rotates cached cdn servers without extra api calls`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText("https://nhentai.net/api/v2/cdn", cdnJson)
        http.onUrlText("https://nhentai.net/api/v2/galleries/550001", galleryDetailJson())
        http.onMatch({ req -> req.url.endsWith("/related") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, "[]")
        }
        val plugin = NhentaiSitePlugin(http)
        val detail = plugin.gallerySource.loadGalleryDetail("https://nhentai.net/g/550001/")
        val before = http.recordedRequests.size
        val reloadUrl = requireNotNull(
            plugin.gallerySource.reloadUrlOnError(
                SiteException.Network("cdn timeout", siteId = SiteId.NHENTAI),
                detail.pages[0],
            ),
        )
        val rotated = plugin.gallerySource.resolvePageImage(reloadUrl, forceReload = true)
        assertEquals(before, http.recordedRequests.size)
        assertTrue(rotated.imageUrl != detail.pages[0].imageUrl)
    }

    @Test
    fun `cdn allowlist filters untrusted hosts and caches for 30 minutes`() = runTest {
        var now = 1_000_000L
        val http = FakeHttpClientAdapter()
        http.onUrlText("https://nhentai.net/api/v2/cdn", cdnJson)
        http.onUrlText(
            "https://nhentai.net/api/v2/galleries?page=1",
            """{"num_pages": 5, "result": [${gallerySummaryJson(5001, 8001, "Book One", duplicateExt = true)}]}""",
        )

        val plugin = NhentaiSitePlugin(http, clockMs = { now })
        val feed1 = plugin.feedSource.loadFeed(FeedRequest(SiteId.NHENTAI, page = 1))
        assertEquals(1, feed1.items.size)
        assertEquals("https://t1.nhentai.net/galleries/8001/thumb.webp", feed1.items.single().coverUrl)
        assertEquals(5, feed1.totalPages)
        assertTrue(feed1.hasMore)

        // Second call within 30 minutes reuses cached /api/v2/cdn
        now += 10 * 60 * 1000L
        plugin.feedSource.loadFeed(FeedRequest(SiteId.NHENTAI, page = 1))
        val cdnCallsBeforeExpiry = http.recordedRequests.count { it.url.endsWith("/api/v2/cdn") }
        assertEquals(1, cdnCallsBeforeExpiry)

        // After 30 minutes CDN is re-fetched
        now += 25 * 60 * 1000L
        plugin.feedSource.loadFeed(FeedRequest(SiteId.NHENTAI, page = 1))
        val cdnCallsAfterExpiry = http.recordedRequests.count { it.url.endsWith("/api/v2/cdn") }
        assertEquals(2, cdnCallsAfterExpiry)
    }

    @Test
    fun `popular today, search filters, detail parsing, and round-robin CDN work`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText("https://nhentai.net/api/v2/cdn", cdnJson)
        http.onUrlText(
            "https://nhentai.net/api/v2/galleries/popular",
            """[${gallerySummaryJson(7001, 9001, "Popular Book")}]""",
        )
        http.onUrlText("https://nhentai.net/api/v2/galleries/550001", galleryDetailJson())
        http.onMatch({ req -> req.url.startsWith("https://nhentai.net/api/v2/search?") }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                req.url,
                """{"num_pages": 2, "result": [${gallerySummaryJson(7002, 9002, "Filtered Result")}]}""",
            )
        }

        val plugin = NhentaiSitePlugin(http)

        // Popular today array response
        val popular = plugin.feedSource.loadFeed(FeedRequest(SiteId.NHENTAI, section = "popular"))
        assertEquals(1, popular.items.size)
        assertEquals("7001", popular.items.single().id)
        assertEquals("別名 7001", popular.items.single().extra["japaneseTitle"])
        assertFalse(popular.hasMore)

        // Search with artist scope + advanced filters
        plugin.searchSource.search(
            FeedRequest(
                siteId = SiteId.NHENTAI,
                query = "artist_a",
                scope = SearchScope.AUTHOR,
                sort = FeedSort.POPULAR,
                language = ComicLanguage.CHINESE,
                advancedFilters = AdvancedSearchFilters(
                    includeTags = listOf("tag:\"full color\""),
                    excludeTags = listOf("guro"),
                    minPages = 10,
                    maxPages = 80,
                    category = "doujinshi",
                ),
            ),
        )
        val searchUrl = ComicUrl.requireParse(http.recordedRequests.last().url)
        assertEquals("popular", searchUrl.queryParameter("sort"))
        val q = searchUrl.queryParameter("query").orEmpty()
        assertTrue(q.contains("artist:\"artist_a\""))
        assertTrue(q.contains("language:chinese"))
        assertTrue(q.contains("category:doujinshi"))
        assertTrue(q.contains("-tag:guro"))
        assertTrue(q.contains("pages:>=10"))
        assertTrue(q.contains("pages:<=80"))

        plugin.searchSource.search(
            FeedRequest(
                siteId = SiteId.NHENTAI,
                query = "elf",
                advancedFilters = AdvancedSearchFilters(
                    excludeTags = listOf("big breasts", "female:\"sole female\"", "tag:dark skin"),
                ),
            ),
        )
        val multiExcludeUrl = ComicUrl.requireParse(http.recordedRequests.last().url)
        val multiQ = multiExcludeUrl.queryParameter("query").orEmpty()
        assertTrue(multiQ.contains("elf"))
        assertTrue(multiQ.contains("-tag:\"big breasts\""))
        assertTrue(multiQ.contains("-tag:\"sole female\""))
        assertTrue(multiQ.contains("-tag:\"dark skin\""))

        plugin.searchSource.search(
            FeedRequest(
                siteId = SiteId.NHENTAI,
                advancedFilters = AdvancedSearchFilters(excludeTags = listOf("guro")),
            ),
        )
        val negativeOnlyUrl = ComicUrl.requireParse(http.recordedRequests.last().url)
        assertEquals("-tag:guro", negativeOnlyUrl.queryParameter("query"))

        // Gallery detail deduplicates cover/page extensions and rotates image_servers
        val detail = plugin.gallerySource.loadGalleryDetail("https://nhentai.net/g/550001/")
        val shared = plugin.linkResolver.resolve("https://nhentai.net/g/550001/2/") as ResolvedLink.Gallery
        val sharedDetail = plugin.gallerySource.loadGalleryDetail(shared.canonicalUrl)
        assertEquals(detail.item.id, sharedDetail.item.id)
        assertEquals(2, plugin.gallerySource.loadGalleryPage(sharedDetail, requireNotNull(shared.pageIndex)).index)
        assertEquals("https://t1.nhentai.net/galleries/990001/cover.jpg", detail.item.coverUrl)
        assertEquals(3, detail.pageCount)
        assertEquals("https://i1.nhentai.net/galleries/990001/1.webp", detail.pages[0].imageUrl)
        assertEquals("https://i2.nhentai.net/galleries/990001/2.png", detail.pages[1].imageUrl)
        assertEquals("https://i1.nhentai.net/galleries/990001/3.jpg", detail.pages[2].imageUrl)
        assertEquals("chinese", detail.item.language)
        assertEquals("artist_a", detail.authors.single().name)
        assertEquals("heroine", detail.characters.single().label)
        assertEquals("doujinshi", detail.categories.single().label)
    }

    @Test
    fun `tag scope normalizes underscore separators while artist scope keeps them`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText("https://nhentai.net/api/v2/cdn", cdnJson)
        http.onMatch({ req -> req.url.startsWith("https://nhentai.net/api/v2/search?") }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                req.url,
                """{"num_pages": 1, "result": [${gallerySummaryJson(7003, 9003, "Scoped Result")}]}""",
            )
        }
        val plugin = NhentaiSitePlugin(http)

        plugin.searchSource.search(FeedRequest(SiteId.NHENTAI, query = "big_breasts", scope = SearchScope.TAG))
        val tagUrl = ComicUrl.requireParse(http.recordedRequests.last { it.url.startsWith("https://nhentai.net/api/v2/search?") }.url)
        assertEquals("tag:\"big breasts\"", tagUrl.queryParameter("query"))

        plugin.searchSource.search(FeedRequest(SiteId.NHENTAI, query = "artist_a", scope = SearchScope.AUTHOR))
        val artistUrl = ComicUrl.requireParse(http.recordedRequests.last { it.url.startsWith("https://nhentai.net/api/v2/search?") }.url)
        assertEquals("artist:\"artist_a\"", artistUrl.queryParameter("query"))
    }

    @Test
    fun `dual language search sends native exclusions to both streams and resumes from its cursor`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText("https://nhentai.net/api/v2/cdn", cdnJson)

        // Generate 15 Chinese (even IDs 1000..972) and 15 Japanese (odd IDs 999..971)
        val cnPage1 = (0 until 15).map { i -> gallerySummaryJson(1000 - i * 2, 10000 + i, "CN $i") }
        val jpPage1 = (0 until 15).map { i -> gallerySummaryJson(999 - i * 2, 20000 + i, "JP $i") }

        http.onMatch({ req -> req.url.startsWith("https://nhentai.net/api/v2/search?") }) { req ->
            val q = ComicUrl.requireParse(req.url).queryParameter("query").orEmpty()
            val body = if (q.contains("-language:chinese")) {
                """{"num_pages": 1, "result": [${jpPage1.joinToString(",")}]}"""
            } else {
                """{"num_pages": 1, "result": [${cnPage1.joinToString(",")}]}"""
            }
            FakeHttpClientAdapter.htmlResponse(req.url, body)
        }

        val plugin = NhentaiSitePlugin(http)

        val request = FeedRequest(
            siteId = SiteId.NHENTAI,
            language = ComicLanguage.CHINESE_AND_JAPANESE,
            advancedFilters = AdvancedSearchFilters(excludeTags = listOf("guro")),
        )
        val page1 = plugin.searchSource.search(request)
        assertEquals(24, page1.items.size)
        assertTrue(page1.hasMore)
        assertNotNull(page1.nextCursor)
        val ids1 = page1.items.map { it.id.toInt() }
        assertEquals((1000 downTo 977).toList(), ids1)

        val streamQueries = http.recordedRequests.mapNotNull { req ->
            ComicUrl.requireParse(req.url).queryParameter("query")
        }
        assertEquals(
            setOf("language:chinese -tag:guro", "language:japanese -tag:guro -language:chinese"),
            streamQueries.toSet(),
        )

        // Page 2 resumes from cursor and delivers remaining 6 items
        val page2 = plugin.searchSource.search(request.copy(page = 2, cursor = page1.nextCursor))
        assertEquals(6, page2.items.size)
        assertFalse(page2.hasMore)
        assertEquals((976 downTo 971).toList(), page2.items.map { it.id.toInt() })
    }

    @Test
    fun `rate limit error maps Retry-After and link resolver parses all nhentai link shapes`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText(
            url = "https://nhentai.net/api/v2/galleries?page=1",
            body = "Too Many Requests",
            code = 429,
            headers = mapOf("Retry-After" to listOf("45")),
        )
        val plugin = NhentaiSitePlugin(http)
        try {
            plugin.feedSource.loadFeed(FeedRequest(SiteId.NHENTAI))
            fail("Expected SiteException.RateLimited")
        } catch (e: SiteException.RateLimited) {
            assertEquals(45L, e.retryAfterSeconds)
        }

        val resolver = plugin.linkResolver
        assertEquals(
            ResolvedLink.Gallery(SiteId.NHENTAI, "177013", "https://nhentai.net/g/177013/"),
            resolver.resolve("https://nhentai.net/g/177013/"),
        )
        assertEquals(
            ResolvedLink.Gallery(SiteId.NHENTAI, "177013", "https://nhentai.net/g/177013/5/", pageIndex = 5),
            resolver.resolve("https://nhentai.net/g/177013/5/"),
        )
        val artistFeed = resolver.resolve("https://nhentai.net/artist/shindo-l/") as ResolvedLink.Feed
        assertEquals(SearchScope.AUTHOR, artistFeed.request.scope)
        assertEquals("shindo l", artistFeed.request.query)
        val catFeed = resolver.resolve("https://nhentai.net/category/manga/") as ResolvedLink.Feed
        assertEquals("manga", catFeed.request.category)
    }

    @Test
    fun `nhentai search wires date, popular, popular-today sort params and supportedSearchSorts`() {
        val plugin = NhentaiSitePlugin(FakeHttpClientAdapter())
        assertEquals(
            listOf(FeedSort.NEWEST, FeedSort.POPULAR, FeedSort.TRENDING),
            plugin.searchSource.supportedSearchSorts(SearchScope.ALL),
        )
        val newestUrl = ComicUrl.requireParse(
            plugin.resolveApiUrl(FeedRequest(SiteId.NHENTAI, query = "elf", sort = FeedSort.NEWEST)),
        )
        assertEquals("date", newestUrl.queryParameter("sort"))

        val popularUrl = ComicUrl.requireParse(
            plugin.resolveApiUrl(FeedRequest(SiteId.NHENTAI, query = "elf", sort = FeedSort.POPULAR)),
        )
        assertEquals("popular", popularUrl.queryParameter("sort"))

        val trendingUrl = ComicUrl.requireParse(
            plugin.resolveApiUrl(FeedRequest(SiteId.NHENTAI, query = "elf", sort = FeedSort.TRENDING)),
        )
        assertEquals("popular-today", trendingUrl.queryParameter("sort"))
    }

    @Test
    fun `nhentai skips single malformed feed entry without failing whole page and validates mediaId prefix`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText("https://nhentai.net/api/v2/cdn", cdnJson)
        http.onUrlText(
            "https://nhentai.net/api/v2/galleries?page=1",
            """
                {
                  "num_pages": 1,
                  "result": [
                    {"id": "bad"},
                    ${gallerySummaryJson(123, 999, "Valid Gallery")}
                  ]
                }
            """.trimIndent(),
        )
        val plugin = NhentaiSitePlugin(http)
        val page = plugin.feedSource.loadFeed(FeedRequest(SiteId.NHENTAI, page = 1))
        assertEquals(listOf("123"), page.items.map { it.id })
    }

    @Test
    fun `nhentai quotes multiword scoped queries, validates mediaId prefix, and maps 401 and 403 challenge`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText("https://nhentai.net/api/v2/cdn", cdnJson)
        http.onMatch({ req -> req.url.startsWith("https://nhentai.net/api/v2/search") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, """{"num_pages": 1, "result": []}""")
        }
        val plugin = NhentaiSitePlugin(http)
        plugin.searchSource.search(FeedRequest(SiteId.NHENTAI, query = "artist:shindo l", scope = SearchScope.AUTHOR))
        val searchReq = http.recordedRequests.first { it.url.contains("/api/v2/search") }
        val qParam = ComicUrl.requireParse(searchReq.url).queryParameter("query")
        assertEquals("""artist:"shindo l"""", qParam)

        http.onUrlText(
            "https://nhentai.net/api/v2/galleries/500",
            """{"id":500,"media_id":"999","title":{"english":"Bad Media"},"num_pages":1,"pages":[{"path":"galleries/888/1.jpg"}],"tags":[]}""",
        )
        assertTrue(
            runCatching { plugin.gallerySource.loadGalleryDetail("https://nhentai.net/g/500/") }
                .exceptionOrNull() is SiteException.ParseError,
        )

        http.onUrlText("https://nhentai.net/api/v2/galleries/401", "unauthorized", code = 401)
        assertTrue(
            runCatching { plugin.gallerySource.loadGalleryDetail("https://nhentai.net/g/401/") }
                .exceptionOrNull() is SiteException.AuthRequired,
        )

        http.onUrlText("https://nhentai.net/api/v2/galleries/403", "<html>Just a moment...</html>", code = 403)
        val err403 = runCatching { plugin.gallerySource.loadGalleryDetail("https://nhentai.net/g/403/") }.exceptionOrNull()
        assertTrue(err403 is SiteException.Forbidden && err403.isChallenge)
    }

    @Test
    fun `nhentai home and catalog retain their native listings when search exclusions are available`() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText("https://nhentai.net/api/v2/cdn", cdnJson)
        http.onUrlText(
            "https://nhentai.net/api/v2/galleries?page=1",
            """{"num_pages": 1, "result": [${gallerySummaryJson(7001, 9001, "Latest Book")}]}""",
        )
        http.onUrlText(
            "https://nhentai.net/api/v2/galleries/popular",
            """[${gallerySummaryJson(7002, 9002, "Popular Book")}]""",
        )
        val plugin = NhentaiSitePlugin(http)
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.SERVER_EXCLUDE_TAGS))
        assertFalse(plugin.descriptor.hasCapability(SiteCapability.LISTING_TAGS))
        assertTrue(SearchScope.entries.all { plugin.searchSource.supportsExcludeTags(it) })

        val home = plugin.feedSource.loadHome()
        assertEquals(listOf("7001"), home.primaryFeedPage!!.items.map { it.id })
        assertEquals(listOf("7002"), home.heroItems.map { it.id })

        val catalog = plugin.feedSource.loadFeed(
            FeedRequest(SiteId.NHENTAI, advancedFilters = AdvancedSearchFilters(excludeTags = listOf("guro"))),
        )
        assertEquals(listOf("7001"), catalog.items.map { it.id })
        val catalogUrl = "https://nhentai.net/api/v2/galleries?page=1"
        assertEquals(1, http.recordedRequests.count { it.url == catalogUrl })
    }

    @Test
    fun `q search links infer tag, character and author scopes for tag feeds`() {
        val resolver = NhentaiSitePlugin(FakeHttpClientAdapter()).linkResolver
        val tagFeed = resolver.resolve("https://nhentai.net/search/?q=tag%3A%22sole%20female%22") as ResolvedLink.Feed
        assertEquals("tag:\"sole female\"", tagFeed.request.query)
        assertEquals(SearchScope.TAG, tagFeed.request.scope)

        val characterFeed = resolver.resolve("https://nhentai.net/search/?q=character%3A%22heroine%22") as ResolvedLink.Feed
        assertEquals(SearchScope.CHARACTER, characterFeed.request.scope)

        val artistFeed = resolver.resolve("https://nhentai.net/search/?q=artist%3A%22artist_a%22") as ResolvedLink.Feed
        assertEquals(SearchScope.AUTHOR, artistFeed.request.scope)

        val plainFeed = resolver.resolve("https://nhentai.net/search/?q=elf") as ResolvedLink.Feed
        assertEquals(SearchScope.ALL, plainFeed.request.scope)

        val compoundFeed = resolver.resolve(
            "https://nhentai.net/search/?q=tag%3A%22sole%20female%22%20language%3Aenglish",
        ) as ResolvedLink.Feed
        assertEquals(SearchScope.ALL, compoundFeed.request.scope)

        val emptyValueFeed = resolver.resolve("https://nhentai.net/search/?q=tag%3A%22%22") as ResolvedLink.Feed
        assertEquals(SearchScope.ALL, emptyValueFeed.request.scope)

        val malformedFeed = resolver.resolve("https://nhentai.net/search/?q=tag%3Aa%22b") as ResolvedLink.Feed
        assertEquals(SearchScope.ALL, malformedFeed.request.scope)
    }

    @Test
    fun pageBoundsIncludeEachBoundaryAndExcludeUnknownLengthsOnlyForBoundedQueries() = runTest {
        val http = FakeHttpClientAdapter()
        http.onUrlText("https://nhentai.net/api/v2/cdn", cdnJson)
        val rows = listOf(9, 10, 80, 81, null).mapIndexed { index, pages ->
            gallerySummaryJson(1000 + index, 9000 + index, "Book $index")
                .replace(""""num_pages": 3,""", pages?.let { """"num_pages": $it,""" }.orEmpty())
        }
        http.onMatch({ "/api/v2/search?" in it.url }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, """{"num_pages":2,"result":[${rows.joinToString(",")}]}""")
        }
        val plugin = NhentaiSitePlugin(http)
        suspend fun lengths(min: Int?, max: Int?) = plugin.searchSource.search(
            FeedRequest(
                SiteId.NHENTAI, query = "book", language = ComicLanguage.CHINESE,
                advancedFilters = AdvancedSearchFilters(minPages = min, maxPages = max, excludeTags = listOf("guro")),
            ),
        )
        val result = lengths(10, 80)
        assertEquals(listOf(10, 80), result.items.map { it.pageCount })
        assertEquals(2, result.nextPage)
        assertEquals(listOf(10, 80, 81), lengths(10, null).items.map { it.pageCount })
        assertEquals(listOf(9, 10, 80), lengths(null, 80).items.map { it.pageCount })
        assertEquals(listOf(9, 10, 80, 81, null), lengths(null, null).items.map { it.pageCount })
    }
}
