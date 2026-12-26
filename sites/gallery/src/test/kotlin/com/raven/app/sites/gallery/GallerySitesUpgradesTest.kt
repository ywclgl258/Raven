package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies upgraded gallery capabilities across 4KHD, Everia, 4KUp, GalleryEpic, Cosplaytele,
 * and shared [WordPressPhotoCardParser] / [WordPressPhotoDetailParser] helpers.
 */
class GallerySitesUpgradesTest {

    @Test
    fun everiaWholeListingMatchesTheDocumentParserIncludingPaginationAndCache() {
        val source = GalleryHttpPage(
            html = """
                <main><article class="blog-entry post category-japan tag-test">
                  <div class="thumbnail"><img width="400" height="600" src="/cover.jpg"></div>
                  <h2 class="entry-title"><a href="/2026/11/29/album/">Forest &amp; Light [48P]</a></h2>
                </article><a class="page-numbers" href="/page/3/">3</a></main>
                <article class="post"><h2 class="entry-title"><a href="/2026/11/29/sidebar/">Sidebar</a></h2></article>
            """,
            location = "https://everia.club/",
            fromCache = true,
        )
        val config = buildEveriaConfig()
        val parser = WordPressPhotoCardParser(config, WordPressPhotoRoutes(config))
        val request = FeedRequest(SiteId.EVERIA, section = "latest")
        val expected = parser.parseFeedDocument(source.document(), request, source.fromCache)
        assertEquals("album", expected.items.single().id)
        assertEquals(3, expected.totalPages)
        assertTrue(expected.fromCache)
        val native = parser.rustFeed(source, request)
        if (RustParsers.available) assertEquals(expected, native) else assertNull(native)
    }

    @Test
    fun fourKhdExtractsPublishedMetaDateAndRelatedGalleriesFromBasicE() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val url = "https://www.4khd.com/content/30/sample-main-set.html"
        fakeHttp.stubHtml(
            url,
            """
            <!DOCTYPE html><html><head>
              <title>Sample Model - Main Set[50MB-40photos] - 4KHD</title>
              <meta property="article:published_time" content="2026-11-30T10:59:00+00:00" />
            </head><body>
              <div class="entry-content">
                <p><a href="https://i0.wp.com/pic.4khd.com/main/01.webp?w=1300"><img src="https://i0.wp.com/pic.4khd.com/main/01.webp?w=1300" /></a></p>
              </div>
              <div id="basicE">
                <a href="https://www.4khd.com/content/30/sample-main-set.html">
                  <img src="https://i0.wp.com/pic.4khd.com/main/01.webp" width="850" height="1158" />
                  <p>Self Link Should Be Filtered</p>
                </a>
                <a href="https://www.4khd.com/content/26/related-set-alpha.html">
                  <img src="https://i0.wp.com/pic.4khd.com/rel/alpha.webp?resize=850%2C1158" width="850" height="1158" />
                  <p>Related Alpha &#8211; Vol.2 [120MB-76photos]</p>
                </a>
                <a href="https://example.invalid/content/26/foreign-related.html">
                  <img src="https://example.invalid/bad.webp" /><p>Foreign</p>
                </a>
              </div>
            </body></html>
            """.trimIndent(),
        )

