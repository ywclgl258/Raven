package com.raven.app.sites.comic

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class EhSitesPluginTest {

    private fun sampleFeedHtml(
        host: String,
        nextUrl: String? = "https://$host/?next=2001000&f_cats=1021",
        rows: List<Triple<String, String, String>> = listOf(
            Triple("2001001/abcdef1234", "[Artist] Chinese Sample", "chinese"),
            Triple("2001002/1234abcdef", "[Artist] Japanese Sample", "japanese"),
        ),
    ): String = buildString {
        append("<html><body><table class=\"itg\">")
        for ((path, title, lang) in rows) {
            append(
                """
                <tr>
                  <td class="gl1c"><div class="cn">Doujinshi</div></td>
                  <td class="gl2c"><div class="glthumb"><img data-src="https://ehgt.org/t/$path.jpg" width="250" height="350" /></div></td>
                  <td class="gl3c glname">
                    <a href="https://$host/g/$path/"><div class="glink">$title</div></a>
                    <div title="language:$lang">$lang</div>
                  </td>
                  <td class="gl4c"><div>32 pages</div></td>
                </tr>
                """.trimIndent(),
            )
        }
        append("</table>")
        if (nextUrl != null) {
            append("""<a id="unext" href="$nextUrl">Next &gt;</a>""")
        }
        append("</body></html>")
    }

    private fun sampleDetailHtml(host: String, gid: String = "2001001", token: String = "abcdef1234"): String = """
        <html><body>
          <h1 id="gn">[Artist] Sample Gallery Title</h1>
          <h1 id="gj">[作者] サンプル画廊</h1>
          <div id="gd1"><div style="width:250px;height:354px;background:transparent url(https://ehgt.org/cover/$gid.jpg) 0 0 no-repeat"></div></div>
          <a href="/archiver.php?gid=$gid&amp;token=$token">Archive Download</a>
          <div id="gdc"><div class="cs">Doujinshi</div></div>
          <div id="gdn"><a href="https://$host/uploader/TestUploader">TestUploader</a></div>
          <div id="rating_label">Average: 4.85</div>
          <table id="gdd">
            <tr><td>Posted:</td><td>2026-01-15 10:00</td></tr>
            <tr><td>Language:</td><td>Chinese</td></tr>
            <tr><td>File Size:</td><td>42.5 MB</td></tr>
            <tr><td>Length:</td><td>4 pages</td></tr>
          </table>
          <div id="taglist">
            <a href="https://$host/tag/female:big+breasts">big breasts</a>
            <a href="https://$host/tag/artist:demo+artist">demo artist</a>
            <a href="https://$host/tag/character:alice">alice</a>
          </div>
          <div id="gdt">
            <a href="https://$host/s/aaaa1111/$gid-1"><img src="https://ehgt.org/th/1.jpg" /></a>
            <a href="https://$host/s/bbbb2222/$gid-2"><img src="https://ehgt.org/th/2.jpg" /></a>
          </div>
        </body></html>
    """.trimIndent()

    private fun sampleDetailPage2Html(host: String, gid: String = "2001001"): String = """
        <html><body>
          <div id="gdt">
            <a href="https://$host/s/cccc3333/$gid-3"><img src="https://ehgt.org/th/3.jpg" /></a>
            <a href="https://$host/s/dddd4444/$gid-4"><img src="https://ehgt.org/th/4.jpg" /></a>
          </div>
        </body></html>
    """.trimIndent()

    private fun sampleImagePageHtml(
        host: String,
        imgSrc: String = "https://hath.network/h/sample-display.jpg",
        nlToken: String = "12345-67890",
        originalUrl: String? = "https://$host/fullimg.php?gid=2001001&page=3&key=xyz",
    ): String = """
        <html><body>
          <img id="img" src="$imgSrc" />
          <a id="loadfail" onclick="return nl('$nlToken')">Click here if the image fails loading</a>
          ${originalUrl?.let { """<a href="$it">Download original 2000 x 2800 4.2 MB source</a> (Load original 2000 x 2800, size: 4.2 MB)""" }.orEmpty()}
        </body></html>
    """.trimIndent()

    @Test
    fun `descriptors and auth mode match EH and EX protocol invariants`() {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val eh = EhentaiSitePlugin(http, store)
        val ex = ExhentaiSitePlugin(http, store)

        assertEquals(SiteId.EHENTAI, eh.id)
        assertEquals(SiteId.EXHENTAI, ex.id)
        assertTrue(eh.descriptor.hasCapability(SiteCapability.ORIGINAL_IMAGES))
        assertTrue(eh.descriptor.hasCapability(SiteCapability.COOKIE_IMPORT))
        assertFalse(eh.authProvider.requiresAuthGate)
        assertTrue(ex.authProvider.requiresAuthGate)
        assertEquals(SiteNetworkProfile.DEFAULT_MOBILE_UA, eh.descriptor.networkProfile.userAgent)
        assertEquals(SiteNetworkProfile.DEFAULT_MOBILE_UA, ex.descriptor.networkProfile.userAgent)
        assertTrue(ex.descriptor.networkProfile.requiresAuthGate)
        assertTrue(ex.descriptor.networkProfile.disableFeedSnapshot)
        assertTrue(eh.gallerySource.rejectCrossHostImageRedirect)
        assertTrue(ex.gallerySource.rejectCrossHostImageRedirect)

        val exMode = ex.authProvider.mode as AuthMode.WebViewCookie
        assertEquals("https://forums.e-hentai.org/index.php?act=Login", exMode.loginUrl)
        assertEquals("https://exhentai.org/", exMode.targetUrl)
        assertEquals(setOf("ipb_member_id", "ipb_pass_hash"), exMode.requiredCookies)
        assertEquals(setOf("igneous", "sk"), exMode.optionalCookies)
        assertTrue("forums.e-hentai.org" in exMode.allowedHosts)
        assertTrue("exhentai.org" in exMode.allowedHosts)
        assertFalse("evil.example.com" in exMode.allowedHosts)

        assertEquals(mapOf("nw" to "1"), eh.authProvider.defaultCookies("e-hentai.org"))
        assertEquals(mapOf("nw" to "1"), eh.authProvider.defaultCookies("www.e-hentai.org"))
        assertEquals(emptyMap<String, String>(), eh.authProvider.defaultCookies("ehgt.org"))
        assertEquals(mapOf("nw" to "1"), ex.authProvider.defaultCookies("exhentai.org"))
        assertEquals(emptyMap<String, String>(), ex.authProvider.defaultCookies("hath.network"))
    }

    @Test
    fun `exhentai auth gate blocks unauthenticated access and verifies cookies before persisting`() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val ex = ExhentaiSitePlugin(http, store)
        val eh = EhentaiSitePlugin(http, store)

        // Unauthenticated ExHentai feed must immediately throw AuthRequired without hitting network
        try {
            ex.feedSource.loadFeed(FeedRequest(SiteId.EXHENTAI))
            fail("Expected SiteException.AuthRequired")
        } catch (_: SiteException.AuthRequired) {
            assertEquals(0, http.recordedRequests.size)
        }

        // Blank / Sad Panda response during importCookies must fail and NOT persist cookies
        http.onMatch({ req -> req.url.startsWith("https://exhentai.org/") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, "")
        }
        try {
            ex.authProvider.importCookies(
                mapOf(
                    "ipb_member_id" to "123456",
                    "ipb_pass_hash" to "0123456789abcdef0123456789abcdef",
                ),
            )
            fail("Expected SiteException.AuthRequired on blank ExHentai page")
        } catch (_: SiteException.AuthRequired) {
            assertTrue(store.getCookies(SiteId.EXHENTAI).isEmpty())
            assertFalse(ex.authProvider.currentAuthState().isAuthenticated)
        }

        // Valid ExHentai response verifies cookies, merges Set-Cookie igneous, persists, and unlocks feed
        http.onMatch({ req -> req.url.startsWith("https://exhentai.org/") }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                url = req.url,
                html = sampleFeedHtml("exhentai.org"),
                headers = mapOf("Set-Cookie" to listOf("igneous=abc987def654; path=/; domain=.exhentai.org")),
            )
        }
        val state = ex.authProvider.importCookies(
            mapOf(
                "ipb_member_id" to "123456",
                "ipb_pass_hash" to "0123456789abcdef0123456789abcdef",
                "sk" to "sktokenvalue1234",
            ),
        )
        assertTrue(state.isAuthenticated)
        assertEquals("UID 123456", state.username)
        val saved = store.getCookies(SiteId.EXHENTAI.accountId)
        assertEquals("123456", saved["ipb_member_id"])
        assertEquals("abc987def654", saved["igneous"])
        assertEquals("sktokenvalue1234", saved["sk"])
        // Verification request must include nw=1 in Cookie header and disallow cookie jar leakage
        val verifyReq = http.recordedRequests.last()
        assertFalse(verifyReq.allowCookies)
        assertTrue(verifyReq.headers["Cookie"]?.contains("nw=1") == true)

        // Now ExHentai feed succeeds
        val page = ex.feedSource.loadFeed(FeedRequest(SiteId.EXHENTAI))
        assertEquals(2, page.items.size)
        val feedRequest = http.recordedRequests.last()
        assertTrue(feedRequest.allowCookies)
        assertNull(ComicUrl.requireParse(feedRequest.url).queryParameter("f_sft"))

        // ExHentai and E-Hentai share one account, so logging out of either signs both out.
        store.saveCookies(SiteId.EHENTAI, mapOf("ipb_member_id" to "999", "ipb_pass_hash" to "fedcba9876543210fedcba9876543210"))
        assertTrue(eh.authProvider.currentAuthState().isAuthenticated)
        ex.authProvider.logout()
        assertFalse(ex.authProvider.currentAuthState().isAuthenticated)
        assertFalse(eh.authProvider.currentAuthState().isAuthenticated)
        assertTrue(store.getCookies(SiteId.EHENTAI.accountId).isEmpty())
    }

    @Test
    fun `ehentai routing computes f_cats XOR mask, language queries, popular filter, and unext cursor paging`() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val eh = EhentaiSitePlugin(http, store)

        http.onMatch({ true }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                url = req.url,
                html = sampleFeedHtml("e-hentai.org"),
            )
        }

        // Category Doujinshi (2) -> f_cats = 1023 xor 2 = 1021, CHINESE_AND_JAPANESE -> ~language:chinese$ ~language:japanese$
        val catPage = eh.feedSource.loadFeed(
            FeedRequest(
                siteId = SiteId.EHENTAI,
                category = "2",
                language = ComicLanguage.CHINESE_AND_JAPANESE,
                advancedFilters = AdvancedSearchFilters(
                    includeTags = listOf("sole_female"),
                    excludeTags = listOf("guro"),
                    minPages = 20,
                    maxPages = 100,
                    minRating = 4,
                ),
            ),
        )
        val firstUrl = ComicUrl.requireParse(http.recordedRequests.last().url)
        assertEquals("1021", firstUrl.queryParameter("f_cats"))
        assertEquals("dm_l", firstUrl.queryParameter("inline_set"))
        assertEquals("on", firstUrl.queryParameter("f_sfl"))
        assertEquals("20", firstUrl.queryParameter("f_spf"))
        assertEquals("100", firstUrl.queryParameter("f_spt"))
        assertEquals("on", firstUrl.queryParameter("f_sr"))
        assertEquals("4", firstUrl.queryParameter("f_srdd"))
        assertEquals("1", firstUrl.queryParameter("advsearch"))
        val searchQuery = firstUrl.queryParameter("f_search").orEmpty()
        assertTrue(searchQuery.contains("~language:chinese$"))
        assertTrue(searchQuery.contains("~language:japanese$"))
        assertTrue(searchQuery.contains("sole_female"))
        assertFalse(searchQuery.contains("-guro"))
        assertTrue(catPage.hasMore)
        assertEquals("https://e-hentai.org/?next=2001000&f_cats=1021", catPage.nextCursor)

        // Follow #unext cursor without duplicating f_search tokens
        val cursorWithSearch = "https://e-hentai.org/?next=2001000&f_search=language%3Achinese%24"
        eh.feedSource.loadFeed(
            FeedRequest(
                siteId = SiteId.EHENTAI,
                language = ComicLanguage.CHINESE,
                page = 2,
                cursor = cursorWithSearch,
            ),
        )
        val cursorReqUrl = ComicUrl.requireParse(http.recordedRequests.last().url)
        assertEquals("2001000", cursorReqUrl.queryParameter("next"))
        assertEquals("language:chinese$", cursorReqUrl.queryParameter("f_search"))

        // Popular page applies client-side language filter
        val popPage = eh.feedSource.loadFeed(
            FeedRequest(
                siteId = SiteId.EHENTAI,
                section = "popular",
                sort = FeedSort.POPULAR,
                language = ComicLanguage.CHINESE,
            ),
        )
        assertEquals(1, popPage.items.size)
        assertEquals("2001001", popPage.items.single().id)
        assertEquals("chinese", popPage.items.single().language)

        // Reject cross-host cursor URLs
        try {
            eh.feedSource.loadFeed(FeedRequest(SiteId.EHENTAI, cursor = "https://evil.example.com/?next=1"))
            fail("Expected SiteException.ParseError")
        } catch (_: SiteException.ParseError) {
            // expected
        }
    }

    @Test
    fun `ehentai detail pagination, original image resolution, quota error, and nl reload work`() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val eh = EhentaiSitePlugin(http, store)

        val galleryUrl = "https://e-hentai.org/g/2001001/abcdef1234/"
        http.onUrlText(galleryUrl, sampleDetailHtml("e-hentai.org"))
        http.onUrlText("$galleryUrl?p=1", sampleDetailPage2Html("e-hentai.org"))
        http.onUrlText(
            "https://e-hentai.org/s/cccc3333/2001001-3",
            sampleImagePageHtml("e-hentai.org"),
        )
        http.onUrlText(
            "https://e-hentai.org/s/dddd4444/2001001-4",
            sampleImagePageHtml("e-hentai.org", imgSrc = "https://ehgt.org/img/509.gif"),
        )

        val detail = eh.gallerySource.loadGalleryDetail(galleryUrl)
        assertEquals("2001001", detail.item.id)
        assertEquals(4, detail.pageCount)
        assertEquals(2, detail.previewPageSize)
        assertEquals("42.5 MB", detail.fileSizeLabel)
        val galleryToken = galleryUrl.trimEnd('/').substringAfterLast('/')
        assertEquals("https://e-hentai.org/archiver.php?gid=2001001&token=$galleryToken", detail.archiveDownloadUrl)
        assertEquals("https://ehgt.org/cover/2001001.jpg", detail.item.coverUrl)
        assertTrue(detail.tags.any { it.slug == "female:big breasts" && it.namespace == "female" })
        assertEquals("2", detail.categories.single().slug)
        assertEquals("同人志", detail.categories.single().label)
        assertTrue(detail.authors.any { it.name == "TestUploader" && it.role == "uploader" })
        assertTrue(detail.authors.any { it.name == "demo artist" && it.role == "artist" })
        assertTrue(detail.characters.any { it.label == "alice" })

        // Page 3 triggers paginated ?p=1 fetch and resolves display image + original metadata + nl token
        val page3 = eh.gallerySource.loadGalleryPage(detail, pageIndex = 3)
        assertEquals(3, page3.index)
        assertEquals("https://hath.network/h/sample-display.jpg", page3.imageUrl)
        assertEquals("https://e-hentai.org/fullimg.php?gid=2001001&page=3&key=xyz", page3.originalImageUrl)
        assertEquals("12345-67890", page3.reloadToken)
        assertEquals("4.2 MB", page3.originalSizeLabel)

        // preferOriginal = true returns fullimg.php as imageUrl
        val page3Orig = eh.gallerySource.resolvePageImage(
            pageUrl = "https://e-hentai.org/s/cccc3333/2001001-3",
            preferOriginal = true,
        )
        assertEquals("https://e-hentai.org/fullimg.php?gid=2001001&page=3&key=xyz", page3Orig.imageUrl)

        // reloadUrlOnError returns ?nl= URL on Forbidden / TlsError / Network, null on QuotaExceeded
        assertEquals(
            "https://e-hentai.org/s/cccc3333/2001001-3?nl=12345-67890",
            eh.gallerySource.reloadUrlOnError(SiteException.Forbidden(isChallenge = false), page3),
        )
        assertEquals(
            "https://e-hentai.org/s/cccc3333/2001001-3?nl=12345-67890",
            eh.gallerySource.reloadUrlOnError(SiteException.TlsError("reset"), page3),
        )
        assertNull(eh.gallerySource.reloadUrlOnError(SiteException.QuotaExceeded(), page3))

        // 509.gif throws SiteException.QuotaExceeded
        try {
            eh.gallerySource.loadGalleryPage(detail, pageIndex = 4)
            fail("Expected SiteException.QuotaExceeded")
        } catch (_: SiteException.QuotaExceeded) {
            // expected
        }
    }

    @Test
    fun `shared image links open the matching gallery and requested page on both EH hosts`() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        store.saveCookies(SiteId.EHENTAI, mapOf("ipb_member_id" to "123456", "ipb_pass_hash" to "a".repeat(32)))
        for (plugin in listOf(EhentaiSitePlugin(http, store), ExhentaiSitePlugin(http, store))) {
            val host = plugin.descriptor.defaultHost
            val galleryUrl = "https://$host/g/2001001/abcdef1234/"
            val pageUrl = "https://$host/s/bbbb2222/2001001-2"
            val backLinks = """<a href="/g/2001002/abc/">Other</a><a href="/g/2001001/abcdef1234/?p=0">Gallery</a>"""
            http.onUrlText(pageUrl, sampleImagePageHtml(host).replace("</body>", "$backLinks</body>"))
            http.onUrlText(galleryUrl, sampleDetailHtml(host))

            val shared = plugin.linkResolver!!.resolve(pageUrl) as ResolvedLink.Gallery
            val source = requireNotNull(plugin.gallerySource)
            val detail = source.loadGalleryDetail(shared.canonicalUrl)
            assertEquals(galleryUrl, detail.item.url)
            assertEquals(2, source.loadGalleryPage(detail, requireNotNull(shared.pageIndex)).index)
        }
    }

    @Test
    fun `ehentai link resolver handles gallery, page, tag, uploader, and category links`() {
        val eh = EhentaiSitePlugin(FakeHttpClientAdapter(), InMemorySiteSessionStore())
        val resolver = eh.linkResolver

        val galleryLink = resolver.resolve("https://www.e-hentai.org/g/987654/abcdef0123/?p=2")
        assertEquals(
            ResolvedLink.Gallery(SiteId.EHENTAI, "987654", "https://e-hentai.org/g/987654/abcdef0123/"),
            galleryLink,
        )

        val pageLink = resolver.resolve("https://e-hentai.org/s/deadbeef01/987654-12")
        assertEquals(
            ResolvedLink.Gallery(SiteId.EHENTAI, "987654", "https://e-hentai.org/s/deadbeef01/987654-12", pageIndex = 12),
            pageLink,
        )

        val tagLink = resolver.resolve("https://e-hentai.org/tag/female:big+breasts") as ResolvedLink.Feed
        assertEquals(SearchScope.TAG, tagLink.request.scope)
        assertEquals("female:big breasts", tagLink.request.query)

        val uploaderLink = resolver.resolve("https://e-hentai.org/?f_search=uploader%3A%22Alice%22") as ResolvedLink.Feed
        assertEquals(SearchScope.AUTHOR, uploaderLink.request.scope)
        assertEquals("Alice", uploaderLink.request.query)

        val catLink = resolver.resolve("https://e-hentai.org/?f_cats=1019") as ResolvedLink.Feed
        assertEquals("4", catLink.request.category)
        assertNotNull(resolver.canonicalize("https://e-hentai.org/g/987654/abcdef0123?p=1#top"))
    }

    @Test
    fun `exhentai tags in-flight list with the shared EHENTAI account epoch`() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        // A fresh import lands in the shared E-Hentai bucket, not in EXHENTAI's own record.
        store.saveCookies(
            SiteId.EHENTAI,
            mapOf("ipb_member_id" to "42", "ipb_pass_hash" to "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"),
        )
        val sharedEpoch = store.authEpoch(SiteId.EHENTAI)
        assertTrue(sharedEpoch > 0L)
        assertEquals(sharedEpoch, store.authEpoch(SiteId.EXHENTAI))

        var taggedEpoch: Long? = null
        var taggedSiteId: SiteId? = null
        http.onMatch({ req -> req.url.startsWith("https://exhentai.org/") }) { req ->
            taggedEpoch = req.authEpoch
            taggedSiteId = req.siteId
            FakeHttpClientAdapter.htmlResponse(req.url, sampleFeedHtml("exhentai.org"))
        }
        val ex = ExhentaiSitePlugin(http, store)

        // The freshly imported session must NOT cancel the list: the tag equals the account epoch.
        val page = ex.feedSource.loadFeed(FeedRequest(SiteId.EXHENTAI))
        assertEquals(2, page.items.size)

        // Regression (review P1): the tag the plugin attaches and the value the network layer checks
        // must be the SAME counter. The request is tagged EXHENTAI while the vault stores EHENTAI;
        // both must resolve to one shared epoch, else the very first post-import list is cancelled.
        assertEquals(SiteId.EXHENTAI, taggedSiteId)
        assertEquals(store.authEpoch(taggedSiteId!!), taggedEpoch)
        assertEquals(sharedEpoch, taggedEpoch)

        // A real account switch moves the shared epoch, so the same tag no longer verifies.
        store.clearSite(SiteId.EHENTAI)
        store.saveCookies(
            SiteId.EHENTAI,
            mapOf("ipb_member_id" to "99", "ipb_pass_hash" to "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"),
        )
        assertTrue(store.authEpoch(SiteId.EXHENTAI) > sharedEpoch)
        assertTrue("stale tag must no longer match after a switch", taggedEpoch != store.authEpoch(SiteId.EXHENTAI))
    }

    @Test
    fun `eh and ex resolve one shared authEpoch so host choice never diverges`() {
        val store = InMemorySiteSessionStore()
        store.saveCookies(
            SiteId.EHENTAI,
            mapOf("ipb_member_id" to "7", "ipb_pass_hash" to "cccccccccccccccccccccccccccccccc"),
        )
        val sharedEpoch = store.authEpoch(SiteId.EHENTAI)
        assertTrue(sharedEpoch > 0L)
        assertEquals(sharedEpoch, store.authEpoch(SiteId.EXHENTAI))
        assertEquals(sharedEpoch, store.authEpoch(SiteId.EXHENTAI.accountId))
        assertEquals(sharedEpoch, store.authEpoch(SiteId.EHENTAI.accountId))
    }

    @Test
    fun `ehentai formats multi-word and namespaced excludeTags safely alongside non-empty query`() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val eh = EhentaiSitePlugin(http, store)
        http.onMatch({ true }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, sampleFeedHtml("e-hentai.org"))
        }

        eh.searchSource.search(
            FeedRequest(
                siteId = SiteId.EHENTAI,
                query = "elf",
                advancedFilters = AdvancedSearchFilters(
                    excludeTags = listOf("guro", "big breasts", "female:\"sole female\""),
                ),
            ),
        )
        val url = ComicUrl.requireParse(http.recordedRequests.last().url)
        val fSearch = url.queryParameter("f_search").orEmpty()
        assertTrue(fSearch.contains("elf"))
        assertTrue(fSearch.contains("-guro$"))
        assertTrue(fSearch.contains("-\"big breasts$\""))
        assertTrue(fSearch.contains("-female:\"sole female$\""))
    }

    @Test
    fun `ehentai formats TAG scope search with quotes and deduplicates same artist id`() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val eh = EhentaiSitePlugin(http, store)
        http.onMatch({ true }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, sampleFeedHtml("e-hentai.org"))
        }

        eh.searchSource.search(
            FeedRequest(siteId = SiteId.EHENTAI, query = "female:big breasts", scope = SearchScope.TAG),
        )
        val url = ComicUrl.requireParse(http.recordedRequests.last().url)
        assertEquals("female:\"big breasts\"", url.queryParameter("f_search"))

        val detailHtml = """
            <html><body>
            <div id="gd2"><h1 id="gn">Demo</h1></div>
            <div id="gdc"><div class="cn">Manga</div></div>
            <div id="taglist">
                <a href="https://e-hentai.org/tag/artist:alice">alice</a>
                <a href="https://e-hentai.org/tag/group:alice">alice</a>
            </div>
            <div id="gdt"><a href="https://e-hentai.org/s/aaaaaaaaaa/1-1"><img src="https://ehgt.org/t/1.jpg" /></a></div>
            </body></html>
        """.trimIndent()
        http.onUrlText("https://e-hentai.org/g/1/aaaaaaaaaa/", detailHtml)
        val detail = eh.gallerySource.loadGalleryDetail("https://e-hentai.org/g/1/aaaaaaaaaa/")
        assertEquals(listOf("alice"), detail.authors.map { it.id })
    }

    @Test
    fun `exhentai 403 challenge throws Forbidden and ehentai skips translated language tag and handles limits`() = runTest {
        val exHttp = FakeHttpClientAdapter()
        val exStore = InMemorySiteSessionStore()
        exStore.saveCookies(SiteId.EXHENTAI.accountId, mapOf("ipb_member_id" to "1", "ipb_pass_hash" to "0123456789abcdef0123456789abcdef"))
        exHttp.onMatch({ true }) { req ->
            FakeHttpClientAdapter.htmlResponse(
                req.url,
                "<html><title>Just a moment...</title></html>",
                code = 403,
                headers = mapOf("cf-mitigated" to listOf("challenge")),
            )
        }
        val ex = ExhentaiSitePlugin(exHttp, exStore)
        try {
            ex.feedSource.loadFeed(FeedRequest(SiteId.EXHENTAI))
            fail("Expected SiteException.Forbidden challenge")
        } catch (err: SiteException.Forbidden) {
            assertTrue(err.isChallenge)
        }

        val ehHttp = FakeHttpClientAdapter()
        val eh = EhentaiSitePlugin(ehHttp, InMemorySiteSessionStore())
        val translatedFirstHtml = """
            <html><body><table class="itg"><tr>
              <td class="gl2c"><div class="cn">Manga</div></td>
              <td class="gl3c glname"><a href="https://e-hentai.org/g/3001/abcdef1234/"><div class="glink">Demo</div><div class="gt" title="language:translated">translated</div><div class="gt" title="language:chinese">chinese</div></a></td>
              <td class="gl4c"><div>20 pages</div></td>
            </tr></table></body></html>
        """.trimIndent()
        ehHttp.onMatch({ req -> req.url.contains("f_search=tag") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, translatedFirstHtml)
        }
        val langFeed = eh.searchSource.search(FeedRequest(SiteId.EHENTAI, query = "tag"))
        assertEquals("chinese", langFeed.items.single().language)

        ehHttp.onMatch({ req -> req.url.contains("f_search=none") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, "<html><body><p>No hits found</p></body></html>")
        }
        assertTrue(eh.searchSource.search(FeedRequest(SiteId.EHENTAI, query = "none")).items.isEmpty())

        ehHttp.onMatch({ req -> req.url.contains("f_search=quota") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, "Image View Limit Exceeded")
        }
        assertTrue(runCatching { eh.searchSource.search(FeedRequest(SiteId.EHENTAI, query = "quota")) }.exceptionOrNull() is SiteException.QuotaExceeded)

        ehHttp.onMatch({ req -> req.url.contains("f_search=ban") }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, "Your IP address has been temporarily banned")
        }
        assertTrue(runCatching { eh.searchSource.search(FeedRequest(SiteId.EHENTAI, query = "ban")) }.exceptionOrNull() is SiteException.RateLimited)
    }

    @Test
    fun `e-hentai and exhentai expose native discovery sections and build their URLs`() {
        val sections = ehBuildSections()
        val ids = sections.map { it.id }.toSet()
        assertTrue("latest" in ids)
        assertTrue("popular" in ids)
        assertTrue("toplist" in ids)
        assertTrue("watched" in ids)
        assertFalse("mytags" in ids)

        // Both hostnames share the same native surfaces.
        val eh = EhentaiSitePlugin(FakeHttpClientAdapter(), InMemorySiteSessionStore())
        val ex = ExhentaiSitePlugin(FakeHttpClientAdapter(), InMemorySiteSessionStore())
        assertEquals(ids, eh.descriptor.sections.map { it.id }.toSet())
        assertEquals(ids, ex.descriptor.sections.map { it.id }.toSet())
        assertEquals("https://e-hentai.org/mytags", eh.descriptor.nativeTagSettingsUrl)
        assertEquals("https://exhentai.org/mytags", ex.descriptor.nativeTagSettingsUrl)
        assertEquals("https://e-hentai.org/mytags", eh.linkResolver.canonicalize("https://e-hentai.org/mytags"))
        assertNull(eh.linkResolver.resolve("https://e-hentai.org/mytags/?f_search=artist"))
        assertNull(ex.linkResolver.resolve("https://exhentai.org/mytags"))

        // Native sections resolve to the site's own endpoints rather than the default gallery list.
        val engine = EhSharedEngine(
            descriptor = eh.descriptor,
            httpClient = FakeHttpClientAdapter(),
            sessionStore = InMemorySiteSessionStore(),
            requiresAuthGate = false,
        )
        // The engine appends its inline-view parameter, so assert on path + native params.
        val toplist = engine.resolveFeedUrl(FeedRequest(SiteId.EHENTAI, section = "toplist"))
        assertTrue(toplist.startsWith("https://e-hentai.org/toplist.php?"))
        assertEquals("13", ComicUrl.requireParse(toplist).queryParameter("tl"))
        val nextToplist = "https://e-hentai.org/toplist.php?tl=13&p=1"
        val next = engine.resolveFeedUrl(FeedRequest(SiteId.EHENTAI, section = "toplist", page = 2, cursor = nextToplist))
        assertEquals("$nextToplist&inline_set=dm_l", next)
        assertTrue(engine.resolveFeedUrl(FeedRequest(SiteId.EHENTAI, section = "watched"))
            .startsWith("https://e-hentai.org/watched"))
        assertTrue(runCatching {
            engine.resolveFeedUrl(FeedRequest(SiteId.EHENTAI, section = "mytags"))
        }.exceptionOrNull() is SiteException.Unsupported)
        assertTrue(runCatching {
            engine.resolveFeedUrl(FeedRequest(SiteId.EHENTAI, cursor = "https://e-hentai.org/mytags?p=2"))
        }.exceptionOrNull() is SiteException.ParseError)
        assertTrue(engine.resolveFeedUrl(FeedRequest(SiteId.EHENTAI, section = "popular"))
            .startsWith("https://e-hentai.org/popular"))
    }

    @Test
    fun `eh engine parses compact tags and accepts native negative-only searches`() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val eh = EhentaiSitePlugin(http, store)
        val ex = ExhentaiSitePlugin(http, store)
        assertTrue(eh.descriptor.hasCapability(SiteCapability.LISTING_TAGS))
        assertTrue(eh.descriptor.hasCapability(SiteCapability.SERVER_EXCLUDE_TAGS))
        assertTrue(ex.descriptor.hasCapability(SiteCapability.LISTING_TAGS))
        assertTrue(ex.descriptor.hasCapability(SiteCapability.SERVER_EXCLUDE_TAGS))
        assertTrue(SearchScope.entries.all { eh.searchSource.supportsExcludeTags(it) })
        assertTrue(SearchScope.entries.all { ex.searchSource.supportsExcludeTags(it) })

        val listingHtml = """
            <html><body>
            <table class="itg gltc">
              <tr>
                <td class="gl1c glcat"><div class="cn">Doujinshi</div></td>
                <td class="gl2c"><div class="glthumb"><img data-src="https://ehgt.org/t/1.jpg" width="250" height="350" /></div></td>
                <td class="gl3c glname">
                  <a href="https://e-hentai.org/g/777001/abcdef1234/">
                    <div class="glink">Sample Compact Gallery</div>
                    <div>
                      <div class="gt" title="female:big breasts">big breasts</div>
                      <div class="gtl" title="male:sole male">sole male</div>
                      <div class="gt" title="language:chinese">chinese</div>
                    </div>
                  </a>
                </td>
                <td class="gl4c"><div>32 pages</div></td>
              </tr>
            </table>
            <a id="unext" href="https://e-hentai.org/?next=2001000">Next</a>
            </body></html>
        """.trimIndent()
        http.onMatch({ true }) { req -> FakeHttpClientAdapter.htmlResponse(req.url, listingHtml) }

        val home = eh.feedSource.loadHome(ComicLanguage.ALL)
        val homeUrl = ComicUrl.requireParse(http.recordedRequests.last().url)
        assertNull(homeUrl.queryParameter("f_search"))
        assertNull(homeUrl.queryParameter("f_sft"))
        val item = home.primaryFeedPage!!.items.single()
        val slugs = item.tags.map { it.slug }
        assertTrue(slugs.contains("female:big breasts"))
        assertTrue(slugs.contains("male:sole male"))
        assertTrue(slugs.contains("language:chinese"))
        assertTrue(slugs.contains("doujinshi"))

        val request = FeedRequest(
            siteId = SiteId.EHENTAI,
            advancedFilters = AdvancedSearchFilters(excludeTags = listOf("big breasts", "guro")),
        )
        val results = eh.searchSource.search(request)
        val searchUrl = ComicUrl.requireParse(http.recordedRequests.last().url)
        val nativeQuery = "-\"big breasts$\" -guro$"
        assertEquals(nativeQuery, searchUrl.queryParameter("f_search"))
        assertNull(searchUrl.queryParameter("f_sft"))
        assertEquals(listOf("777001"), results.items.map { it.id })

        eh.searchSource.search(request.copy(page = 2, cursor = results.nextCursor))
        val pageTwoUrl = ComicUrl.requireParse(http.recordedRequests.last().url)
        assertEquals("2001000", pageTwoUrl.queryParameter("next"))
        assertEquals(nativeQuery, pageTwoUrl.queryParameter("f_search"))
    }

    @Test
    fun `exhentai detail and feed thumbnails normalize to the public ehgt mirror`() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        store.saveCookies(
            SiteId.EHENTAI,
            mapOf("ipb_member_id" to "42", "ipb_pass_hash" to "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"),
        )
        val galleryUrl = "https://exhentai.org/g/3001001/abcdef1234/"
        val detailHtml = """
            <html><body>
              <h1 id="gn">ExHentai Sample</h1>
              <table id="gdd"><tr><td>Length:</td><td>3 pages</td></tr></table>
              <div id="gdt">
                <a href="https://exhentai.org/s/aaaa1111/3001001-1"><img src="https://exhentai.org/t/ab/cd/one.jpg" /></a>
                <a href="https://exhentai.org/s/bbbb2222/3001001-2"><img data-src="https://s.exhentai.org/t/ef/01/two.webp" src="https://ehgt.org/g/blank.gif" /></a>
                <a href="https://exhentai.org/s/cccc3333/3001001-3"><img src="https://ehgt.org/th/three.jpg" /></a>
              </div>
            </body></html>
        """.trimIndent()
        val listingHtml = """
            <html><body>
            <table class="itg gltc"><tr>
              <td class="gl2c"><div class="glthumb"><img src="https://s.exhentai.org/t/12/34/cover.jpg" /></div></td>
              <td class="gl3c glname"><a href="https://exhentai.org/g/3001001/abcdef1234/"><div class="glink">ExHentai Feed Sample</div></a></td>
            </tr></table>
            </body></html>
        """.trimIndent()
        http.onMatch({ req -> req.url.startsWith("https://exhentai.org/") && req.url != galleryUrl }) { req ->
            FakeHttpClientAdapter.htmlResponse(req.url, listingHtml)
        }
        http.onUrlText(galleryUrl, detailHtml)
        val ex = ExhentaiSitePlugin(http, store)

        val detail = ex.gallerySource.loadGalleryDetail(galleryUrl)
        assertEquals(listOf("1", "2", "3"), detail.pages.map { it.index.toString() })
        assertEquals(
            listOf(
                "https://ehgt.org/ab/cd/one.jpg",
                "https://ehgt.org/ef/01/two.webp",
                "https://ehgt.org/th/three.jpg",
            ),
            detail.pages.map { it.thumbUrl },
        )
        assertEquals(
            listOf(
                "https://exhentai.org/s/aaaa1111/3001001-1",
                "https://exhentai.org/s/bbbb2222/3001001-2",
                "https://exhentai.org/s/cccc3333/3001001-3",
            ),
            detail.pages.map { it.pageUrl },
        )

        val feed = ex.feedSource.loadFeed(FeedRequest(SiteId.EXHENTAI))
        assertEquals("https://ehgt.org/12/34/cover.jpg", feed.items.single().coverUrl)
    }
}
