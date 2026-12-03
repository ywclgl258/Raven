package com.raven.app.sites.comic

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Focused regression & capability tests covering the upgraded features across all 12 comic plugins:
 * E-Hentai, ExHentai, nhentai, Hitomi, WNACG, JMComic, CopyManga, Relamanhua,
 * Baozimh, Guazimanhua, Hipmh, and Manwa2, plus file-size redline checks.
 */
class ComicSitesUpgradeTest {

    // -------------------------------------------------------------------------
    // 1. E-Hentai & ExHentai
    // -------------------------------------------------------------------------

    @Test
    fun `eh and exhentai parse comments, favcount, listing date and uploader, character scope, and extra links`() = runTest {
        val http = FakeHttpClientAdapter()
        val sessions = InMemorySiteSessionStore()
        val eh = EhentaiSitePlugin(http, sessions)
        val ex = ExhentaiSitePlugin(http, sessions)

        assertTrue(eh.descriptor.hasCapability(SiteCapability.COMMENTS))
        assertTrue(ex.descriptor.hasCapability(SiteCapability.COMMENTS))
        assertTrue(SearchScope.CHARACTER in eh.searchSource.supportedScopes)
        assertTrue(SearchScope.CHARACTER in eh.descriptor.searchScopes)

        // Character scope formatting & link resolution
        val charUrl = EhFeedQuery(eh.descriptor, SiteId.EHENTAI).resolveFeedUrl(
            FeedRequest(
                siteId = SiteId.EHENTAI,
                query = "alice margatroid",
                scope = SearchScope.CHARACTER,
            ),
        )
        assertTrue("Unexpected character URL: $charUrl", charUrl.contains("character") && charUrl.contains("alice"))

        val uploaderResolved = eh.linkResolver.resolve("https://e-hentai.org/uploader/TestUploader")
        assertTrue(uploaderResolved is ResolvedLink.Feed)
        assertEquals("TestUploader", (uploaderResolved as ResolvedLink.Feed).request.query)
        assertEquals(SearchScope.AUTHOR, uploaderResolved.request.scope)

        val toplistResolved = eh.linkResolver.resolve("https://e-hentai.org/toplist.php?tl=13")
        assertTrue(toplistResolved is ResolvedLink.Feed)
        assertEquals("toplist", (toplistResolved as ResolvedLink.Feed).request.section)

        val watchedResolved = eh.linkResolver.resolve("https://e-hentai.org/watched")
        assertTrue(watchedResolved is ResolvedLink.Feed)
        assertEquals("watched", (watchedResolved as ResolvedLink.Feed).request.section)

        // Listing date & uploader extraction
        val listHtml = """
            <html><body>
              <table class="itg gltc">
                <tr>
                  <td class="gl1c glcat"><div class="cn">Doujinshi</div></td>
                  <td class="gl2c">
                    <div class="glthumb"><img src="https://ehgt.org/t/01/thumb.jpg" /></div>
                    <div id="posted_12345">2026-03-14 08:20</div>
                  </td>
                  <td class="gl3c glname"><a href="https://e-hentai.org/g/12345/abcdef1234/"><div class="glink">Sample Book</div></a></td>
                  <td class="gl4c glhide">
                    <div><a href="https://e-hentai.org/uploader/DemoUp">DemoUp</a></div>
                    <div>42 pages</div>
                  </td>
                </tr>
              </table>
            </body></html>
        """.trimIndent()
        http.onMatch({ it.url.startsWith("https://e-hentai.org") && !it.url.contains("/g/") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, listHtml)
        }
        val feed = eh.feedSource.loadFeed(FeedRequest(siteId = SiteId.EHENTAI))
        assertEquals(1, feed.items.size)
        assertEquals("2026-03-14 08:20", feed.items[0].dateLabel)
        assertEquals("DemoUp", feed.items[0].author?.name)

        // Detail comments (#cdiv .c1), #favcount, and #rating_count
        val detailHtml = """
            <html><body>
              <h1 id="gn">Commented Gallery</h1>
              <div id="gd1"><div style="background:url(https://ehgt.org/t/01/cover.jpg)"></div></div>
              <div id="gdc"><div class="cs">Doujinshi</div></div>
              <div id="gdd">
                <table>
                  <tr><td class="gdt1">Posted:</td><td class="gdt2">2026-03-14 08:20</td></tr>
                  <tr><td class="gdt1">Language:</td><td class="gdt2">Chinese</td></tr>
                  <tr><td class="gdt1">Length:</td><td class="gdt2">2 pages</td></tr>
                  <tr><td class="gdt1">Favorited:</td><td class="gdt2" id="favcount">318 times</td></tr>
                </table>
              </div>
              <div id="gdr"><table><tr><td id="rating_count">47</td><td id="rating_label">Average: 4.85</td></tr></table></div>
              <div id="gdt">
                <a href="https://e-hentai.org/s/aaaaaaaaaa/12345-1"><img src="https://ehgt.org/t/1.jpg" /></a>
                <a href="https://e-hentai.org/s/bbbbbbbbbb/12345-2"><img src="https://ehgt.org/t/2.jpg" /></a>
              </div>
              <div id="cdiv">
                <div class="c1">
                  <div class="c2">
                    <div class="c3">Posted on 15 March 2026, 10:00 by: <a href="https://e-hentai.org/uploader/Alice">Alice</a></div>
                    <div class="c5 nosel">Score <span id="comment_score_9001">+12</span></div>
                  </div>
                  <div class="c6" id="comment_9001">Line one<br/>Line two</div>
                </div>
              </div>
            </body></html>
        """.trimIndent()
        http.onMatch({ it.url.contains("/g/12345/abcdef1234/") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, detailHtml)
        }
        val detail = eh.gallerySource.loadGalleryDetail("https://e-hentai.org/g/12345/abcdef1234/")
        assertEquals(318L, detail.item.likes)
        assertEquals("47", detail.item.extra["ratingCount"])
        assertEquals(1, detail.comments.size)
        assertEquals("9001", detail.comments[0].id)
        assertEquals("Alice", detail.comments[0].author)
        assertEquals("Line one\nLine two", detail.comments[0].body)
        assertEquals(12, detail.comments[0].likes)
    }

