package com.raven.app.sites.video

import com.raven.app.core.model.AdvancedSearchFilters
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
