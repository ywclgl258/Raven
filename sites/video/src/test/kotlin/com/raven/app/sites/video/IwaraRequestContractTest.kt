package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun `both following channels distinguish guest empty expired and replaced sessions`() = runTest {
        for ((section, endpoint) in listOf("subscriptions" to "videos", "subscriptions-images" to "images")) {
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
            val url = "https://apiq.iwara.tv/subscriptions/$endpoint?page=0&limit=20"
            val empty = """{"page":0,"limit":20,"count":0,"results":[]}"""
            http.onGet(url, body = empty)
            val page = load()
            assertTrue(page.items.isEmpty())
            assertFalse(page.hasMore)
            assertFalse(http.requests.single().allowCache)
            assertEquals(store.authEpoch(SiteId.IWARA), http.requests.single().authEpoch)
            http.onGetDynamic(url) { SiteHttpResponse(code = 401, finalUrl = url, body = byteArrayOf()) }
            assertTrue(runCatching { load() }.exceptionOrNull() is SiteException.AuthRequired)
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
    fun `late login response cannot replace a newer session`() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val plugin = IwaraSitePlugin(http, store)
        store.saveBearerToken(SiteId.IWARA, "fixture-initial", "initial")
        http.onPost("https://apiq.iwara.tv/auth/login") { request ->
            assertEquals(RequestSessionScope.SITE, request.sessionScope)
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
}
