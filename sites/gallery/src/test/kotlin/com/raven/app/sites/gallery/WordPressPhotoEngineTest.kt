package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteParsedResponse
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WordPressPhotoEngineTest {

    @Test
    fun nativeSearchUsesTheSameResponseForFramesChallengesAndRateLimits() = runTest {
        org.junit.Assume.assumeTrue(RustParsers.available)
        var calls = 0
        val http = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse = error("Unexpected second GET")

            override suspend fun fetchAndParse(
                request: SiteHttpRequest, parseOp: Int, bodyMode: Int, parsePrefix: ByteArray, parseSuffix: ByteArray,
                parseArgument: Long, parseLimit: Int, parseAscending: Boolean,
            ): SiteParsedResponse {
                assertEquals(222, parseOp)
                assertEquals(1, bodyMode)
                assertTrue(parsePrefix.isNotEmpty())
                assertFalse(request.allowCookies)
                assertEquals(40_000L, request.timeoutMs)
                return when (++calls) {
                    1 -> SiteParsedResponse(
                        SiteHttpResponse(200, request.url),
                        RustParsers.encodePacket { int(EMPTY_GALLERY_LISTING); int(0) },
                    )
                    2 -> SiteParsedResponse(SiteHttpResponse(200, request.url, body = "Just a moment".toByteArray()), null)
                    else -> SiteParsedResponse(429, mapOf("Retry-After" to listOf("12")), null)
                }
            }
        }
        val plugin = EveriaSitePlugin(http)
        val query = FeedRequest(SiteId.EVERIA, query = "test")
        assertTrue(plugin.feedSource.loadFeed(query).items.isEmpty())
        val blocked = runCatching { plugin.feedSource.loadFeed(query) }.exceptionOrNull()
        assertTrue(blocked is SiteException.Forbidden && blocked.isChallenge)
        val limited = runCatching { plugin.feedSource.loadFeed(query) }.exceptionOrNull()
        assertTrue(limited is SiteException.RateLimited && limited.retryAfterSeconds == 12L)
        assertEquals(3, calls)
    }

    @Test
    fun lazyLoadAttributesSrcsetAndHighResAnchorFallbackWorkInPriorityOrder() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val url = "https://everia.club/2026/11/05/lazy-test/"
        fakeHttp.stubHtml(
            url,
            """
            <!DOCTYPE html>
            <html><head><title>Lazy Test - Everia.club</title></head><body>
            <article class="post">
              <div class="entry-content">
                <figure><a href="https://cdn.example.net/full-from-anchor.webp">
                  <img data-src="https://cdn.example.net/thumb-data-src.webp"
                       src="data:image/gif;base64,R0lGODlhAQABAIAAAP" />
                </a></figure>
                <figure>
                  <img data-lazy-src="https://cdn.example.net/from-lazy-src.webp"
                       src="data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=" />
                </figure>
                <figure>
                  <img data-src="https://cdn.example.net/from-data-src.jpg"
                       src="https://cdn.example.net/placeholder-low.jpg" />
                </figure>
                <figure>
                  <img src="https://cdn.example.net/small.webp"
                       srcset="https://cdn.example.net/photo.webp?resize=400,600 400w,/photo.webp?resize=800,1200 800w,https://cdn.example.net/photo.webp?resize=1600,2400 1600w" />
                </figure>
                <figure><img src="https://cdn.example.net/icon.svg" /></figure>
                <figure><img src="https://secure.gravatar.com/avatar/12345.jpg" /></figure>
                <figure><img src="https://cdn.example.net/tracking.gif" width="1" height="1" /></figure>
                <figure><img src="https://cdn.example.net/ads/promo.jpg" alt="banner" /></figure>
              </div>
              <footer class="entry-footer">
                <span class="cat-links"><a href="https://everia.club/category/gravure/" rel="category tag">Gravure</a></span>
                <span class="tags-links">
                  <a href="https://everia.club/tag/studio/" rel="tag">Studio</a>
                  <a href="https://everia.club/tag/portrait/" rel="tag">Portrait</a>
                </span>
                <span class="byline"><a href="https://everia.club/author/editor/" rel="author">Editor</a></span>
              </footer>
              <aside><a href="https://everia.club/tag/sidebar-noise/" rel="tag">SidebarNoise</a></aside>
            </article>
            </body></html>
            """.trimIndent(),
        )

        val plugin = EveriaSitePlugin(fakeHttp)
        val detail = plugin.gallerySource.loadGalleryDetail(url)

        assertEquals(
            listOf(
                "https://cdn.example.net/full-from-anchor.webp",
                "https://cdn.example.net/from-lazy-src.webp",
                "https://cdn.example.net/from-data-src.jpg",
                "https://cdn.example.net/photo.webp?resize=1600,2400",
            ),
            detail.pages.map { it.imageUrl },
        )
        // High-res anchor photo preserves distinct lazy thumbnail
        assertEquals("https://cdn.example.net/thumb-data-src.webp", detail.pages.first().thumbUrl)
        // Tags, categories, authors extracted cleanly without aside noise
        assertEquals(listOf("gravure"), detail.categories.map { it.slug })
        assertEquals(listOf("studio", "portrait"), detail.tags.map { it.slug })
        assertEquals(listOf("Editor"), detail.authors.map { it.name })
        assertEquals("Editor", detail.item.author?.name)
    }

    @Test
    fun cardThumbnailsReadLazyAttributesWithoutFollowingPostAnchorHref() {
        val plugin = EveriaSitePlugin(FakeHttpClientAdapter())
        val html = """
            <html><body>
            <div class="rt-holder">
              <a href="https://everia.club/2026/11/05/lazy-card/">
                <img class="rt-img-responsive"
                     src="data:image/gif;base64,R0lGODlhAQABAIAAAP"
                     data-lazy-src="https://miya.fujibox.top/uploads/cover-lazy.webp"
                     width="400" height="600" />
              </a>
              <h3 class="entry-title"><a href="https://everia.club/2026/11/05/lazy-card/">Lazy Card</a></h3>
            </div>
            </body></html>
        """.trimIndent()
        val cards = plugin.engine.parseCards(Jsoup.parse(html, "https://everia.club/"))
        assertEquals(1, cards.size)
        assertEquals("https://miya.fujibox.top/uploads/cover-lazy.webp", cards.single().coverUrl)
        assertEquals(400f / 600f, cards.single().coverAspectRatio!!, 0.001f)
    }

    @Test
    fun passiveCloudflareScriptWithContentDoesNotTriggerChallengeError() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val passiveHtml = """
            <!DOCTYPE html>
            <html><head><title>Latest - 4KHD</title>
            <script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script></head><body>
            <ul><li class="wp-block-post">
              <figure><img src="https://i0.wp.com/pic.4khd.com/a.jpg" width="850" height="1158" /></figure>
              <h2 class="wp-block-post-title"><a href="https://www.4khd.com/content/04/ok-post.html">OK Post</a></h2>
            </li></ul></body></html>
        """.trimIndent()
        fakeHttp.stubHtml("https://www.4khd.com/", passiveHtml)

        val plugin = FourKhdSitePlugin(fakeHttp)
        val page = plugin.feedSource.loadFeed(FeedRequest(SiteId.FOURKHD))
        assertEquals(1, page.items.size)
        assertEquals("ok-post", page.items.single().id)

        // Genuine Cloudflare interstitial challenge MUST throw SiteException.Forbidden(isChallenge = true)
        fakeHttp.stubHtml(
            "https://www.4khd.com/?query-3-page=2",
            "<html><head><title>Just a moment...</title></head><body>Checking your browser... challenge-platform</body></html>",
        )
        val challengeErr = runCatching {
            plugin.feedSource.loadFeed(FeedRequest(SiteId.FOURKHD, page = 2))
        }.exceptionOrNull()
        assertTrue(challengeErr is SiteException.Forbidden && challengeErr.isChallenge)
        assertFalse(GalleryUrlUtils.isChallengeHtml(passiveHtml))
    }

    @Test
    fun httpErrorCodesAndEmptySearchResultsMapToTypedExceptions() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        fakeHttp.stubHtml("https://everia.club/?s=missing", "<html><body><h1>Nothing Found</h1></body></html>")
        fakeHttp.stubHtml("https://everia.club/?s=broken", "<html><body><div>Unexpected layout</div></body></html>")
        fakeHttp.stubHtml("https://everia.club/?s=notfound", "not found", code = 404)
        fakeHttp.stubHtml(
            "https://everia.club/?s=ratelimit",
            "slow down",
            code = 429,
            headers = mapOf("Retry-After" to listOf("45")),
        )
        fakeHttp.stubHtml(
            "https://everia.club/?s=forbidden",
            "blocked",
            code = 403,
            headers = mapOf("cf-mitigated" to listOf("challenge")),
        )
        fakeHttp.stubHtml("https://everia.club/?s=servererr", "oops", code = 502)

        val plugin = EveriaSitePlugin(fakeHttp)

        val empty = plugin.searchSource.search(FeedRequest(SiteId.EVERIA, query = "missing"))
        assertEquals(40_000L, fakeHttp.recordedRequests.last().timeoutMs)
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)

        val parseErr = runCatching { plugin.searchSource.search(FeedRequest(SiteId.EVERIA, query = "broken")) }.exceptionOrNull()
        assertTrue(parseErr is SiteException.ParseError)

        // A 404 on the keyword search itself is "no results", not a broken listing.
        val notFound = plugin.searchSource.search(FeedRequest(SiteId.EVERIA, query = "notfound"))
        assertTrue(notFound.items.isEmpty())
        assertFalse(notFound.hasMore)

        val rateLimit = runCatching { plugin.searchSource.search(FeedRequest(SiteId.EVERIA, query = "ratelimit")) }.exceptionOrNull()
        assertTrue(rateLimit is SiteException.RateLimited)
        assertEquals(45L, (rateLimit as SiteException.RateLimited).retryAfterSeconds)

        val forbidden = runCatching { plugin.searchSource.search(FeedRequest(SiteId.EVERIA, query = "forbidden")) }.exceptionOrNull()
        assertTrue(forbidden is SiteException.Forbidden && forbidden.isChallenge)

        val netErr = runCatching { plugin.searchSource.search(FeedRequest(SiteId.EVERIA, query = "servererr")) }.exceptionOrNull()
        assertTrue(netErr is SiteException.Network)
    }

    @Test
    fun parseTotalPagesReadsBareDataPagedAndStrictPrimaryContainerDoesNotFallback() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val cosplayPlugin = CosplayteleSitePlugin(fakeHttp)

        val pagedDoc = Jsoup.parse(
            """<html><body><div class="pagination"><a href="#" data-paged="14">14</a></div></body></html>""",
        )
        assertEquals(14, cosplayPlugin.engine.parseTotalPages(pagedDoc))

        // Cosplaytele enables strictPrimaryContainer=true on #gallery-1; without #gallery-1, secondary selectors must NOT leak images
        val fallbackTrapDoc = Jsoup.parse(
            """<html><body><div class="entry-content single-page"><img src="https://cosplaytele.com/wp-content/uploads/related-leak.webp" /></div></body></html>""",
        )
        assertEquals(emptyList<String>(), cosplayPlugin.engine.extractImages(fallbackTrapDoc))
    }

    @Test
    fun galleryEpicRscFallbackMatchesOnlyFullCdnImageUrlsNotArbitraryUuids() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val imageUuid = "aaaaaaaa-1111-4111-8111-111111111111"
        val trackerUuid = "99999999-9999-4999-8999-999999999999"
        val html = """
            <html><head><title>Test Gallery - Gallery Epic</title></head><body>
              <div data-analytics-id="$trackerUuid"></div>
              <img src="https://static.galleryepic.xyz/image/$imageUuid" />
              <dl><dt>Published</dt><dd><time dateTime="2026-11-03T00:00:00Z">2026-11-03</time></dd></dl>
            </body></html>
        """.trimIndent()
        val plugin = GalleryEpicSitePlugin(fakeHttp)
        fakeHttp.stubHtml("https://galleryepic.com/en/cosplay/555", html)
        val detail = plugin.gallerySource.loadGalleryDetail("https://galleryepic.com/en/cosplay/555")
        assertEquals(listOf("https://static.galleryepic.xyz/image/$imageUuid"), detail.pages.map { it.imageUrl })
    }

    @Test
    fun contentPageCountDeduplicatesRepeatedPaginationBarsAndTinyAnchorImagesAreFiltered() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val cosplayPlugin = CosplayteleSitePlugin(fakeHttp)

        // Two pagination bars (top + bottom) with pages 1..3 must count 3, not 6.
        val everiaPlugin = EveriaSitePlugin(fakeHttp)
        val duplicateBarsDoc = Jsoup.parse(
            """
            <html><body>
              <div class="page-links"><span class="post-page-numbers">1</span><a class="post-page-numbers" href="/p/2/">2</a><a class="post-page-numbers" href="/p/3/">3</a></div>
              <div class="page-links"><span class="post-page-numbers">1</span><a class="post-page-numbers" href="/p/2/">2</a><a class="post-page-numbers" href="/p/3/">3</a></div>
            </body></html>
            """.trimIndent(),
        )
        assertEquals(3, everiaPlugin.engine.extractContentPageCount(duplicateBarsDoc))

        // Nested <a href="full"><picture><img data-src="thumb"/></picture></a> must resolve full URL ONCE without duplicating thumb.
        val nestedDoc = Jsoup.parse(
            """
            <html><body><div class="entry-content">
              <figure>
                <a href="https://cdn.example.net/full-nested.webp">
                  <picture><img data-src="https://cdn.example.net/thumb-nested.webp" /></picture>
                </a>
              </figure>
              <figure>
                <a href="https://cdn.example.net/ad-click.jpg">
                  <img width="1" height="1" src="https://cdn.example.net/pixel.jpg" alt="banner" />
                </a>
              </figure>
            </div></body></html>
            """.trimIndent(),
        )
        assertEquals(listOf("https://cdn.example.net/full-nested.webp"), everiaPlugin.engine.extractImages(nestedDoc))

        // Normal post containing English phrase "Just a moment" alongside gallery content marker is NOT a CF challenge.
        val phraseUrl = "https://cosplaytele.com/just-a-moment-post/"
        fakeHttp.stubHtml(
            phraseUrl,
            """
            <!DOCTYPE html><html><head><title>Just a moment - Cosplaytele</title></head><body>
              <article class="post"><div class="entry-content">
                <p>Just a moment before the photoshoot!</p>
                <div id="gallery-1"><figure><img src="https://cosplaytele.com/wp-content/uploads/2026/11/ok.webp" /></figure></div>
              </div></article>
            </body></html>
            """.trimIndent(),
        )
        val phraseDetail = cosplayPlugin.gallerySource.loadGalleryDetail(phraseUrl)
        assertEquals(listOf("https://cosplaytele.com/wp-content/uploads/2026/11/ok.webp"), phraseDetail.pages.map { it.imageUrl })
    }

    @Test
    fun oversizedContentPageClaimFailsBeforeAnyExtraFetch() = runTest {
        val postUrl = "https://everia.club/2026/11/05/huge-claim/"
        for (claimed in listOf(WordPressPhotoEngine.MAX_CONTENT_PAGES + 1, 9999)) {
            val fakeHttp = FakeHttpClientAdapter()
            fakeHttp.stubHtml(
                postUrl,
                """
                <html><head><title>Paginated Album - Everia.club</title></head><body>
                <article class="post"><div class="entry-content">
                  <figure><img src="https://cdn.example.net/p1.webp" /></figure>
                </div></article>
                <div class="page-links">
                  <a class="post-page-numbers" href="${postUrl}2/">2</a>
                  <a class="post-page-numbers" href="$postUrl$claimed/">$claimed</a>
                </div></body></html>
                """.trimIndent(),
            )
            val failure = runCatching { EveriaSitePlugin(fakeHttp).gallerySource.loadGalleryDetail(postUrl) }.exceptionOrNull()
            assertTrue(failure is SiteException.ParseError)
            assertTrue(failure?.message.orEmpty().contains("无法完整加载图集"))
            assertEquals(listOf(postUrl), fakeHttp.recordedRequests.map { it.url })
        }
    }

    @Test
    fun batchedContentPageFetchFlattensUnevenPagesInStrictPageThenOffsetOrder() = runTest {
        // 12 pages = two 6-page waves, deliberately uneven image counts. Batching must not
        // reorder pages or lose a page, and flat indices stay page-then-offset sequential.
        val canonical = "https://everia.club/2026/11/06/uneven-waves/"
        val pageCounts = listOf(1, 3, 2, 4, 1, 2, 5, 1, 2, 3, 1, 2)
        val fakeHttp = FakeHttpClientAdapter { req ->
            val pageNumber = Regex("""/uneven-waves/(\d+)/""").find(req.url)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val count = pageCounts.getOrElse(pageNumber - 1) { 1 }
            val images = (0 until count).joinToString("") {
                "<figure><img src=\"https://cdn.example.net/uneven-$pageNumber-$it.webp\" /></figure>"
            }
            val pager = if (pageNumber == 1) {
                "<div class=\"page-links\">" + (1..pageCounts.size).joinToString("") { n ->
                    "<a class=\"post-page-numbers\" href=\"$canonical$n/\">$n</a>"
                } + "</div>"
            } else {
                ""
            }
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                body = "<html><body><article class=\"post\"><div class=\"entry-content\">$images$pager</div></article></body></html>"
                    .toByteArray(),
            )
        }

        val plugin = EveriaSitePlugin(fakeHttp)
        val detail = plugin.gallerySource.loadGalleryDetail(canonical)
        assertEquals(pageCounts.sum(), detail.pageCount)

        val expectedImages = pageCounts.mapIndexed { zeroBased, count ->
            val page = zeroBased + 1
            (0 until count).map { offset -> "https://cdn.example.net/uneven-$page-$offset.webp" }
        }.flatten()
        assertEquals(expectedImages, detail.pages.map { it.imageUrl })

        // Encoded page URLs carry the true content-page coordinate, so pages never collapse.
        val contentPagesInUrls = detail.pages
            .map { it.pageUrl.substringAfterLast('#').split('-')[1].toInt() }
            .distinct()
        assertEquals(pageCounts.size, contentPagesInUrls.size)
        assertEquals((1..pageCounts.size).toList(), contentPagesInUrls)
    }

    @Test
    fun cosplayteleDetailDistinguishesPureImageMarkedMissingAndTwoVideoPostsInDocumentOrder() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val pureUrl = "https://cosplaytele.com/g05-pure-images/"
        fakeHttp.stubHtml(
            pureUrl,
            """
            <!DOCTYPE html><html><head><title>Pure Images - Cosplaytele</title></head><body>
              <article class="post"><div class="entry-content single-page">
                <div id="gallery-1">
                  <figure><img src="https://cosplaytele.com/wp-content/uploads/2026/11/pure-1.webp" /></figure>
                  <figure><img src="https://cosplaytele.com/wp-content/uploads/2026/11/pure-2.webp" /></figure>
                </div>
              </div></article>
            </body></html>
            """.trimIndent(),
        )
        val markedUrl = "https://cosplaytele.com/g05-marked-missing-video/"
        fakeHttp.stubHtml(
            markedUrl,
            """
            <!DOCTYPE html><html><head><title>Marked Video Missing - Cosplaytele</title></head><body>
              <article class="post"><div class="entry-content single-page">
                <div id="gallery-1">
                  <figure><img src="https://cosplaytele.com/wp-content/uploads/2026/11/marked-1.webp" /></figure>
                </div>
                <iframe src="https://example.invalid/embed/33c3b905-5871-4657-9714-6fcfa42148e3"></iframe>
                <iframe src="//cossora.stream/embed/not-a-uuid"></iframe>
              </div></article>
            </body></html>
            """.trimIndent(),
        )
        val firstUuid = "aaaaaaaa-1111-4111-8111-111111111111"
        val secondUuid = "bbbbbbbb-2222-4222-8222-222222222222"
        val outsideUuid = "cccccccc-3333-4333-8333-333333333333"
        val twoVideoUrl = "https://cosplaytele.com/g05-two-videos/"
        fakeHttp.stubHtml(
            twoVideoUrl,
            """
            <!DOCTYPE html><html><head><title>Two Videos - Cosplaytele</title></head><body>
              <article class="post"><div class="entry-content single-page">
                <div id="gallery-1">
                  <figure><img src="https://cosplaytele.com/wp-content/uploads/2026/11/two-1.webp" /></figure>
                </div>
                <iframe data-src="//cossora.stream/embed/$firstUuid"></iframe>
                <iframe src="https://cossora.stream/embed/$secondUuid"></iframe>
                <iframe src="https://cossora.stream/embed/$firstUuid"></iframe>
                <iframe src="https://example.invalid/embed/$outsideUuid"></iframe>
              </div></article>
              <footer><iframe src="https://cossora.stream/embed/$outsideUuid"></iframe></footer>
            </body></html>
            """.trimIndent(),
        )
        val plugin = CosplayteleSitePlugin(fakeHttp)

        val pure = plugin.gallerySource.loadGalleryDetail(pureUrl)
        assertEquals(2, pure.pageCount)
        assertTrue(pure.embeddedVideos.isEmpty())

        val markedMissing = plugin.gallerySource.loadGalleryDetail(markedUrl)
        assertEquals(1, markedMissing.pageCount)
        assertTrue(markedMissing.embeddedVideos.isEmpty())

        val twoVideos = plugin.gallerySource.loadGalleryDetail(twoVideoUrl)
        assertEquals(1, twoVideos.pageCount)
        assertEquals(
            listOf("video-$firstUuid", "video-$secondUuid"),
            twoVideos.embeddedVideos.map { it.id },
        )
        assertEquals(
            listOf("$twoVideoUrl#video-$firstUuid", "$twoVideoUrl#video-$secondUuid"),
            twoVideos.embeddedVideos.map { it.url },
        )
        assertEquals(listOf("文章内视频 1", "文章内视频 2"), twoVideos.embeddedVideos.map { it.title })
    }

    @Test
    fun cosplayteleCardsShowOnlyDeclaredBadgesAndDetailDropsPlaceholderVideos() = runTest {
        val plugin = CosplayteleSitePlugin(FakeHttpClientAdapter())
        val cardsDoc = Jsoup.parse(
            """
            <html><body><main>
              <div class="col post-item">
                <a href="https://cosplaytele.com/pure-images/"><img class="wp-post-image" src="https://cosplaytele.com/wp-content/uploads/2026/11/pure.webp" /></a>
                <h5 class="post-title"><a href="https://cosplaytele.com/pure-images/">Pure set "12 photos"</a></h5>
              </div>
              <div class="col post-item">
                <a href="https://cosplaytele.com/zero-videos/"><img class="wp-post-image" src="https://cosplaytele.com/wp-content/uploads/2026/11/zero.webp" /></a>
                <h5 class="post-title"><a href="https://cosplaytele.com/zero-videos/">Zero videos "12 photos and 0 videos"</a></h5>
              </div>
              <div class="col post-item">
                <a href="https://cosplaytele.com/title-video/"><img class="wp-post-image" src="https://cosplaytele.com/wp-content/uploads/2026/11/title.webp" /></a>
                <h5 class="post-title"><a href="https://cosplaytele.com/title-video/">Title video "99 photos and 1 video"</a></h5>
              </div>
              <div class="col post-item">
                <a href="https://cosplaytele.com/icon-video/"><img class="wp-post-image" src="https://cosplaytele.com/wp-content/uploads/2026/11/icon.webp" /></a>
                <div><i class="icon-play"></i></div>
                <h5 class="post-title"><a href="https://cosplaytele.com/icon-video/">Icon video</a></h5>
              </div>
              <div class="col post-item">
                <a href="https://cosplaytele.com/aria-video/" aria-label="3 videos"><img class="wp-post-image" src="https://cosplaytele.com/wp-content/uploads/2026/11/aria.webp" /></a>
                <h5 class="post-title"><a href="https://cosplaytele.com/aria-video/">Aria video</a></h5>
              </div>
            </main></body></html>
            """.trimIndent(),
            "https://cosplaytele.com/category/video-cosplayyy/",
        )
        val cards = plugin.engine.parseCards(cardsDoc)
        assertEquals(
            listOf(null, null, "含视频", "含视频", "含视频"),
            cards.map { it.extra["badge"] },
        )

        val validArticleUrl = "https://cosplaytele.com/placeholder-videos/"
        val fakeHttp = FakeHttpClientAdapter()
        fakeHttp.stubHtml(
            validArticleUrl,
            """
            <!DOCTYPE html><html><head><title>Placeholder Videos - Cosplaytele</title></head><body>
              <article class="post"><div class="entry-content single-page">
                <div id="gallery-1">
                  <figure><img src="https://cosplaytele.com/wp-content/uploads/2026/11/valid-1.webp" /></figure>
                </div>
              </div></article>
            </body></html>
            """.trimIndent(),
        )
        val config = buildCosplayteleConfig().copy(
            embeddedVideoExtractor = { doc, canonicalUrl, _, _ ->
                assertEquals("Placeholder Videos - Cosplaytele", doc.title())
                listOf(
                    MediaItem(siteId = SiteId.COSPLAYTELE, id = "", url = "$canonicalUrl#missing-id", kind = MediaKind.VIDEO, title = "missing id"),
                    MediaItem(siteId = SiteId.COSPLAYTELE, id = "video-valid", url = "$canonicalUrl#video-valid", kind = MediaKind.VIDEO, title = "valid"),
                    MediaItem(siteId = SiteId.COSPLAYTELE, id = "video-valid", url = "$canonicalUrl#duplicate", kind = MediaKind.VIDEO, title = "duplicate"),
                    MediaItem(siteId = SiteId.COSPLAYTELE, id = "photo-entry", url = "$canonicalUrl#photo", kind = MediaKind.PHOTO, title = "photo"),
                    MediaItem(siteId = SiteId.COSPLAYTELE, id = "video-no-url", url = "", kind = MediaKind.VIDEO, title = "no url"),
                )
            },
        )
        val engine = WordPressPhotoEngine(config, fakeHttp)
        if (RustParsers.available) {
            val source = engine.fetchPostPage(validArticleUrl, 1)
            val native = checkNotNull(engine.rustArticle(source, validArticleUrl))
            assertTrue(checkNotNull(native.embeds).isEmpty())
            assertEquals(1, native.media.images.size)
        }
        val detail = engine.loadGalleryDetail(validArticleUrl)
        assertEquals(listOf("video-valid"), detail.embeddedVideos.map { it.id })
        assertEquals("$validArticleUrl#video-valid", detail.embeddedVideos.single().url)
    }
}