    // -------------------------------------------------------------------------
    // 2. nhentai
    // -------------------------------------------------------------------------

    @Test
    fun `nhentai enriches loadHome, parses related, group, upload_date, popular_week, categories, and cdn reload`() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = NhentaiSitePlugin(http)

        assertTrue(plugin.descriptor.hasCapability(SiteCapability.RELATED))
        assertTrue(plugin.descriptor.sections.any { it.id == "popular_week" })
        assertTrue(plugin.descriptor.sections.any { it.id == "western" })
        assertTrue(plugin.descriptor.sections.any { it.id == "imageset" })
        assertTrue(plugin.descriptor.sections.any { it.id == "cosplay" })

        val weekUrl = plugin.resolveApiUrl(FeedRequest(siteId = SiteId.NHENTAI, section = "popular_week"))
        assertTrue(weekUrl.contains("sort=popular-week"))

        val cdnJson = """
            {"image_servers":["https://i1.nhentai.net","https://i2.nhentai.net"],"thumb_servers":["https://t1.nhentai.net"]}
        """.trimIndent()
        val searchJson = """
            {
              "result": [
                {"id": 500001, "media_id": "9001", "english_title": "Latest Sample", "thumbnail": "galleries/9001/thumb.jpg", "num_pages": 18, "tag_ids": [29963]}
              ],
              "num_pages": 3
            }
        """.trimIndent()
        val popularJson = """
            [
              {"id": 500002, "media_id": "9002", "english_title": "Popular Today", "thumbnail": "galleries/9002/thumb.jpg", "num_pages": 24, "tag_ids": [29963]}
            ]
        """.trimIndent()
        val detailJson = """
            {
              "id": 500001,
              "media_id": "9001",
              "title": {"english": "Latest Sample", "japanese": "サンプル", "pretty": "Latest Sample"},
              "cover": {"path": "galleries/9001/cover.jpg"},
              "thumbnail": {"path": "galleries/9001/thumb.jpg"},
              "num_pages": 2,
              "num_favorites": 420,
              "upload_date": 1704067200,
              "tags": [
                {"id": 1, "type": "group", "name": "demo circle", "url": "/group/demo-circle/"},
                {"id": 2, "type": "language", "name": "chinese", "url": "/language/chinese/"}
              ],
              "pages": [
                {"number": 1, "path": "galleries/9001/1.jpg", "thumbnail": "galleries/9001/1t.jpg"},
                {"number": 2, "path": "galleries/9001/2.png", "thumbnail": "galleries/9001/2t.png"}
              ]
            }
        """.trimIndent()
        val relatedJson = """
            {
              "result": [
                {"id": 500099, "media_id": "9099", "english_title": "Related Book", "thumbnail": "galleries/9099/thumb.jpg", "num_pages": 12, "tag_ids": [29963]}
              ]
            }
        """.trimIndent()

        http.onUrlText("https://nhentai.net/api/v2/cdn", cdnJson)
        http.onMatch({ it.url.contains("/api/v2/search") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, searchJson)
        }
        http.onMatch({ it.url.contains("/api/v2/galleries/popular") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, popularJson)
        }
        http.onMatch({ it.url.endsWith("/api/v2/galleries/500001") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, detailJson)
        }
        http.onMatch({ it.url.endsWith("/api/v2/galleries/500001/related") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, relatedJson)
        }

        val home = plugin.feedSource.loadHome(ComicLanguage.CHINESE)
        assertTrue(home.heroItems.isNotEmpty())
        assertTrue(home.sections.any { it.id == "popular" })

        val detail = plugin.gallerySource.loadGalleryDetail("https://nhentai.net/g/500001/")
        assertEquals("2024-01-01", detail.item.dateLabel)
        assertTrue(detail.authors.any { it.name == "demo circle" && it.role == "group" })
        assertEquals(1, detail.related.size)
        assertEquals("500099", detail.related[0].id)

