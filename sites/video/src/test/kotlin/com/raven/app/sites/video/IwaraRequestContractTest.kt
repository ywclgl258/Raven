package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class IwaraRequestContractTest {

    @Test
    fun `home requests only the selected latest and ranked pair and follows each continuation`() = runTest {
        val http = FakeHttpClientAdapter()
        val source = IwaraSitePlugin(http, InMemorySiteSessionStore()).feedSource
        assertEquals(setOf(MediaKind.VIDEO, MediaKind.PHOTO), source.supportedHomeKinds)
        for (kind in source.supportedHomeKinds) {
            val video = kind == MediaKind.VIDEO
            val endpoint = if (video) "videos" else "images"
            val ranking = if (video) "trending" else "likes"
            fun url(sort: String, page: Int) = "https://apiq.iwara.tv/$endpoint?page=$page&limit=20&sort=$sort"
            val start = http.requests.size
            for (sort in listOf("date", ranking)) for (page in 0..1) {
                http.onGet(url(sort, page), body = """{"page":$page,"limit":20,"count":21,"results":[{"id":"$sort$page","title":"Sky"}]}""")
            }
            val home = if (video) source.loadHome() else source.loadHome(ComicLanguage.ALL, kind)
            assertEquals(listOf(url("date", 0), url(ranking, 0)).sorted(), http.requests.drop(start).map { it.url }.sorted())
            val primary = requireNotNull(home.primaryFeedRequest)
            val ranked = requireNotNull(home.sections.single { it.isRanked }.seeAllRequest)
            assertEquals(if (video) "latest" else "images", primary.section)
            assertEquals(if (video) "trending" else "image-likes", ranked.section)
            assertEquals(2, home.primaryFeedPage?.nextPage)
            for ((request, sort) in listOf(primary to "date", ranked to ranking)) {
                assertEquals(kind, request.mediaKind)
                val item = home.sections.single { it.seeAllRequest == request }.items.single()
                assertEquals(kind, item.kind)
                assertEquals(sort + "0", item.id)
                val last = source.loadFeed(request.copy(page = 2))
                assertEquals(url(sort, 1), http.requests.last().url)
                assertEquals(sort + "1", last.items.single().id)
                assertFalse(last.hasMore)
            }
        }
    }

    @Test
    fun `private channels distinguish guest empty expired and replaced sessions`() = runTest {
        val channels = mapOf(
            "subscriptions" to "subscriptions/videos", "subscriptions-images" to "subscriptions/images",
            "favorites" to "favorites/videos", "favorites-images" to "favorites/images",
        )
        for ((section, endpoint) in channels) {
            val http = FakeHttpClientAdapter()
            val store = InMemorySiteSessionStore()
            val plugin = IwaraSitePlugin(http, store)
            val spec = plugin.descriptor.sections.single { it.id == section }
            val request = FeedRequest(SiteId.IWARA, section = section, mediaKind = spec.mediaKind)
            suspend fun load() = plugin.feedSource.loadFeed(request)
            assertTrue(spec.requiresAuth)
            assertTrue(runCatching { load() }.exceptionOrNull() is SiteException.AuthRequired)
            assertTrue(http.requests.isEmpty())
            store.saveBearerToken(SiteId.IWARA, "fixture-a", "a")
            val url = "https://apiq.iwara.tv/$endpoint?page=0&limit=20"
            val empty = """{"page":0,"limit":20,"count":0,"results":[]}"""
            http.onGet(url, body = empty)
            val page = load()
            assertTrue(page.items.isEmpty())
            assertFalse(page.hasMore)
            assertFalse(http.requests.single().allowCache)
            assertEquals(store.authEpoch(SiteId.IWARA), http.requests.single().authEpoch)
            http.onGetDynamic(url) { SiteHttpResponse(code = 401, finalUrl = url, body = byteArrayOf()) }
            assertTrue(runCatching { load() }.exceptionOrNull() is SiteException.AuthRequired)
            assertTrue(plugin.authProvider.currentAuthState().sessionExpired)
            assertFalse(store.hasSession(plugin.id))
            store.saveBearerToken(plugin.id, "renewed", "a")
            assertFalse(plugin.authProvider.currentAuthState().sessionExpired)
            http.onGetDynamic(url) {
                plugin.authProvider.logout()
                store.saveBearerToken(SiteId.IWARA, "fixture-b", "b")
                SiteHttpResponse(code = 200, finalUrl = url, body = """{"results":[{"id":"private-a","title":"A"}]}""".toByteArray())
            }
            assertTrue(runCatching { load() }.exceptionOrNull() is SiteException.Cancelled)
            http.onGet(url, body = empty)
            assertTrue(load().items.isEmpty())
        }
    }

    @Test
    fun `declared media kinds dispatch the same query to separate endpoints and continue images`() = runTest {
        val http = FakeHttpClientAdapter()
        val source = IwaraSitePlugin(http, InMemorySiteSessionStore()).searchSource
        assertEquals(setOf(MediaKind.VIDEO, MediaKind.PHOTO), source.supportedMediaKinds)
        val urls = listOf("videos" to 0, "images" to 0, "images" to 1).map { (type, page) ->
            "https://apiq.iwara.tv/search?page=$page&limit=20&type=$type&query=render".also { url ->
                http.onGet(url, body = """{"page":$page,"limit":20,"count":21,"results":[{"id":"work$page","title":"Render"}]}""")
            }
        }
        val request = FeedRequest(SiteId.IWARA, mediaKind = MediaKind.VIDEO, query = "render")
        assertEquals(MediaKind.VIDEO, source.search(request).items.single().kind)
        val gallery = request.copy(mediaKind = MediaKind.PHOTO)
        val first = source.search(gallery)
        assertEquals(MediaKind.PHOTO, first.items.single().kind)
        val second = source.search(gallery.copy(page = requireNotNull(first.nextPage)))
        assertEquals(MediaKind.PHOTO, second.items.single().kind)
        assertFalse(second.hasMore)
        assertEquals(urls, http.requests.map { it.url })
    }

    @Test
    fun `failed token exchange cannot overwrite a usable account`() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val plugin = IwaraSitePlugin(http, store)
        store.saveBearerToken(plugin.id, "previous", "A")
        val before = store.authEpoch(plugin.id)
        http.onPost("https://apiq.iwara.tv/user/login") {
            assertTrue(requireNotNull(it.body).decodeToString().contains("email"))
            SiteHttpResponse(200, it.url, body = """{"token":"candidate"}""".toByteArray())
        }
        http.onPost("https://apiq.iwara.tv/user/token") {
            assertFalse(it.allowCookies || it.allowCache || it.followRedirects || it.allowRetry)
            assertEquals(RequestSessionScope.ISOLATED, it.sessionScope)
            assertEquals("Bearer candidate", it.headers["Authorization"])
            SiteHttpResponse(401, it.url)
        }
        val rejected = runCatching { plugin.authProvider.loginWithCredentials("B", "fixture") }
        assertTrue(rejected.exceptionOrNull() is SiteException.AuthRequired)
        assertEquals(before, store.authEpoch(plugin.id))
        assertEquals("previous", store.getBearerToken(plugin.id))
    }

    @Test
    fun `late login response cannot replace a newer session`() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val plugin = IwaraSitePlugin(http, store)
        store.saveBearerToken(SiteId.IWARA, "fixture-initial", "initial")
        http.onPost("https://apiq.iwara.tv/user/login") { request ->
            assertEquals(RequestSessionScope.ISOLATED, request.sessionScope)
            assertEquals(SiteRequestKind.API, request.kind)
            assertTrue(request.allowCookies)
            assertFalse(request.allowCache)
            assertFalse(request.allowRetry)
            assertFalse(request.followRedirects)
            assertNull(request.authEpoch)
            plugin.authProvider.logout()
            store.saveBearerToken(SiteId.IWARA, "fixture-current", "current")
            SiteHttpResponse(
                code = 200,
                finalUrl = request.url,
                body = """{"token":"fixture-late"}""".toByteArray(),
            )
        }

        val failure = runCatching { plugin.authProvider.loginWithCredentials("late", "fixture-password") }.exceptionOrNull()

        assertTrue("Expected a cancelled login, got $failure", failure is SiteException.Cancelled)
        assertEquals("fixture-current", store.getBearerToken(SiteId.IWARA))
        assertEquals("current", plugin.authProvider.currentAuthState().username)
        assertEquals(1, http.requests.size)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `image search carries cache provenance and continuation after one rate limit retry`() = runTest {
        val http = FakeHttpClientAdapter()
        val requestTimes = mutableListOf<Long>()
        http.onGetDynamic("https://apiq.iwara.tv/search?page=1&limit=20&type=images&query=render") { request ->
            requestTimes += testScheduler.currentTime
            assertTrue(request.allowCache)
            assertNull(request.authEpoch)
            if (requestTimes.size == 1) {
                SiteHttpResponse(code = 429, finalUrl = request.url)
            } else {
                SiteHttpResponse(
                    code = 200,
                    finalUrl = request.url,
                    body = """{"page":1,"limit":20,"count":45,"results":[{"id":"old","title":"Old art","createdAt":"2023-01-08"}]}""".toByteArray(),
                    fromCache = true,
                )
            }
        }
        val plugin = IwaraSitePlugin(http, InMemorySiteSessionStore(), rateLimitBackoffMs = 400L)
        val page = plugin.searchSource.search(
            FeedRequest(
                SiteId.IWARA,
                page = 2,
                query = "render",
                mediaKind = MediaKind.PHOTO,
                advancedFilters = AdvancedSearchFilters(publishedFrom = "2024-01-01"),
            ),
        )

        assertEquals(listOf(0L, 400L), requestTimes)
        assertTrue(page.items.isEmpty())
        assertEquals(45, page.totalCount)
        assertEquals(3, page.totalPages)
        assertEquals(3, page.nextPage)
        assertNull(page.nextCursor)
        assertTrue(page.hasMore)
        assertTrue(page.fromCache)
    }

    @Test
    fun `iwara auth login, subscriptions authEpoch cancellation, and dual-media gallery source`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()

        fakeHttp.onPost("https://apiq.iwara.tv/user/login") { req ->
            assertFalse(req.followRedirects)
            assertFalse(req.allowRetry)
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                body = """{"token":"jwt_fresh_123"}""".toByteArray(),
            )
        }
        val plugin = IwaraSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        assertTrue(plugin.descriptor.hasCapability(SiteCapability.DUAL_MEDIA))
        assertNotNull(plugin.gallerySource)

        // Subscription without auth fails with AuthRequired
        try {
            plugin.feedSource.loadFeed(FeedRequest(SiteId.IWARA, section = "subscriptions"))
            fail("Expected SiteException.AuthRequired")
        } catch (_: SiteException.AuthRequired) {
            // expected
        }

        fakeHttp.onPost("https://apiq.iwara.tv/user/token") { req ->
            assertFalse(req.followRedirects || req.allowRetry || req.allowCache)
            assertFalse(store.hasSession(SiteId.IWARA))
            assertTrue(req.headers["Authorization"].orEmpty().startsWith("Bearer "))
            SiteHttpResponse(200, req.url, body = """{"accessToken":"access-fixture"}""".toByteArray())
        }
        val auth = plugin.authProvider.loginWithCredentials("bob", "pw")
        assertTrue(auth.isAuthenticated)
        assertEquals("access-fixture", store.getBearerToken(SiteId.IWARA))

        // Simulate logout happening mid-flight during subscription request -> Cancelled via authEpoch
        fakeHttp.onGetDynamic("https://apiq.iwara.tv/subscriptions/videos?page=0&limit=20") { req ->
            assertFalse(req.allowCache)
            assertEquals("Bearer access-fixture", req.headers["Authorization"])
            plugin.authProvider.logout()
            SiteHttpResponse(code = 200, finalUrl = req.url, body = """{"page":0,"limit":20,"count":0,"results":[]}""".toByteArray())
        }
        try {
            plugin.feedSource.loadFeed(FeedRequest(SiteId.IWARA, section = "subscriptions"))
            fail("Expected SiteException.Cancelled on authEpoch mismatch")
        } catch (_: SiteException.Cancelled) {
            // expected
        }

        // Dual-media GallerySource: filters out video attachments and caches detail
        var imageApiHits = 0
        var switchSessionDuringLookup = false
        fakeHttp.onGetDynamic("https://apiq.iwara.tv/image/img777") { req ->
            assertEquals(store.authEpoch(SiteId.IWARA), req.authEpoch)
            assertFalse(req.allowCache)
            if (switchSessionDuringLookup) plugin.authProvider.logout()
            imageApiHits++
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                body = """
                    {
                      "id": "img777", "title": "Art Set", "slug": "art-set", "body": "Gallery body",
                      "numImages": 3, "numViews": 300, "numLikes": 50,
                      "thumbnail": {"id": "t1", "name": "cover.png", "width": 800, "height": 1200},
                      "files": [
                        {"id": "p1", "name": "01.png", "type": "image", "mime": "image/png", "width": 1600, "height": 2400},
                        {"id": "v1", "name": "clip.mp4", "type": "video", "mime": "video/mp4"},
                        {"id": "p2", "name": "02.jpg", "type": "image", "mime": "image/jpeg", "width": 1200, "height": 1800}
                      ]
                    }
                """.trimIndent().toByteArray(),
            )
        }

        val gallery = plugin.gallerySource.loadGalleryDetail("https://www.iwara.tv/image/img777/art-set")
        assertEquals(2, gallery.pageCount)
        assertEquals(MediaKind.PHOTO, gallery.item.kind)
        assertTrue(gallery.description.contains("另有 1 个视频文件"))
        assertEquals("https://i.iwara.tv/image/original/p1/01.png", gallery.pages[0].imageUrl)
        assertEquals("https://www.iwara.tv/image/img777/art-set#page=2", gallery.pages[1].pageUrl)

        // Cached page lookup should NOT hit API again
        val p2 = plugin.gallerySource.resolvePageImage("https://www.iwara.tv/image/img777/art-set#page=2")
        assertEquals("https://i.iwara.tv/image/original/p2/02.jpg", p2.imageUrl)
        assertEquals(1, imageApiHits)

        // `?reload=1` forces cache refresh
        plugin.gallerySource.resolvePageImage("https://www.iwara.tv/image/img777/art-set?reload=1#page=2")
        assertEquals(2, imageApiHits)

        plugin.authProvider.logout()
        plugin.gallerySource.resolvePageImage(p2.pageUrl)
        assertEquals(3, imageApiHits)
        switchSessionDuringLookup = true
        val interrupted = runCatching { plugin.gallerySource.resolvePageImage(p2.pageUrl, forceReload = true) }
        assertTrue(interrupted.exceptionOrNull() is SiteException.Cancelled)
        switchSessionDuringLookup = false
        plugin.gallerySource.resolvePageImage(p2.pageUrl)
        assertEquals(5, imageApiHits)

        // LinkResolver handles API URLs (0-based -> 1-based page) and rejects insecure HTTP API URLs
        val apiResolved = plugin.linkResolver.resolve(
            "https://apiq.iwara.tv/images?page=2&sort=likes&tags=render,4k",
        ) as ResolvedLink.Feed
        assertEquals(MediaKind.PHOTO, apiResolved.request.mediaKind)
        assertEquals(3, apiResolved.request.page)
        assertEquals(FeedSort.LIKES, apiResolved.request.sort)
        assertEquals("render", apiResolved.request.query)
        assertEquals(listOf("4k"), apiResolved.request.advancedFilters.includeTags)

        assertNull(plugin.linkResolver.resolve("http://apiq.iwara.tv/videos?page=0"))
    }

    @Test
    fun `search resolves a mistyped keyword to a real tag before giving up`() = runTest {
        val http = FakeHttpClientAdapter()
        val plugin = IwaraSitePlugin(http, InMemorySiteSessionStore())
        val source = requireNotNull(plugin.searchSource)
        val searchUrl = "https://apiq.iwara.tv/search?page=0&limit=20&type=videos&query=cosplay"
        val autocompleteUrl = "https://apiq.iwara.tv/autocomplete/tags?query=cosplay"
        val tagUrl = "https://apiq.iwara.tv/videos?page=0&limit=20&tags=cosplay&sort=date"
        http.onGet(searchUrl, body = """{"page":0,"limit":20,"count":0,"results":[]}""")
        http.onGet(
            autocompleteUrl,
            body = """{"count":1,"limit":10,"page":0,"results":[{"id":"cosplay","type":"general"}]}""",
        )
        http.onGet(tagUrl, body = """{"page":0,"limit":20,"count":1,"results":[{"id":"v1","title":"Sky"}]}""")

        val page = source.search(
            FeedRequest(SiteId.IWARA, query = "cosplay", scope = SearchScope.ALL),
        )

        assertEquals(listOf(searchUrl, autocompleteUrl, tagUrl), http.requests.map { it.url })
        assertEquals(listOf("v1"), page.items.map { it.id })
        assertEquals("标签「cosplay」", page.fallbackHint)
        assertEquals(listOf(searchUrl, autocompleteUrl, tagUrl), http.requests.map { it.url })
    }

}