        val plugin = FourKhdSitePlugin(fakeHttp)
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.RELATED))

        val detail = plugin.gallerySource.loadGalleryDetail(url)
        assertEquals("2026-11-30", detail.item.dateLabel)
        assertEquals(1, detail.related.size)
        val rel = detail.related.single()
        assertEquals("related-set-alpha", rel.id)
        assertEquals("https://www.4khd.com/content/26/related-set-alpha.html", rel.url)
        assertEquals("Related Alpha – Vol.2 [120MB-76photos]", rel.title)
        assertEquals(76, rel.pageCount)
        assertTrue(rel.coverUrl.contains("pic.4khd.com"))
    }

    @Test
    fun everiaSupportsRegionSectionsOceanWpSearchCategoryArticlesDatedDatesAndRelated() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val postUrl = "https://everia.club/2026/11/29/sample-japan-set/"
        val relUrl = "https://everia.club/2026/11/28/sample-related-set/"

        // 1. Section routing & LinkResolver round-trip
        val plugin = EveriaSitePlugin(fakeHttp)
        assertEquals(listOf("latest", "japan", "korea", "china", "thailand", "cosplay"), plugin.descriptor.sections.map { it.id })
        assertEquals("https://everia.club/japan-gallery/", plugin.engine.resolveFeedUrl(FeedRequest(SiteId.EVERIA, section = "japan")))
        assertEquals("https://everia.club/china-gallery/page/2/", plugin.engine.resolveFeedUrl(FeedRequest(SiteId.EVERIA, category = "china", page = 2)))
        assertEquals("https://everia.club/category/gravure/page/2/", plugin.engine.resolveFeedUrl(FeedRequest(SiteId.EVERIA, category = "gravure", page = 2)))
        assertEquals(
            ResolvedLink.Feed(FeedRequest(SiteId.EVERIA, section = "china", category = "china", page = 2)),
            plugin.linkResolver.resolve("https://everia.club/china-gallery/page/2/"),
        )

        // 2. OceanWP article.blog-entry / article.post markup on Search, Tag, and Category pages
        fakeHttp.stubHtml(
            "https://everia.club/?s=sample",
            """
            <!DOCTYPE html><html><head><title>Search - Everia.club</title></head><body>
              <article id="post-101" class="blog-entry post type-post category-japan tag-pure-media">
                <div class="search-entry-inner">
                  <div class="thumbnail">
                    <a href="$postUrl" class="thumbnail-link">
                      <img width="400" height="600" src="https://remu.airibox.top/wp-content/uploads/2026/11/SAMPLE_0.webp" alt="Sample Japan Set" />
                    </a>
                  </div>
                  <header><h2 class="blog-entry-title entry-title"><a href="$postUrl">Sample Japan Set [48P]</a></h2></header>
                </div>
              </article>
              <div class="oceanwp-pagination"><ul class="page-numbers">
                <li><a class="page-numbers" href="https://everia.club/page/2/?s=sample">2</a></li>
              </ul></div>
            </body></html>
            """.trimIndent(),
        )
        val searchPage = plugin.searchSource.search(FeedRequest(SiteId.EVERIA, query = "sample"))
        assertEquals(1, searchPage.items.size)
        val item = searchPage.items.single()
        assertEquals("sample-japan-set", item.id)
        assertEquals("Sample Japan Set [48P]", item.title)
        assertEquals("2026-11-29", item.dateLabel)
        assertEquals(48, item.pageCount)
        assertTrue(item.coverUrl.contains("remu.airibox.top"))
        assertTrue(item.tags.any { it.slug == "pure-media" })
        assertTrue(searchPage.hasMore)
        assertEquals(2, searchPage.nextPage)

        // 3. Detail page derives date from dated URL & parses #related-posts
        fakeHttp.stubHtml(
            postUrl,
            """
            <!DOCTYPE html><html><head><title>Sample Japan Set - Everia.club</title></head><body>
              <article class="post"><div class="entry-content">
                <figure><img src="https://karubox.top/wp-content/uploads/2026/11/01.webp" /></figure>
              </div></article>
              <section id="related-posts">
                <article><a href="$relUrl"><img src="https://karubox.top/wp-content/uploads/2026/11/rel.webp" /></a>
                  <h3><a href="$relUrl">Related Photobook</a></h3></article>
                <article><h3><a href="$postUrl">Self</a></h3></article>
              </section>
            </body></html>
            """.trimIndent(),
        )
        val detail = plugin.gallerySource.loadGalleryDetail(postUrl)
        assertEquals("2026-11-29", detail.item.dateLabel)
        assertEquals(1, detail.related.size)
        assertEquals("sample-related-set", detail.related.single().id)
        assertEquals("2026-11-28", detail.related.single().dateLabel)
    }

    @Test
    fun fourKupSupportsCategoriesGgphtMediaRelatedArticlesCommentsAndReservedSlugs() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val postUrl = "https://4kup.net/sample-4kup-set/"
        fakeHttp.stubHtml(
            postUrl,
            """
            <!DOCTYPE html><html><head>
              <title>Sample 4KUp Set - 4kUp</title>
              <meta property="article:published_time" content="2026-11-29T22:13:25+00:00" />
            </head><body>
              <article class="post">
                <div class="entry-content">
                  <div id="gallery">
                    <a class="thumb-photo" href="https://lh5.ggpht.com/demo/s1600/pic-01.webp">
                      <img data-src="https://lh5.ggpht.com/demo/s400/pic-01.webp" src="data:image/gif;base64,R0lGOD" />
                    </a>
                  </div>
                </div>
              </article>
              <div class="related-articles">
                <div class="related-article">
                  <div class="post-thumbnail">
                    <a href="https://4kup.net/related-winter-set/" title="Related Winter Set" class="post-image">
                      <img src="https://lh5.ggpht.com/demo/thumb.jpg" width="605" height="462" alt="Related Winter Set" />
                    </a>
                  </div>
                  <a href="https://4kup.net/related-winter-set/">Related Winter Set [35P]</a>
                </div>
                <div class="related-article">
                  <a href="https://4kup.net/hot-of-week/">Hot of Week</a>
                </div>
              </div>
              <div id="comments" class="comments-area">
                <ol class="comment-list">
                  <li id="comment-501" class="comment">
                    <article class="comment-body">
                      <footer class="comment-meta">
                        <div class="comment-author"><b class="fn">Alice</b></div>
                        <div class="comment-metadata"><time datetime="2026-11-29T23:00:00+00:00">Nov 29</time></div>
                      </footer>
                      <div class="comment-content"><p>Great <em>lighting</em>!</p><p>And<br>quality!</p></div>
                    </article>
                    <ol class="children">
                      <li id="comment-502" class="comment">
                        <article class="comment-body">
                          <footer class="comment-meta"><div class="comment-author"><b class="fn">Bob</b></div></footer>
                          <div class="comment-content"><p>Agreed!</p></div>
                        </article>
                      </li>
                    </ol>
                  </li>
                </ol>
              </div>
            </body></html>
            """.trimIndent(),
        )

        val plugin = FourKupSitePlugin(fakeHttp)
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.RELATED))
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.COMMENTS))
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.LISTING_TAGS))
        assertTrue(plugin.descriptor.matchesMediaHost("blogger.googleusercontent.com"))
        assertTrue(plugin.descriptor.matchesMediaHost("lh3.googleusercontent.com"))
        assertTrue(plugin.descriptor.matchesMediaHost("lh5.ggpht.com"))
        assertTrue(plugin.descriptor.sections.any { it.id == "coser" && it.category == "coser" })
        assertEquals("https://4kup.net/category/coser/page/2/", plugin.engine.resolveFeedUrl(FeedRequest(SiteId.FOURKUP, section = "coser", page = 2)))
        assertNull(plugin.linkResolver.resolve("https://4kup.net/hot-of-week/"))
        assertNull(plugin.linkResolver.resolve("https://4kup.net/hot-of-month/"))

        val detail = plugin.gallerySource.loadGalleryDetail(postUrl)
        assertEquals("2026-11-29", detail.item.dateLabel)
        assertEquals(listOf("https://lh5.ggpht.com/demo/s1600/pic-01.webp"), detail.pages.map { it.imageUrl })
        assertEquals(1, detail.related.size)
        assertEquals("related-winter-set", detail.related.single().id)
        assertEquals(35, detail.related.single().pageCount)
        assertEquals(2, detail.comments.size)
        assertEquals("501", detail.comments[0].id)
        assertEquals("Alice", detail.comments[0].author)
        assertEquals("Great lighting! And quality!", detail.comments[0].body)
        assertEquals("2026-11-29 23:00", detail.comments[0].timestampLabel)
        assertEquals("502", detail.comments[1].id)
        assertEquals("Bob", detail.comments[1].author)
        assertEquals("Agreed!", detail.comments[1].body)
        if (RustParsers.available) {
            val source = plugin.engine.fetchPostPage(postUrl, 1)
            val expected = plugin.engine.extractDetailComments(source.document())
            assertEquals(expected, checkNotNull(source.rustComments()))
            assertEquals(expected, checkNotNull(plugin.engine.rustArticle(source, postUrl)).comments)
        }
        val page = plugin.commentSource.loadComments(postUrl, 0)
        assertEquals(detail.comments, page.comments)
        assertEquals(setOf("501", "502"), page.targets?.replyCounts?.keys)
        assertEquals(listOf("502"), plugin.commentSource.loadComments(postUrl, 1).comments.map { it.id })
    }

    @Test
    fun galleryEpicSupportsParodiesCharactersDirectoriesAuthorNameSearchAndRelated() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        fakeHttp.stubHtml(
            "https://galleryepic.com/en/parodies",
            """
            <html><body><div class="grid">
              <a href="/en/parody/5"><p class="text-xl">Azur Lane<span> · 1738 Sets</span></p></a>
              <a href="/en/parody/72"><p class="text-xl">Blue Archive<span> · 541 Sets</span></p></a>
            </div></body></html>
            """.trimIndent(),
        )
        fakeHttp.stubHtml(
            "https://galleryepic.com/en/characters/2",
            """
            <html><body><div class="grid">
              <a href="/en/character/31"><p>Atago<span> · 159 Sets</span></p></a>
              <a href="/en/character/32"><p>St. Louis<span> · 92 Sets</span></p></a>
            </div><nav><a href="/en/characters/1">1</a><a href="/en/characters/80">80</a></nav></body></html>
            """.trimIndent(),
        )
        fakeHttp.stubHtml(
            "https://galleryepic.com/en/cosers/1?coserName=Hoshilily",
            """<html><body><a href="/en/coser/26/1"><h3>Hoshilily</h3></a></body></html>""",
        )
        fakeHttp.stubHtml(
            "https://galleryepic.com/en/cosplay/11025",
            """
            <html><head><title>Hoshilily – Qingxiao | Gallery Epic</title></head><body>
              <h1>Hoshilily – Qingxiao</h1>
              <script>self.__next_f.push([1,"{\"images\":[\"aaaaaaaa-1111-4111-8111-111111111111\"]}"])</script>
              <section>
                <a href="/en/cosplay/11025"><img src="https://static.galleryepic.xyz/image/aaaaaaaa-1111-4111-8111-111111111111" /><small>Self</small></a>
                <a href="/en/cosplay/11024">
                  <div><img src="https://static.galleryepic.xyz/image/bbbbbbbb-2222-4222-8222-222222222222" alt="Hoshilily cosplay Zhezhi" /><small>11/29/2026</small></div>
                  <small>Hoshilily Wuthering Waves Zhezhi [25P]</small>
                </a>
              </section>
            </body></html>
            """.trimIndent(),
        )

        val plugin = GalleryEpicSitePlugin(fakeHttp)
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.RELATED))

        // Parodies directory
        val parodies = plugin.directorySource.loadDirectory("parodies", page = 1)
        assertEquals(listOf("Azur Lane", "Blue Archive"), parodies.map { it.title })
        assertEquals(listOf(1738, 541), parodies.map { it.itemCount })
        assertEquals(listOf("series:5", "series:72"), parodies.map { it.id })
        assertTrue(plugin.directorySource.loadDirectory("parodies", page = 2).isEmpty())

        // Characters directory
        val chars = plugin.directorySource.loadDirectory("characters", page = 2)
        assertEquals(listOf("Atago", "St. Louis"), chars.map { it.title })
        assertEquals(listOf(159, 92), chars.map { it.itemCount })
        assertEquals(listOf("31", "32"), chars.map { it.id })
        assertTrue(chars.all { it.kind == SearchScope.CHARACTER })

        // LinkResolver for /en, /en/parodies, /en/characters/<page>
        assertEquals(ResolvedLink.Feed(FeedRequest(SiteId.GALLERYEPIC, section = "latest", page = 1)), plugin.linkResolver.resolve("https://galleryepic.com/en"))
        assertEquals(ResolvedLink.Directory(SiteId.GALLERYEPIC, "parodies", "https://galleryepic.com/en/parodies"), plugin.linkResolver.resolve("https://galleryepic.com/en/parodies"))
        assertEquals(ResolvedLink.Directory(SiteId.GALLERYEPIC, "characters:3", "https://galleryepic.com/en/characters/3"), plugin.linkResolver.resolve("https://galleryepic.com/en/characters/3"))

        // Non-numeric AUTHOR search resolves via Coser directory instead of crashing
        val authorSearch = plugin.searchSource.search(FeedRequest(SiteId.GALLERYEPIC, query = "Hoshilily", scope = SearchScope.AUTHOR))
        assertEquals(listOf("26"), authorSearch.items.map { it.id })
        assertEquals("true", authorSearch.items.single().extra["isDirectoryEntry"])

        // Related cosplays on detail page
        val detail = plugin.gallerySource.loadGalleryDetail("https://galleryepic.com/en/cosplay/11025")
        assertEquals(1, detail.related.size)
        val rel = detail.related.single()
        assertEquals("11024", rel.id)
        assertEquals("Hoshilily Wuthering Waves Zhezhi [25P]", rel.title)
        assertEquals("11/29/2026", rel.dateLabel)
        assertEquals(25, rel.pageCount)
    }

    @Test
    fun cosplayteleScopesMainCardsExtractsBlockquoteUrlsFileSizeAndRelatedForGalleryAndVideo() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val embedUuid = "55e5d127-7093-4879-9936-8befc64360a5"
        val aesKey = "03c34d8f64f8ff77b5b4d754bc8e25bf"
        val iv = ByteArray(16) { (it + 1).toByte() }
        val encryptedVideo = CossoraAesProtocol.encrypt("https://cossora.stream/api-embed/$embedUuid/index.m3u8", aesKey, iv)
        val encryptedPoster = CossoraAesProtocol.encrypt("https://cdn.cossora.stream/posters/$embedUuid.jpg", aesKey, iv)

        // 1. Main container scoping excludes sidebar/footer slider widgets
        fakeHttp.stubHtml(
            "https://cosplaytele.com/category/video-cosplayyy/",
            """
            <!DOCTYPE html><html><body>
              <header><div class="col post-item"><h5 class="post-title"><a href="https://cosplaytele.com/header-slider/">Header Slider</a></h5></div></header>
              <main>
                <div class="col post-item">
                  <a href="https://cosplaytele.com/real-video-post/" class="plain" aria-label="Real Video Set">
                    <img class="wp-post-image" src="https://cosplaytele.com/wp-content/uploads/2026/11/real.webp" width="1600" height="1200" />
                  </a>
                  <h5 class="post-title"><a href="https://cosplaytele.com/real-video-post/">Real Video Set "66 photos and 2 videos"</a></h5>
                </div>
              </main>
              <footer><div class="col post-item"><h5 class="post-title"><a href="https://cosplaytele.com/footer-widget/">Footer Widget</a></h5></div></footer>
            </body></html>
            """.trimIndent(),
        )

        val articleUrl = "https://cosplaytele.com/real-video-post/"
        fakeHttp.stubHtml(
            articleUrl,
            """
            <!DOCTYPE html><html><head>
              <title>Machi cosplay Cyrene - Cosplaytele</title>
              <meta property="og:image" content="https://cosplaytele.com/wp-content/uploads/2026/11/og-cover.webp" />
            </head><body>
              <article class="post"><div class="entry-content">
                <blockquote>
                  <p><strong>Cosplayer: <a href="https://cosplaytele.com/category/machi/">Machi馬吉</a></strong><br />
                  <strong>Character: Cyrene</strong><br />
                  <strong>Appear In: <a href="https://cosplaytele.com/tag/honkai-star-rail/">Honkai:Star Rail</a></strong></p>
                  <p><strong>File Size: 420MB</strong></p>
                </blockquote>
                <div id="gallery-1">
                  <figure><a href="https://cosplaytele.com/wp-content/uploads/2026/11/p1.webp"><img src="https://cosplaytele.com/wp-content/uploads/2026/11/p1.webp" /></a></figure>
                </div>
                <iframe src="https://cossora.stream/embed/$embedUuid"></iframe>
                <div class="crp_related">
                  <h3>Recommend For You:</h3>
                  <ul>
                    <li><a href="https://cosplaytele.com/cyrene-swimsuit/" class="crp_link">
                      <figure><img width="2133" height="1600" src="https://cosplaytele.com/wp-content/uploads/2026/08/rel.webp" title="Machi cosplay Cyrene Swimsuit &quot;119 photos&quot;" /></figure>
                      <span class="crp_title">Machi cosplay Cyrene Swimsuit…</span>
                    </a></li>
                    <li><a href="https://cosplaytele.com/24-hours/" class="crp_link"><span class="crp_title">24 Hours</span></a></li>
                  </ul>
                </div>
              </div></article>
            </body></html>
            """.trimIndent(),
        )
        fakeHttp.stubHtml(
            "https://cossora.stream/embed/$embedUuid",
            """<script>const videoURL='$encryptedVideo';const portadaURL='$encryptedPoster';decryptLink(videoURL,'$aesKey');defaultQuality:'1080p'</script>""",
        )

        val plugin = CosplayteleSitePlugin(fakeHttp)
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.RELATED))
        assertEquals(listOf("latest", "cosplay", "cosplay-ero", "cosplay-nudee", "video-cosplayyy"), plugin.descriptor.sections.filterNot { it.isDirectory }.map { it.id })
        assertNull(plugin.linkResolver.resolve("https://cosplaytele.com/24-hours/"))
        val directory = plugin.linkResolver.resolve("https://cosplaytele.com/explore-categories/")
        assertEquals("explore-categories", (directory as ResolvedLink.Directory).section)

        val categoryFeed = plugin.feedSource.loadFeed(FeedRequest(SiteId.COSPLAYTELE, section = "video-cosplayyy"))
        assertEquals(listOf("real-video-post"), categoryFeed.items.map { it.id })
        assertEquals(66, categoryFeed.items.single().pageCount)

        val detail = plugin.gallerySource.loadGalleryDetail(articleUrl)
        assertEquals(1, detail.pageCount) // #gallery-1 strictly isolated from .crp_related
        assertEquals("https://cosplaytele.com/category/machi/", detail.authors.single().url)
        assertEquals("machi", detail.authors.single().id)
        assertEquals("https://cosplaytele.com/tag/honkai-star-rail/", detail.tags.first { it.namespace == "series" }.url)
        assertEquals("420MB", detail.fileSizeLabel)
        assertEquals(1, detail.related.size)
        assertEquals("cyrene-swimsuit", detail.related.single().id)
        assertEquals(119, detail.related.single().pageCount)

        val videoDetail = plugin.videoSource.loadVideoDetail("$articleUrl#video-$embedUuid")
        assertEquals(1, videoDetail.related.size)
        assertEquals("cyrene-swimsuit", videoDetail.related.single().id)
    }

    @Test
    fun photoCountHelperRecognizesMultipleTitleFormats() {
        assertEquals(31, WordPressPhotoCardParser.extractPhotoCountFromTitle("[JP] Model [21MB-31photos]"))
        assertEquals(48, WordPressPhotoCardParser.extractPhotoCountFromTitle("Sample Set [48P]"))
        assertEquals(25, WordPressPhotoCardParser.extractPhotoCountFromTitle("Cosplay (25P)"))
        assertEquals(60, WordPressPhotoCardParser.extractPhotoCountFromTitle("写真集 共60张"))
        assertNull(WordPressPhotoCardParser.extractPhotoCountFromTitle("No photo count here"))
    }
}