        val reloadUrl = plugin.gallerySource.reloadUrlOnError(
            SiteException.Network("cdn timeout", siteId = SiteId.NHENTAI),
            detail.pages[0],
        )
        assertNotNull(reloadUrl)
        val rotated = plugin.gallerySource.resolvePageImage(reloadUrl!!, forceReload = true)
        assertTrue(rotated.imageUrl.contains("galleries/9001/1.jpg"))
        assertTrue(rotated.imageUrl != detail.pages[0].imageUrl)
    }

    // -------------------------------------------------------------------------
    // 3. Hitomi
    // -------------------------------------------------------------------------

    @Test
    fun `hitomi supports popular periods, imageset, category filter, related fetch, and facet link resolver`() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = HitomiSitePlugin(http)

        assertTrue(plugin.descriptor.hasCapability(SiteCapability.RELATED))
        assertEquals(
            "https://ltn.gold-usergeneratedcontent.net/popular/today-chinese.nozomi",
            HitomiProtocol.nozomiUrl("language:chinese", popular = true, period = "today"),
        )
        assertEquals(
            "https://ltn.gold-usergeneratedcontent.net/popular/week-all.nozomi",
            HitomiProtocol.nozomiUrl("", popular = true, period = "week"),
        )
        assertEquals(
            "https://ltn.gold-usergeneratedcontent.net/popular/month-japanese.nozomi",
            HitomiProtocol.nozomiUrl("language:japanese", popular = true, period = "month"),
        )

        // Facet link resolver preserves underscore tag syntax for Hitomi query engine
        val tagLink = plugin.linkResolver.resolve("https://hitomi.la/tag/female%3Aschoolgirl%20uniform-all.html")
        assertTrue(tagLink is ResolvedLink.Feed)
        assertEquals(SearchScope.TAG, (tagLink as ResolvedLink.Feed).request.scope)
        assertEquals("female:schoolgirl_uniform", tagLink.request.query)

        val artistLink = plugin.linkResolver.resolve("https://hitomi.la/artist/demo%20artist-all.html")
        assertTrue(artistLink is ResolvedLink.Feed)
        assertEquals(SearchScope.AUTHOR, (artistLink as ResolvedLink.Feed).request.scope)

        val langLink = plugin.linkResolver.resolve("https://hitomi.la/index-chinese.html")
        assertTrue(langLink is ResolvedLink.Feed)
        assertEquals(ComicLanguage.CHINESE, (langLink as ResolvedLink.Feed).request.language)

        // Detail with related IDs
        val ggJs = """
            var gg = {
              b: '1700000000/',
              m: function(g) { var o = 0; switch (g) { case 1: o = 1; break; } return o; }
            };
        """.trimIndent()
        val g1Js = """
            var galleryinfo = {
              "id": "1001",
              "title": "Main Hitomi Book",
              "type": "doujinshi",
              "language": "chinese",
              "date": "2026-02-01 00:00:00-06",
              "related": [1002, 9999],
              "files": [{"name": "01.jpg", "hash": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", "haswebp": 1}]
            }
        """.trimIndent()
        val g2Js = """
            var galleryinfo = {
              "id": "1002",
              "title": "Related Hitomi Book",
              "type": "manga",
              "language": "chinese",
              "date": "2026-01-20 00:00:00-06",
              "files": [{"name": "01.jpg", "hash": "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789", "haswebp": 1}]
            }
        """.trimIndent()
        http.onUrlText("https://ltn.gold-usergeneratedcontent.net/gg.js", ggJs)
        http.onUrlText("https://ltn.gold-usergeneratedcontent.net/galleries/1001.js", g1Js)
        http.onUrlText("https://ltn.gold-usergeneratedcontent.net/galleries/1002.js", g2Js)

        val idsBytes = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(1001).array()
        http.onBinaryWithRange("https://ltn.gold-usergeneratedcontent.net/index-chinese.nozomi", idsBytes)
        http.onUrlText("https://ltn.gold-usergeneratedcontent.net/popular/today-chinese.nozomi", "", code = 404)
        http.onBinaryWithRange("https://ltn.gold-usergeneratedcontent.net/popular/year-chinese.nozomi", idsBytes)

        val home = plugin.feedSource.loadHome(ComicLanguage.CHINESE)
        assertTrue(home.heroItems.isNotEmpty())
        val ranking = home.sections.single()
        assertEquals("popular", ranking.id)
        assertEquals("年度热门", ranking.title)
        assertEquals(
            FeedRequest(SiteId.HITOMI, section = "popular", sort = FeedSort.POPULAR, language = ComicLanguage.CHINESE),
            ranking.seeAllRequest,
        )

        val detail = plugin.gallerySource.loadGalleryDetail("https://hitomi.la/doujinshi/test-1001.html")
        assertEquals(1, detail.related.size)
        assertEquals("1002", detail.related[0].id)
    }

    // -------------------------------------------------------------------------
    // 4. WNACG
    // -------------------------------------------------------------------------

    @Test
    fun `wnacg parses listing date, totalPages, detail language, related, home sections, and cdn reload`() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = WnacgSitePlugin(http)
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.RELATED))

        val feedHtml = """
            <html><body>
              <div class="gallary_item">
                <div class="pic_box"><img src="//t2.wnimg1.ru/data/t/00/555.jpg" /></div>
                <div class="info">
                  <div class="title"><a href="/photos-index-aid-555.html">Demo Wnacg</a></div>
                  <div class="info_col">16張圖片，創建於2026-04-02</div>
                </div>
              </div>
              <div class="paginator"><span class="thispage">1</span><a href="/albums-index-page-2.html">2</a><a href="/albums-index-page-8.html">8</a></div>
            </body></html>
        """.trimIndent()
        val detailHtml = """
            <html><body>
              <h2>Demo Wnacg</h2>
              <div class="uwthumb"><img src="//t2.wnimg1.ru/data/t/00/555.jpg" /></div>
              <div class="uwconn">
                <label>分類：同人誌 / 漢化</label>
                <label>頁數：1P</label>
                <p>上傳時間：2026-04-02</p>
              </div>
              <div class="gallary_item">
                <div class="pic_box"><img src="//t2.wnimg1.ru/data/t/00/556.jpg" /></div>
                <div class="info"><div class="title"><a href="/photos-index-aid-556.html">Related Wnacg</a></div></div>
              </div>
            </body></html>
        """.trimIndent()
        val galleryJs = """
            document.writeln("var imglist = [{ url: \"//img2.wnimg1.ru/data/555/001.jpg\", caption: \"1\"}];");
        """.trimIndent()

        http.onMatch({ it.url.contains("/albums-index-page-") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, feedHtml)
        }
        http.onUrlText("https://www.wnacg.com/photos-index-aid-555.html", detailHtml)
        http.onUrlText("https://www.wnacg.com/photos-gallery-aid-555.html", galleryJs)

        val home = plugin.feedSource.loadHome()
        assertEquals(8, home.primaryFeedPage?.totalPages)
        assertEquals("2026-04-02", home.primaryFeedPage?.items?.firstOrNull()?.dateLabel)
        assertTrue(home.sections.size >= 2)

        val detail = plugin.gallerySource.loadGalleryDetail("https://www.wnacg.com/photos-index-aid-555.html")
        assertEquals("chinese", detail.item.language)
        assertEquals("2026-04-02", detail.item.dateLabel)
        assertEquals(1, detail.related.size)
        assertEquals("556", detail.related[0].id)

        val reloadUrl = plugin.gallerySource.reloadUrlOnError(
            SiteException.Network("cdn fail", siteId = SiteId.WNACG),
            detail.pages[0],
        )
        assertNotNull(reloadUrl)
        val rotated = plugin.gallerySource.resolvePageImage(reloadUrl!!, forceReload = true)
        assertTrue(rotated.imageUrl != detail.pages[0].imageUrl)
        assertTrue(rotated.imageUrl.endsWith("/data/555/001.jpg"))
    }

    // -------------------------------------------------------------------------
    // 5. JMComic
    // -------------------------------------------------------------------------

    @Test
    fun `jmcomic supports seriesSource, tag and author scopes, characters, related, comments, and cdn reload`() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = JmcomicSitePlugin(http)

        assertTrue(plugin.descriptor.hasCapability(SiteCapability.CHARACTERS))
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.RELATED))
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.COMMENTS))
        assertTrue(SearchScope.TAG in plugin.searchSource.supportedScopes)
        assertTrue(SearchScope.AUTHOR in plugin.searchSource.supportedScopes)
        assertNotNull(plugin.seriesSource)

        val listHtml = """
            <html><body>
              <div class="list-col">
                <div class="thumb-overlay-albums">
                  <a href="/album/420001/demo">
                    <img data-original="https://cdn-msp.18comic.ink/media/albums/420001_3x4.jpg" />
                  </a>
                </div>
                <span class="video-title">JM Popular Book</span>
              </div>
            </body></html>
        """.trimIndent()
        val albumHtml = """
            <html><body>
              <h1 id="book-name">JM Multi-Chapter Album</h1>
              <img itemprop="image" data-original="https://cdn-msp.18comic.ink/media/albums/420001.jpg" />
              <span data-type="author"><a href="/search/photos?main_tag=2&search_query=AuthorA">AuthorA</a></span>
              <span data-type="tags"><a href="/search/photos?main_tag=3&search_query=FullColor">FullColor</a></span>
              <span data-type="actor"><a href="/search/photos?main_tag=0&search_query=HeroineX">HeroineX</a></span>
              <span id="albim_likes_420001">980</span>
              <span itemprop="interactionCount">12.5K</span>
              <span itemprop="datePublished" content="2026-03-10">2026-03-10</span>
              <a class="reading" href="/photo/420001">開始閱讀</a>
              <div id="episode-block">
                <ul class="episode">
                  <li><a href="/photo/420001">第1話</a></li>
                  <li><a href="/photo/420002">第2話</a></li>
                </ul>
              </div>
              <div id="related-block">
                <div class="list-col">
                  <div class="thumb-overlay-albums">
                    <a href="/album/420099/rel">
                      <img data-original="https://cdn-msp.18comic.ink/media/albums/420099_3x4.jpg" />
                    </a>
                  </div>
                  <span class="video-title">JM Related</span>
                </div>
              </div>
              <div id="comment-block">
                <div class="timeline-item" data-cid="c-1">
                  <div class="timeline-username">JmUser1</div>
                  <div class="timeline-date">2026-03-11</div>
                  <div class="timeline-content">Nice chapter!</div>
                </div>
              </div>
            </body></html>
        """.trimIndent()
        val photoHtml = """
            <html><body>
              <h1 class="pull-left">JM Multi-Chapter Album 第1話</h1>
              <script>
                var scramble_id = 220980;
                var aid = 420001;
                var speed = '0';
              </script>
              <div class="scramble-page" id="00001.webp">
                <img id="album_photo_0" data-page="0" data-original="https://cdn-msp.18comic.ink/media/photos/420001/00001.webp" />
              </div>
            </body></html>
        """.trimIndent()

        http.onMatch({ it.url.contains("/albums") || it.url.contains("/search/photos") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, listHtml)
        }
        http.onMatch({ it.url.contains("/album/420001") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, albumHtml)
        }
        http.onMatch({ it.url.contains("/photo/420001") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, photoHtml)
        }

        val home = plugin.feedSource.loadHome()
        assertTrue(home.heroItems.isNotEmpty())

        plugin.searchSource.search(FeedRequest(siteId = SiteId.JMCOMIC, query = "FullColor", scope = SearchScope.TAG))
        assertTrue(http.recordedRequests.any { it.url.contains("main_tag=3") })

        plugin.searchSource.search(FeedRequest(siteId = SiteId.JMCOMIC, query = "AuthorA", scope = SearchScope.AUTHOR))
        assertTrue(http.recordedRequests.any { it.url.contains("main_tag=2") })

        val detail = plugin.gallerySource.loadGalleryDetail("https://18comic.vip/album/420001")
        assertEquals("420001", detail.item.extra["comicId"])
        assertEquals(980L, detail.item.likes)
        assertEquals(12500L, detail.item.views)
        assertEquals("2026-03-10", detail.item.dateLabel)
        assertEquals(listOf("HeroineX"), detail.characters.map { it.label })
        assertEquals(1, detail.related.size)
        assertEquals("420099", detail.related[0].id)
        assertEquals(1, detail.comments.size)
        assertEquals("JmUser1", detail.comments[0].author)

        val chapters = plugin.seriesSource.loadChapters("420001")
        assertEquals(2, chapters.size)
        assertEquals("chapter-420002", chapters[1].id)

        val reloadUrl = plugin.gallerySource.reloadUrlOnError(
            SiteException.Network("cdn fail", siteId = SiteId.JMCOMIC),
            detail.pages[0],
        )
        assertNotNull(reloadUrl)
        val rotated = plugin.gallerySource.resolvePageImage(reloadUrl!!, forceReload = true)
        assertTrue(rotated.imageUrl != detail.pages[0].imageUrl)
        assertTrue(rotated.imageUrl.endsWith("/media/photos/420001/00001.webp"))
    }

    // -------------------------------------------------------------------------
    // 6. CopyManga & Relamanhua
    // -------------------------------------------------------------------------

    @Test
    fun `mangacopy and relamanhua support tag search, comments, chapter date, and relamanhua seriesSource`() = runTest {
        val http = FakeHttpClientAdapter()
        val copy = MangacopySitePlugin(http)
        val rela = RelamanhuaSitePlugin(http)

        assertTrue(copy.descriptor.hasCapability(SiteCapability.COMMENTS))
        assertTrue(rela.descriptor.hasCapability(SiteCapability.COMMENTS))
        assertNotNull(rela.seriesSource)
        assertTrue(SearchScope.TAG in copy.searchSource.supportedScopes)
        assertTrue(SearchScope.TAG in rela.searchSource.supportedScopes)
        assertEquals(listOf(FeedSort.POPULAR, FeedSort.NEWEST), copy.searchSource.supportedSearchSorts(SearchScope.TAG))
        assertEquals(listOf(FeedSort.POPULAR, FeedSort.NEWEST), rela.searchSource.supportedSearchSorts(SearchScope.TAG))

        val listJson = """
            {
              "code": 200,
              "results": {
                "total": 1,
                "list": [
                  {"name": "Demo Copy", "path_word": "demo-copy", "cover": "https://img.example/c.jpg", "author": [{"name": "Auth", "path_word": "auth"}]}
                ]
              }
            }
        """.trimIndent()
        val discoverJson = """
            {
              "code": 200,
              "results": {
                "banners": [{"comic": {"name": "Banner Comic", "path_word": "banner-1", "cover": "https://img.example/b.jpg"}}],
                "recs": {"list": [{"name": "Rec Comic", "path_word": "rec-1", "cover": "https://img.example/r.jpg"}]},
                "rankDayComics": {"list": [{"name": "Rank Comic", "path_word": "rank-1", "cover": "https://img.example/k.jpg"}]},
                "finishComics": {"list": [{"name": "Fin Comic", "path_word": "fin-1", "cover": "https://img.example/f.jpg"}]}
              }
            }
        """.trimIndent()
        val detailJson = """
            {
              "code": 200,
              "results": {
                "comic": {
                  "uuid": "uuid-123",
                  "name": "Demo Copy",
                  "path_word": "demo-copy",
                  "cover": "https://img.example/c.jpg",
                  "brief": "Great story",
                  "datetime_updated": "2026-04-01",
                  "popular": 555,
                  "region": {"display": "日漫"},
                  "status": {"display": "连载中"},
                  "author": [{"name": "Auth", "path_word": "auth"}],
                  "theme": [{"name": "校园", "path_word": "xiaoyuan"}]
                },
                "groups": {"default": {"path_word": "default", "name": "默认"}}
              }
            }
        """.trimIndent()
        val chaptersJson = """
            {
              "code": 200,
              "results": {
                "total": 2,
                "list": [
                  {"uuid": "ch-1", "name": "第1话", "ordered": 1, "datetime_created": "2026-03-01"},
                  {"uuid": "ch-2", "name": "第2话", "ordered": 2, "datetime_created": "2026-04-01"}
                ]
              }
            }
        """.trimIndent()
        val commentsJson = """
            {
              "code": 200,
              "results": {
                "list": [
                  {"id": 88, "user_name": "ReaderOne", "comment": "Very good!", "create_at": "2026-04-02", "count": 5}
                ]
              }
            }
        """.trimIndent()

        http.onMatch({ it.url.contains("/api/v3/h5/discoverIndex/freeComic") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, discoverJson)
        }
        http.onMatch({ it.url.contains("/api/v3/comics") && !it.url.contains("/chapter") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, listJson)
        }
        http.onMatch({ it.url.contains("/api/v3/ranks") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, listJson)
        }
        http.onMatch({ it.url.contains("/api/v3/comic2/demo-copy") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, detailJson)
        }
        http.onMatch({ it.url.contains("/api/v3/comic/demo-copy/group/") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, chaptersJson)
        }
        http.onMatch({ it.url.contains("/api/v3/comic/demo-copy/chapter/") }) {
            FakeHttpClientAdapter.htmlResponse(
                it.url,
                """{"code":200,"results":{"chapter":{"uuid":"ch-1","name":"第1话","contents":[{"url":"https://img.example/1.webp"}]}}}""",
            )
        }
        http.onMatch({ it.url.contains("/api/v3/comments") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, commentsJson)
        }

        val tagFeed = rela.searchSource.search(
            FeedRequest(siteId = SiteId.RELAMANHUA, query = "校园", scope = SearchScope.TAG, sort = FeedSort.POPULAR),
        )
        assertEquals(1, tagFeed.items.size)
        assertTrue(http.recordedRequests.any { it.url.contains("theme=xiaoyuan") && it.url.contains("ordering=-popular") })

        val relaHome = rela.feedSource.loadHome()
        assertTrue(relaHome.heroItems.isNotEmpty())
        assertTrue(relaHome.sections.any { it.id == "rank_day" })
        assertTrue(relaHome.sections.any { it.id == "finish" })

        val chapters = rela.seriesSource.loadChapters("demo-copy")
        assertEquals(2, chapters.size)
        assertEquals("2026-04-01", chapters[1].dateLabel)

        val detail = rela.gallerySource.loadGalleryDetail("https://www.relamanhua.com/comic/demo-copy")
        assertEquals(1, detail.comments.size)
        assertEquals("ReaderOne", detail.comments[0].author)
        assertEquals("连载中", detail.item.extra["status"])
    }

    // -------------------------------------------------------------------------
    // 7. Baozimh
    // -------------------------------------------------------------------------

    @Test
    fun `baozimh supports seriesSource, related cards, status, category filter, and search link`() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = BaozimhSitePlugin(http)

        assertNotNull(plugin.seriesSource)
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.RELATED))

        val searchLink = plugin.linkResolver.resolve("https://www.baozimh.com/search?q=naruto")
        assertTrue(searchLink is ResolvedLink.Feed)
        assertEquals("naruto", (searchLink as ResolvedLink.Feed).request.query)

        val detailHtml = """
            <html><body>
              <h1 class="comics-detail__title">包子测试漫画</h1>
              <h2 class="comics-detail__author">测试作者</h2>
              <div class="tag-list"><span class="tag">连载中</span><span class="tag">热血</span></div>
              <div class="comics-detail__info"><em>更新：2026-04-05</em></div>
              <p class="comics-detail__desc">精彩剧情</p>
              <div id="chapter-items">
                <div class="comics-chapters"><a href="/user/page_direct?comic_id=demo-baozi&section_slot=0&chapter_slot=0"><span>第1话</span></a></div>
                <div class="comics-chapters"><a href="/user/page_direct?comic_id=demo-baozi&section_slot=0&chapter_slot=1"><span>第2话</span></a></div>
              </div>
              <div class="comics-card">
                <a class="comics-card__poster" href="/comic/related-baozi" title="相关包子">
                  <amp-img src="https://static-tw.baozimh.com/cover/rel.jpg"></amp-img>
                </a>
                <div class="comics-card__title">相关包子</div>
              </div>
            </body></html>
        """.trimIndent()
        val chapterHtml = """
            <html><body>
              <ul class="comic-contain"><li><amp-img class="comic-contain__item" src="https://s1.baozicdn.com/scomic/demo/0/1.jpg"></amp-img></li></ul>
            </body></html>
        """.trimIndent()
        val apiClassifyJson = """
            {"items":[{"comic_id":"cat-1","name":"恋爱漫","author":"A","topic_img":"t.jpg"}]}
        """.trimIndent()

        http.onMatch({ it.url.contains("/comic/demo-baozi") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, detailHtml)
        }
        http.onMatch({ it.url.contains("/comic/chapter/demo-baozi/") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, chapterHtml)
        }
        http.onMatch({ it.url.contains("/api/bzmhq/amp_comic_list") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, apiClassifyJson)
        }

        val catFeed = plugin.feedSource.loadFeed(
            FeedRequest(siteId = SiteId.BAOZIMH, advancedFilters = AdvancedSearchFilters(category = "恋爱")),
        )
        assertEquals(1, catFeed.items.size)
        assertTrue(http.recordedRequests.any { it.url.contains("type=lianai") })

        val detail = plugin.gallerySource.loadGalleryDetail("https://www.baozimh.com/comic/demo-baozi")
        assertEquals("连载中", detail.item.extra["status"])
        assertEquals("2026-04-05", detail.item.dateLabel)
        assertEquals(1, detail.related.size)
        assertEquals("related-baozi", detail.related[0].id)

        val chapters = plugin.seriesSource.loadChapters("demo-baozi")
        assertEquals(2, chapters.size)
        assertTrue(chapters[1].id.contains("0_1"))
    }

    // -------------------------------------------------------------------------
    // 8. Guazimanhua
    // -------------------------------------------------------------------------

    @Test
    fun `guazimanhua supports seriesSource, rich home, json-ld detail metadata, related, category link, and dom image fallback`() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = GuazimanhuaSitePlugin(http)

        assertNotNull(plugin.seriesSource)
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.RELATED))
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.TAGS))
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.AUTHORS))
        assertEquals(
            listOf(FeedSort.NEWEST, FeedSort.POPULAR, FeedSort.TRENDING, FeedSort.RATING),
            plugin.searchSource.supportedSearchSorts(SearchScope.ALL),
        )

        val catResolved = plugin.linkResolver.resolve("https://www.guazimanhua.com/category.php?cid=3&sort=hits&page=2")
        assertTrue(catResolved is ResolvedLink.Feed)
        assertEquals("cid_3", (catResolved as ResolvedLink.Feed).request.section)
        assertEquals(FeedSort.POPULAR, catResolved.request.sort)
        assertEquals(2, catResolved.request.page)

        val feedHtml = """
            <html><body>
              <a href="/comic.php?id=88"><img src="https://img.guazicdn.com/88.jpg" alt="Guazi Demo" /><span>Guazi Demo</span></a>
            </body></html>
        """.trimIndent()
        val detailHtml = """
            <html><head>
              <script type="application/ld+json">
                {"@type":"ComicStory","name":"Guazi Demo","author":{"name":"GuaziAuthor"},"genre":["热血","奇幻"],"description":"JSON-LD 简介","dateModified":"2026-04-06"}
              </script>
            </head><body>
              <span class="status">状态：连载中</span>
              <a href="/chapter.php?id=8801">第1话</a>
              <a href="/chapter.php?id=8802">第2话</a>
              <div class="recommend">
                <a href="/comic.php?id=99"><img src="https://img.guazicdn.com/99.jpg" /><span>Guazi Related</span></a>
              </div>
            </body></html>
        """.trimIndent()
        val chapterHtmlDomOnly = """
            <html><body>
              <div class="reader-images"><img data-src="https://img.guazicdn.com/alt/8801/01.jpg" /></div>
            </body></html>
        """.trimIndent()

        http.onMatch({ it.url.contains("/category.php") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, feedHtml)
        }
        http.onUrlText("https://www.guazimanhua.com/comic.php?id=88", detailHtml)
        http.onUrlText("https://www.guazimanhua.com/chapter.php?id=8801", chapterHtmlDomOnly)

        val home = plugin.feedSource.loadHome()
        assertTrue(home.heroItems.isNotEmpty())
        assertTrue(home.sections.any { it.id == "popular" })

        val detail = plugin.gallerySource.loadGalleryDetail("https://www.guazimanhua.com/comic.php?id=88")
        assertEquals("88", detail.item.extra["comicId"])
        assertEquals("GuaziAuthor", detail.authors.firstOrNull()?.name)
        assertTrue(detail.tags.any { it.label == "热血" })
        assertEquals("2026-04-06", detail.item.dateLabel)
        assertEquals(1, detail.related.size)
        assertEquals("99", detail.related[0].id)
        assertEquals(1, detail.pages.size)
        assertEquals("https://img.guazicdn.com/alt/8801/01.jpg", detail.pages[0].imageUrl)

        val chapters = plugin.seriesSource.loadChapters("88")
        assertEquals(2, chapters.size)
        assertEquals("8802", chapters[1].extra["chapterId"])
    }

    // -------------------------------------------------------------------------
    // 9. Hipmh
    // -------------------------------------------------------------------------

    @Test
    fun `hipmh supports seriesSource, listing tags and metadata, detail related, and tag or author links`() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = HipmhSitePlugin(http)

        assertNotNull(plugin.seriesSource)
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.LISTING_TAGS))
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.RELATED))

        val tagLink = plugin.linkResolver.resolve("https://m.hipmh.com/tag/romance")
        assertTrue(tagLink is ResolvedLink.Feed)
        assertEquals("romance", (tagLink as ResolvedLink.Feed).request.query)
        assertEquals(SearchScope.ALL, tagLink.request.scope)

        val authorLink = plugin.linkResolver.resolve("https://m.hipmh.com/author/ArtistHip")
        assertTrue(authorLink is ResolvedLink.Feed)
        assertEquals("ArtistHip", (authorLink as ResolvedLink.Feed).request.query)

        val listJson = """
            {
              "code": 200,
              "data": {
                "items": [
                  {"mid": "m-301", "title": "Hip Demo", "vertical_image_url": "/img/301.jpg", "author": "ArtistHip", "views": 2345, "updated_at": "2026-04-03", "tags": ["韩漫", "完结"]}
                ],
                "page": 1,
                "total_pages": 2
              }
            }
        """.trimIndent()
        val chaptersJson = """
            {
              "code": 200,
              "data": {
                "items": [
                  {"hid": "bTo3MjQ0LWM6MTM3MjE-NzI0NDoxLjAw", "title": "第1话"},
                  {"hid": "bTo3MjQ0LWM6MjQwNzM-NzI0NDoyNTYuMDA", "title": "第2话"}
                ],
                "page": 1,
                "total": 2,
                "total_pages": 1
              }
            }
        """.trimIndent()
        val chapterImagesJson = """
            {"code":200,"data":{"chapter_id":1001,"images":["https://hip-tx-1.s3imgs.top/kk/1001/1.jpg"]}}
        """.trimIndent()
        val detailHtml = """
            <html><body>
              <h1>Hip Demo</h1>
              <div class="related">
                <a href="/works/m-302" title="Hip Related"><img src="/img/302.jpg" /><span>Hip Related</span></a>
              </div>
            </body></html>
        """.trimIndent()

        http.onMatch({ it.url.startsWith("https://hipapi1.s3file.top/v1/mangas") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, listJson)
        }
        http.onMatch({ it.url.startsWith("https://hipapi1.s3file.top/v1/manga/chapters") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, chaptersJson)
        }
        http.onMatch({ it.url.startsWith("https://hipapi1.s3file.top/v2/chapter") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, chapterImagesJson)
        }
        http.onUrlText("https://m.hipmh.com/works/m-301", detailHtml)

        val feed = plugin.feedSource.loadFeed(FeedRequest(siteId = SiteId.HIPMH, category = "completed"))
        assertEquals(1, feed.items.size)
        assertEquals("ArtistHip", feed.items[0].author?.name)
        assertEquals(2345L, feed.items[0].views)
        assertEquals("2026-04-03", feed.items[0].dateLabel)
        assertEquals(2, feed.items[0].tags.size)

        val detail = plugin.gallerySource.loadGalleryDetail("https://m.hipmh.com/works/m-301")
        assertEquals(1, detail.related.size)
        assertEquals("m-302", detail.related[0].id)

        val chapters = plugin.seriesSource.loadChapters("m-301")
        assertEquals(2, chapters.size)
        assertEquals("bTo3MjQ0LWM6MjQwNzM-NzI0NDoyNTYuMDA", chapters[1].extra["chapterHid"])
    }

    // -------------------------------------------------------------------------
    // 10. Manwa2
    // -------------------------------------------------------------------------

    @Test
    fun `manwa2 supports seriesSource, tag search via api cate, string or int status, dateLabel, and related`() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = Manwa2SitePlugin(http)

        assertNotNull(plugin.seriesSource)
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.RELATED))
        assertTrue(SearchScope.TAG in plugin.searchSource.supportedScopes)
        assertEquals(listOf(FeedSort.NEWEST, FeedSort.POPULAR), plugin.searchSource.supportedSearchSorts(SearchScope.TAG))

        val cateJson = """
            {"code":200,"data":{"list":[{"id":701,"title":"漫蛙测试","cover":"https://img.manwa.test/701.jpg","author":"蛙作者"}],"total":1,"page":1,"total_page":1}}
        """.trimIndent()
        val detailJson = """
            {
              "code": 200,
              "data": {
                "id": 701,
                "title": "漫蛙测试",
                "alias": "Manwa Alias",
                "cover": "https://img.manwa.test/701.jpg",
                "author": "蛙作者",
                "status": "已完结",
                "updateTime": "2026-04-04",
                "tags": "校园,纯爱",
                "description": "漫蛙简介",
                "recommends": [
                  {"id": 702, "title": "漫蛙相关", "cover": "https://img.manwa.test/702.jpg"}
                ]
              }
            }
        """.trimIndent()
        val chaptersJson = """
            {
              "code": 200,
              "data": [
                {"id": 7011, "name": "第1话", "sort": 1},
                {"id": 7012, "name": "第2话", "sort": 2}
              ]
            }
        """.trimIndent()
        val chapterImagesJson = """
            {"code":200,"data":{"images":[{"url":"https://img.manwa.test/701/1.jpg"}],"pagination":{"totalPages":1}}}
        """.trimIndent()

        http.onMatch({ it.url.contains("/api/cate") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, cateJson)
        }
        http.onMatch({ it.url.contains("/api/comic/701") && !it.url.contains("/chapters") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, detailJson)
        }
        http.onMatch({ it.url.contains("/api/comic/701/chapters") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, chaptersJson)
        }
        http.onMatch({ it.url.contains("/api/comic/image/7011") }) {
            FakeHttpClientAdapter.htmlResponse(it.url, chapterImagesJson)
        }

        val tagFeed = plugin.searchSource.search(
            FeedRequest(siteId = SiteId.MANWA2, query = "纯爱", scope = SearchScope.TAG, sort = FeedSort.POPULAR),
        )
        assertEquals(1, tagFeed.items.size)
        val cateReq = http.recordedRequests.last { it.url.contains("/api/cate") }
        val bodyStr = cateReq.body?.toString(Charsets.UTF_8).orEmpty()
        assertTrue("Expected tag field in /api/cate payload, got: $bodyStr", bodyStr.contains("\"tag\":\"纯爱\""))

        val detail = plugin.gallerySource.loadGalleryDetail("https://manwa2.cc/comic/701")
        assertEquals("已完结", detail.item.extra["status"])
        assertEquals("2026-04-04", detail.item.dateLabel)
        assertTrue(detail.categories.any { it.label == "已完结" })
        assertEquals(1, detail.related.size)
        assertEquals("702", detail.related[0].id)

        val chapters = plugin.seriesSource.loadChapters("701")
        assertEquals(2, chapters.size)
        assertEquals("7012", chapters[1].extra["chapterId"])
    }

    // -------------------------------------------------------------------------
    // 11. Production File Size Redline Guard
    // -------------------------------------------------------------------------

    @Test
    fun `all production comic plugin files stay under 1000 lines`() {
        val mainDir = listOf(
            File("src/main/kotlin/com/raven/app/sites/comic"),
            File("sites/comic/src/main/kotlin/com/raven/app/sites/comic"),
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate sites/comic/src/main/kotlin/com/raven/app/sites/comic")

        val ktFiles = mainDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("Expected comic production Kotlin files", ktFiles.size >= 12)
        for (file in ktFiles) {
            val lineCount = file.readLines().size
            assertTrue("File ${file.name} exceeds 1000 lines ($lineCount)", lineCount < 1000)
        }
    }
}
