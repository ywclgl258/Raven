package com.raven.app.sites.gallery

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PagedAlbumSiteTest {
    private val http = FakeHttpClientAdapter()
    private val pix = PixiBBSitePlugin(http)
    private val buon = BuonDuaSitePlugin(http)
    private val hub = "https://hub.pixibb.com"
    private val photo = "https://cosplay.pixibb.com/forest/"
    private val video = "${photo}videos/"
    private val root = "https://buondua.com"
    private val work = "$root/sample-3-photos-112"
    private val buonFeed = """
        <article><a href="$work"><div style="background-image:url('//i2.buondua.com/card.jpg')"></div></a>
        <h2><a href="$work">Forest (3 photos)</a></h2></article>
        <h2><a href="/tags">Ignore</a></h2><a href="/hot?start=40">3</a>
        <footer><div class="item-title"><a href="/old-99">Old</a></div></footer>
    """

    private fun card(url: String) = """
        <div class="featured__post-single"><div class="post-thumb">
        <img src="https://wpmedia001.pixibb.com/cover.jpg"></div>
        <h3 class="post-title"><a href="$url">Forest</a></h3></div>
    """

    private fun post(image: String) = """
        <h1 class="post-main-title">Forest</h1><div class="entry-content"><figure class="wp-block-image">
        <img src="https://images01.pixibb.com/$image.jpg"><img src="https://ad.test/banner.jpg">
        </figure></div><img src="https://images01.pixibb.com/related.jpg">
    """

    @Test
    fun homeSeparatesSameSlugAcrossHostsAndMediaKinds() = runTest {
        val other = photo.replace("cosplay.", "sexy.")
        http.stubHtml("$hub/home/", card(photo) + card(video) + card(other) + card(photo) + card("https://ads.test/"), fromCache = true)
        val home = requireNotNull(pix.feedSource).loadHome()
        assertTrue(home.fromCache)
        assertTrue(pix.descriptor.hasCapability(SiteCapability.DUAL_MEDIA))
        assertEquals(listOf("home", "albums", "videos", "models"), pix.descriptor.sections.map { it.id })
        assertEquals(3, home.heroItems.map { it.id }.toSet().size)
        assertEquals(listOf(MediaKind.PHOTO, MediaKind.VIDEO, MediaKind.PHOTO), home.heroItems.map { it.kind })
        assertTrue(home.heroItems.all { it.coverUrl == "https://wpmedia001.pixibb.com/cover.jpg" })
    }

    @Test
    fun threeSectionStackResolvesHomeAlbumsAndVideosRoutes() = runTest {
        val resolver = requireNotNull(pix.linkResolver)
        assertEquals(listOf("home", "albums", "videos", "models"), pix.descriptor.sections.map { it.id })
        val expected = listOf(
            Triple("$hub/home/", "home", 1),
            Triple("$hub/albums/", "albums", 1),
            Triple("$hub/videos/", "videos", 1),
            Triple("$hub/videos/page/2/", "videos", 2),
        )
        expected.forEach { (url, section, page) ->
            assertEquals(url, resolver.canonicalize(url))
            val feed = resolver.resolve(url) as? ResolvedLink.Feed
            assertEquals(section, feed?.request?.section)
            assertEquals(page, feed?.request?.page)
        }
        val root = resolver.resolve("$hub/") as ResolvedLink.Feed
        assertEquals("home", root.request.section)
        assertEquals("$hub/home/", resolver.canonicalize("$hub/"))
    }

    @Test
    fun videoChannelFollowsItsOwnPagesAndSearchRoundTrips() = runTest {
        val resolver = requireNotNull(pix.linkResolver)
        val source = requireNotNull(pix.feedSource)
        val url = "$hub/videos/page/2/"
        http.stubHtml(url, card(video) + """<a href="/videos/page/3/">3</a><a href="/albums/page/5/">5</a>""")
        val feed = source.loadFeed((resolver.resolve(url) as ResolvedLink.Feed).request)
        assertEquals(3, feed.totalPages)
        assertEquals(video, feed.items.single().url)
        http.stubHtml("$hub/videos/", card(video) + """<a href="/videos/page/2/">2</a>""")
        assertEquals(2, source.loadFeed(FeedRequest(pix.id, mediaKind = MediaKind.VIDEO)).nextPage)
        val searchUrl = "$hub/page/2/?s=red+tree"
        http.stubHtml(searchUrl, card(photo))
        val results = requireNotNull(pix.searchSource).search(FeedRequest(pix.id, query = "red tree", page = 2))
        assertEquals(photo, results.items.single().url)
        assertEquals(searchUrl, resolver.canonicalize(searchUrl))
        assertEquals("$hub/albums/", resolver.canonicalize("$hub/albums/"))
        assertNull(resolver.resolve("$hub/page/0/"))
        assertNull(resolver.resolve("$hub/unknown/"))
    }

    @Test
    fun photoPaginationIgnoresOtherPostsAndSupportsRefreshAfterRestart() = runTest {
        http.stubHtml(photo, post("a") + """
            <div class="page-links"><a href="${photo}2/">2</a><a href="/other/42/">42</a></div>
        """)
        http.stubHtml("${photo}2/", post("b"))
        val source = requireNotNull(pix.gallerySource)
        val detail = source.loadGalleryDetail("${photo}2/")
        assertEquals(2, detail.pageCount)
        assertEquals(1, detail.previewPageSize)
        val second = source.loadGalleryPage(detail, 2)
        assertEquals("https://images01.pixibb.com/b.jpg", second.imageUrl)
        assertEquals(second, source.resolvePageImage(second.pageUrl))
        val mismatched = second.pageUrl.replace("/2/#", "/3/#")
        assertTrue(runCatching { source.resolvePageImage(mismatched) }.exceptionOrNull() is SiteException.ParseError)
        assertEquals(2, http.recordedRequests.size)
        http.stubHtml("${photo}2/", post("updated"))
        val fresh = requireNotNull(PixiBBSitePlugin(http).gallerySource).resolvePageImage(second.pageUrl)
        assertEquals("https://images01.pixibb.com/updated.jpg", fresh.imageUrl)
        assertEquals(fresh, source.loadGalleryPage(detail, 2, forceReload = true))
        assertFalse(http.recordedRequests.last().allowCache)
        assertTrue(runCatching { source.loadGalleryPage(detail, 0) }.exceptionOrNull() is SiteException.ParseError)
        assertTrue(runCatching { source.resolvePageImage(photo) }.exceptionOrNull() is SiteException.ParseError)
    }

    @Test
    fun videoEpisodeNumbersFollowPageOrderAndTolerateForeignEmbeds() = runTest {
        http.stubHtml(video, """
            <h1 class="pixibb-videos-heading">Forest</h1>
            <div class="pixibb-video-card" data-embed="https://stream.other.test/e/noise"></div>
            <div class="pixibb-video-card" data-embed="https://myvidplay.com/e/two"></div>
            <div class="pixibb-video-card" data-embed="https://myvidplay.com/e/three"></div>
        """)
        val detail = requireNotNull(pix.videoSource).loadVideoDetail(video)
        // 页面第 1 个嵌入是外站噪音：真实分集保留页面位置编号（第 2、3 集），不重编为 1、2。
        assertEquals(
            listOf(
                "第 2 集" to "https://myvidplay.com/e/two",
                "第 3 集" to "https://myvidplay.com/e/three",
            ),
            detail.externalPlayers.map { it.label to it.url },
        )
    }

    @Test
    fun videoDetailUsesOrderedPlayerLinksAndOmitsUnrelatedFrames() = runTest {
        http.stubHtml(video, """
            <h1 class="pixibb-videos-heading">Forest</h1><meta property="og:image" content="/art.jpg">
            <iframe id="pixibb-player-iframe" src="https://myvidplay.com/e/one"></iframe>
            <iframe src="https://ads.test/ad"></iframe>
            <div class="pixibb-video-card" data-embed="https://myvidplay.com/e/one"></div>
            <div class="pixibb-video-card" data-embed="https://myvidplay.com/e/two"></div>
            <div class="pixibb-video-card" data-embed="https://myvidplay.com.evil.test/e/ad"></div>
        """)
        val source = requireNotNull(pix.videoSource)
        val detail = source.loadVideoDetail(video)
        assertEquals(MediaKind.VIDEO, detail.item.kind)
        assertEquals("https://cosplay.pixibb.com/art.jpg", detail.item.coverUrl)
        assertEquals(listOf("第 1 集", "第 2 集"), detail.externalPlayers.map { it.label })
        assertTrue(detail.streams.isEmpty())
        assertTrue(runCatching { source.loadVideoDetail(photo) }.exceptionOrNull() is SiteException.Unsupported)
        http.stubHtml(video, "<h1 class=pixibb-videos-heading>Forest</h1>")
        val fallback = source.loadVideoDetail(video).externalPlayers.single()
        assertEquals(video, fallback.url)
        // provider 置站点名后，播放器「站外播放」表单按 sitePlayer 走 CustomTabs 原站页。
        assertEquals("PixiBB", fallback.provider)
    }

    @Test
    fun hotAndLatestUseDistinctRoutesAndCssCovers() = runTest {
        val source = requireNotNull(buon.feedSource)
        http.stubHtml("$root/hot", buonFeed)
        http.stubHtml("$root/?start=20", buonFeed)
        http.stubHtml("$root/hot?start=20", buonFeed)
        val page = requireNotNull(source.loadHome().primaryFeedPage)
        assertEquals(3, page.totalPages)
        val item = page.items.single()
        assertEquals("112", item.id)
        assertEquals(3, item.pageCount)
        assertEquals("https://i2.buondua.com/card.jpg", item.coverUrl)
        assertFalse(source.loadFeed(FeedRequest(buon.id, "latest", page = 2)).hasMore)
        val resolver = requireNotNull(buon.linkResolver)
        val next = resolver.resolve("$root/hot?start=20") as ResolvedLink.Feed
        assertEquals(2, next.request.page)
        assertEquals(3, source.loadFeed(next.request).nextPage)
        assertNull(resolver.resolve("$root/hot?start=21"))
        val rows = (1..20).joinToString("") {
            """<div class="blog"><div class="items-row"><h2><a href="/album-$it">Album $it</a></h2></div></div>"""
        }
        http.stubHtml("$root/hot", rows + """<footer><h2><a href="/extra-45">Extra</a></h2></footer>""")
        assertEquals(20, source.loadFeed(FeedRequest(buon.id)).items.size)
        assertTrue(buon.searchSource != null)
        assertNull(buon.linkResolver?.resolve("$root/collection/album-2"))
        assertFalse(requireNotNull(buon.linkResolver).canHandle("https://i2.buondua.com/image-32"))
    }

    @Test
    fun queryOnlyPaginationKeepsTheBuonDuaArticlePath() = runTest {
        http.stubHtml(work, """
            <h1>Forest (2 photos)</h1>
            <div class="article-fulltext"><img src="/first.jpg"></div>
            <a href="?start=1">2</a>
        """)
        http.stubHtml("$work?start=1", """<div class="article-fulltext"><img src="/second.jpg"></div>""")
        val detail = requireNotNull(buon.gallerySource).loadGalleryDetail(work)
        assertEquals(listOf("$root/first.jpg", "$root/second.jpg"), detail.pages.map { it.imageUrl })
    }

    @Test
    fun buonDuaAlbumKeepsVariablePageSizesAndSupportsStartLinks() = runTest {
        http.stubHtml(work, """
            <h1>Forest (3 photos) - ( Page 1 / 2 )</h1><a href="$work?start=1">2</a>
            <img alt="Forest photo 1-0" data-src="//i2.buondua.com/a.jpg">
            <img alt="Forest photo 1-1" src="//i2.buondua.com/b.jpg">
        """)
        http.stubHtml("$work?start=1", """<div class="article-fulltext"><img src="/c.jpg"></div>""")
        val source = requireNotNull(buon.gallerySource)
        val detail = source.loadGalleryDetail("$work?start=1")
        assertEquals(listOf(1, 2, 3), detail.pages.map { it.index })
        assertEquals("$root/c.jpg", detail.pages.last().imageUrl)
        assertEquals("https://i2.buondua.com/a.jpg", detail.item.coverUrl)
        assertEquals(detail.pages.last(), source.resolvePageImage(detail.pages.last().pageUrl))
    }

    @Test
    fun largeBuonDuaArticleResolvesOnlyRequestedBlocksDespitePassiveScript() = runTest {
        fun block(page: Int, size: Int) = """
            <h1>Sample (911 photos + 67 videos) - ( Page $page / 46 )</h1>
            <div class="article-fulltext">
                ${(1..size).joinToString("") { "<img src='/page-$page-$it.jpg'>" }}
            </div>
            <a href="$work?page=2">2</a>
            <script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script>
        """
        http.stubHtml(work, block(1, 20))
        http.stubHtml("$work?page=46", block(46, 11))
        val source = requireNotNull(buon.gallerySource)
        val detail = source.loadGalleryDetail(work)
        assertEquals(911, detail.pageCount)
        assertEquals(1, http.recordedRequests.size)
        assertEquals("$root/page-1-20.jpg", source.loadGalleryPage(detail, 20).imageUrl)
        assertEquals("$root/page-46-11.jpg", source.resolvePageImage(detail.pages.last().pageUrl).imageUrl)
        assertEquals("$root/page-46-1.jpg", source.loadGalleryPage(detail, 901).imageUrl)
        assertEquals(2, http.recordedRequests.size)
        http.stubHtml("$work?page=2", block(1, 20))
        assertTrue(runCatching { source.loadGalleryPage(detail, 21) }.exceptionOrNull() is SiteException.ParseError)
    }

    @Test
    fun interruptedBlocksRetryInPlaceWithoutCachingAChallengeShortOrOverlappingBlock() = runTest {
        fun page(number: Int, range: IntRange) = """
            <h1>Sample (41 photos) - ( Page $number / 3 )</h1>
            <div class="article-fulltext">${range.joinToString("") { "<img src='/picture-$it.jpg'>" }}</div>
            <a href="$work?page=2">2</a>
        """
        val second = "$work?page=2"
        http.stubHtml(work, page(1, 1..20))
        val source = requireNotNull(buon.gallerySource)
        val detail = source.loadGalleryDetail(work)
        assertEquals("20", detail.item.extra["albumBlockSize"])
        http.stubHtml(second, "Just a moment...", 503, mapOf("cf-mitigated" to listOf("challenge")))
        val blocked = runCatching { source.loadGalleryPage(detail, 21) }.exceptionOrNull()
        assertTrue(blocked is SiteException.Forbidden && blocked.isChallenge)
        listOf(21..35, 20..39).forEach { invalid ->
            http.stubHtml(second, page(2, invalid))
            val failure = runCatching { source.loadGalleryPage(detail, 21) }.exceptionOrNull()
            assertTrue(failure is SiteException.ParseError)
        }
        http.stubHtml(second, page(2, 21..40))
        http.stubHtml("$work?page=3", page(3, 41..41))
        listOf(21, 20, 21, 40, 41).forEach { index ->
            assertEquals("$root/picture-$index.jpg", source.loadGalleryPage(detail, index).imageUrl)
        }
        assertEquals(6, http.recordedRequests.size)
        val reopened = requireNotNull(BuonDuaSitePlugin(http).gallerySource)
        assertEquals("$root/picture-21.jpg", reopened.resolvePageImage(detail.pages[20].pageUrl).imageUrl)
        assertEquals(7, http.recordedRequests.size)
    }

    @Test
    fun variableBlocksRejectPartialOverlapOrTruncationAndRetryWithoutReusingInvalidContent() = runTest {
        fun images(ids: List<Int>) = """<div class="article-fulltext">${ids.joinToString("") { "<img src='/p$it.jpg'>" }}</div>"""
        val first = """<h1>Forest (4 photos) - ( Page 1 / 2 )</h1><a href="$work?start=1">2</a>"""
        http.stubHtml(work, first + images(listOf(1, 2)))
        val source = requireNotNull(buon.gallerySource)
        listOf(listOf(2, 3), listOf(1, 2), listOf(3)).forEach { invalid ->
            http.stubHtml("$work?start=1", images(invalid))
            val failure = suspendRunCatching { source.loadGalleryDetail(work) }.exceptionOrNull()
            assertTrue(failure is SiteException.ParseError)
        }
        http.stubHtml("$work?start=1", images(listOf(3, 4)))
        assertEquals((1..4).map { "$root/p$it.jpg" }, source.loadGalleryDetail(work).pages.map { it.imageUrl })
        assertEquals(4, http.recordedRequests.count { it.url == "$work?start=1" })
    }

    @Test
    fun aStillOpenArticleValidatesOldBlocksAfterOtherAlbumsAndAfterRestoringTheDetail() = runTest {
        fun part(url: String, number: Int, ids: IntRange) = """
            <h1>Forest (41 photos) - ( Page $number / 3 )</h1><a href="$url?page=2">2</a>
            <div class="article-fulltext">${ids.joinToString("") { "<img src='/p$it.jpg'>" }}</div>
        """
        val source = requireNotNull(buon.gallerySource)
        http.stubHtml(work, part(work, 1, 1..20))
        val detail = source.loadGalleryDetail(work)
        http.stubHtml("$work?page=2", part(work, 2, 21..40))
        assertEquals("$root/p21.jpg", source.loadGalleryPage(detail, 21).imageUrl)
        repeat(5) { id ->
            val other = "$root/other-${id + 1}"
            http.stubHtml(other, part(other, 1, 1..20))
            source.loadGalleryDetail(other)
        }
        http.stubHtml("$work?page=3", part(work, 3, 40..40))
        val overlap = suspendRunCatching { source.loadGalleryPage(detail, 41) }.exceptionOrNull()
        assertTrue(overlap is SiteException.ParseError)
        http.stubHtml("$work?page=3", part(work, 3, 41..41))
        assertEquals("$root/p41.jpg", source.loadGalleryPage(detail, 41).imageUrl)
        val restored = requireNotNull(BuonDuaSitePlugin(http).gallerySource)
        http.stubHtml("$work?page=2", part(work, 2, 21..23))
        val partial = suspendRunCatching { restored.loadGalleryPage(detail, 21) }.exceptionOrNull()
        assertTrue(partial is SiteException.ParseError)
    }

    @Test
    fun aRedirectCannotChangeTheAlbumFeedSectionPageOrQuery() = runTest {
        val hot = FeedRequest(buon.id, "hot", page = 2)
        listOf("$root/?start=20", "$root/hot", "$root/hot?start=40").forEach { redirect ->
            http.stubHtml("$root/hot?start=20", buonFeed, finalUrl = redirect)
            assertTrue(suspendRunCatching { buon.feedSource?.loadFeed(hot) }.exceptionOrNull() is SiteException.ParseError)
        }
        val search = FeedRequest(pix.id, query = "red tree", page = 2)
        val searchUrl = "$hub/page/2/?s=red+tree"
        listOf("$hub/videos/page/2/", "$hub/page/2/?s=blue", "$hub/?s=red+tree").forEach { redirect ->
            http.stubHtml(searchUrl, card(photo), finalUrl = redirect)
            assertTrue(suspendRunCatching { pix.searchSource?.search(search) }.exceptionOrNull() is SiteException.ParseError)
        }
        http.stubHtml(searchUrl, card(video), finalUrl = "$hub/page/2/?s=red%20tree")
        assertEquals(video, pix.searchSource?.search(search)?.items?.single()?.url)
    }

    @Test
    fun unexpectedContentAndUnboundedPageCountsFailBeforeFurtherRequests() = runTest {
        val source = requireNotNull(buon.gallerySource)
        http.stubHtml(work, """<h1>Page 1 / 999999</h1><img alt="A photo 1-1" src="/a.jpg">""")
        assertTrue(runCatching { source.loadGalleryDetail(work) }.exceptionOrNull() is SiteException.ParseError)
        assertEquals(1, http.recordedRequests.size)
        http.stubHtml(work, """<h1>Forest</h1><img alt="A photo 1-1" src="https://foreign.test/a.jpg">""")
        assertTrue(runCatching { source.loadGalleryDetail(work) }.exceptionOrNull() is SiteException.ParseError)
        http.stubHtml("$root/hot", "Just a moment...", 403, mapOf("cf-mitigated" to listOf("challenge")))
        val failure = runCatching { buon.feedSource?.loadHome() }.exceptionOrNull() as SiteException.Forbidden
        assertTrue(failure.isChallenge)
    }

    @Test
    fun buonDuaIgnoresRelatedAlbumThumbnailsWithPhotoInAlt() = runTest {
        fun pageHtml(page: Int, range: IntRange) = """
            <h1>Sample (103 photos) - ( Page $page / 6 )</h1>
            <div class="article-fulltext">
                ${range.joinToString("") { "<img src='https://i2.buondua.com/2026/58284/p-$it.jpeg' alt='Sample (103 photos) photo $page-${it - 1}'>" }}
            </div>
            <a href="$work?page=2">2</a>
            <div class="footer is-full">
                <div class="popular-item"><div class="item-image">
                    <a class="popunder" href="/djawa-photo-24312">
                        <img src="https://cdn.buondua.com/footer-related.jpg" alt="DJAWA Photo - Test (130 photos)">
                    </a>
                </div></div>
            </div>
            <div class="bottom-articles"><div class="items-row">
                <a href="/other-999">
                    <img src="https://cdn.buondua.com/bottom-related.jpg" alt="DJAWA Photo - Other (50 photos)">
                </a>
            </div></div>
        """
        http.stubHtml(work, pageHtml(1, 1..20))
        http.stubHtml("$work?page=2", pageHtml(2, 21..40))
        val source = requireNotNull(buon.gallerySource)
        val detail = source.loadGalleryDetail(work)
        assertEquals(103, detail.pageCount)
        assertEquals(1, http.recordedRequests.size)
        assertEquals("https://i2.buondua.com/2026/58284/p-20.jpeg", source.loadGalleryPage(detail, 20).imageUrl)
        assertEquals("https://i2.buondua.com/2026/58284/p-21.jpeg", source.loadGalleryPage(detail, 21).imageUrl)
        assertTrue(detail.pages.none { it.imageUrl.contains("related.jpg") })
    }

    @Test
    fun multiplePagesCannotSilentlyRepeatOrRedirect() = runTest {
        val source = requireNotNull(buon.gallerySource)
        val content = """<h1>Forest</h1><img alt="A photo 1-1" src="/a.jpg"><a href="$work?page=2">2</a>"""
        http.stubHtml(work, content)
        http.stubHtml("$work?page=2", content)
        assertTrue(runCatching { source.loadGalleryDetail(work) }.exceptionOrNull() is SiteException.ParseError)
        http.stubHtml("$work?page=2", content, finalUrl = "$root/different-45")
        assertTrue(runCatching { BuonDuaSitePlugin(http).gallerySource?.loadGalleryDetail(work) }.exceptionOrNull() is SiteException.ParseError)
        val resolver = requireNotNull(pix.linkResolver)
        assertNull(resolver.resolve("https://cosplay.pixibb.com/forest/subpath/"))
        assertNull(resolver.resolve("https://images01.pixibb.com/forest/"))
        assertNull(resolver.resolve("https://sexy.pixibb.com/wp-admin/"))
    }
}
