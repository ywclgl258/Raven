package com.raven.app.sites.video

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HanimeFeedSessionTest {
    private val site = SiteId.HANIME1
    private val sessions = InMemorySiteSessionStore()
    private val saves = FeedRequest(site, section = "my_saves")

    private fun accountLink(id: String) = """<a id="user-modal-trigger" href="/user/$id">me</a>"""

    private fun page(header: String = accountLink("111")) = """
        <a href="/user/999">author</a>
        <header>$header</header>
        <h1>private-list</h1>
        <div class="video-item-container" title="card">
            <a class="video-link" href="/watch?v=123">watch</a>
            <img class="main-thumb" src="https://cdn.example.test/cover.jpg">
            <a href="/user/111">uploader</a>
        </div>
    """.trimIndent().toByteArray()

    private suspend fun signedIn(http: FakeHttpClientAdapter, store: SiteSessionStore = sessions): HanimeSitePlugin {
        val plugin = HanimeSitePlugin(http, store, rateLimitBackoffMs = 0)
        plugin.authProvider.importCookiesFromVerifiedPage(
            mapOf("hanime1_session" to "fixture"), plugin.descriptor.baseUrl, accountLink("111"),
        )
        return plugin
    }

    private fun deleteCookie() {
        val epoch = sessions.authEpoch(site)
        assertTrue(sessions.storeSessionSnapshotIfEpoch(site, epoch, emptyMap(), emptyMap(), bumpEpoch = false))
        assertEquals(epoch, sessions.authEpoch(site))
    }

    private suspend fun assertAuthRequired(plugin: HanimeSitePlugin) {
        val error = suspendRunCatching { plugin.feedSource.loadFeed(saves) }.exceptionOrNull()
        assertTrue(error is SiteException.AuthRequired)
    }

    @Test
    fun accountPageWithBrokenVideoLinksIsNotAnEmptyShelf() = checkBrokenCard("title=\"card\"", "")

    @Test
    fun missingVideoHrefDoesNotBecomeAnEmptyAccountList() = checkBrokenCard("href=\"/watch?v=123\"", "")

    @Test
    fun emptyVideoHrefDoesNotBecomeAnEmptyAccountList() = checkBrokenCard("href=\"/watch?v=123\"", "href=\"\"")

    private fun checkBrokenCard(original: String, replacement: String) = runTest {
        var body = page().decodeToString().replace(original, replacement)
        val plugin = signedIn(FakeHttpClientAdapter { SiteHttpResponse(200, it.url, body = body.toByteArray()) })
        assertTrue(plugin.feedSource.loadFeed(FeedRequest(site, section = "recent")).items.isEmpty())
        val error = suspendRunCatching { plugin.feedSource.loadFeed(saves) }.exceptionOrNull()
        assertTrue(error is SiteException.ParseError)
        assertFalse(error?.message.orEmpty().contains("111"))
        assertFalse(error?.message.orEmpty().contains("private-list"))

        body += """<div class="video-item-container" title="valid"><a class="video-link" href="/watch?v=456">watch</a></div>"""
        val retained = plugin.feedSource.loadFeed(saves).items.single()
        assertEquals("456", retained.id)
        assertEquals("valid", retained.title)
    }

    @Test
    fun accountAdOnlyAndChallengeResponsesStayDistinct() = runTest {
        var html = accountLink("111") + """
            <div class="video-item-container"><a href="/ads">ad</a></div>
            <div class="video-item-container" title="banner"><img class="main-thumb"></div>
        """.trimIndent()
        val plugin = signedIn(FakeHttpClientAdapter { SiteHttpResponse(200, it.url, body = html.toByteArray()) })
        assertTrue(plugin.feedSource.loadFeed(saves).items.isEmpty())
        html = "<html><title>Just a moment...</title></html>"
        val error = suspendRunCatching { plugin.feedSource.loadFeed(saves) }.exceptionOrNull()
        assertTrue(error is SiteException.Forbidden && error.isChallenge)
    }

    @Test
    fun anonymousAndWrongAccountCannotUseAuthorLinksAsIdentity() = runTest {
        val headers = listOf("""<a href="/login">login</a>""", accountLink("222"), accountLink("111") + accountLink("222"))
        for (header in headers) {
            val http = FakeHttpClientAdapter { SiteHttpResponse(200, it.url, body = page(header)) }
            assertAuthRequired(signedIn(http))
            assertEquals(1, http.requests.size)
        }
    }

    @Test
    fun loginRedirectOrCacheCannotPublishPrivatePageEvenWithMatchingLink() = runTest {
        val redirect = FakeHttpClientAdapter { SiteHttpResponse(200, "${HanimeSitePlugin.BASE_URL}/login", body = page()) }
        val cached = FakeHttpClientAdapter { SiteHttpResponse(200, it.url, body = page(), fromCache = true) }
        assertAuthRequired(signedIn(redirect))
        assertAuthRequired(signedIn(cached))
    }

    @Test
    fun authorProfileAndStaleCookieImportCannotReplaceAnAccount() = runTest {
        val http = FakeHttpClientAdapter {
            sessions.saveCookies(SiteId.HANIME1, mapOf("hanime1_session" to "new"))
            SiteHttpResponse(200, it.url, body = accountLink("111").toByteArray())
        }
        val provider = HanimeSitePlugin(http, sessions).authProvider
        val candidate = mapOf("hanime1_session" to "old")
        val guest = runCatching {
            provider.importCookiesFromVerifiedPage(candidate, HanimeSitePlugin.BASE_URL, """<a href="/user/111">author</a>""")
        }
        assertTrue(guest.exceptionOrNull() is SiteException.AuthRequired)
        assertTrue(runCatching { provider.importCookies(candidate) }.exceptionOrNull() is SiteException.Cancelled)
        assertEquals("new", sessions.getCookies(SiteId.HANIME1)["hanime1_session"])
    }

    @Test
    fun uidAloneIsNotALogin() = runTest {
        HanimeSitePlugin.persistAccountUserId(sessions, "111")
        val http = FakeHttpClientAdapter { SiteHttpResponse(200, it.url, body = page()) }
        assertAuthRequired(HanimeSitePlugin(http, sessions))
        assertTrue(http.requests.isEmpty())
    }

    @Test
    fun deletedCookieBlocksDispatchAndInFlightResponse() = runTest {
        for (code in listOf(200, 503)) {
            val http = FakeHttpClientAdapter {
                deleteCookie()
                SiteHttpResponse(code, it.url, body = page())
            }
            val plugin = signedIn(http)
            assertAuthRequired(plugin)
            assertAuthRequired(plugin)
            assertEquals(1, http.requests.size)
        }
    }

    @Test
    fun deletedCookiePreventsRateLimitRetry() = runTest {
        val http = FakeHttpClientAdapter {
            deleteCookie()
            SiteHttpResponse(429, it.url)
        }
        assertAuthRequired(signedIn(http))
        assertEquals(1, http.requests.size)
    }

    @Test
    fun switchDuringUidLookupCannotDispatchWithNewAccount() = runTest {
        val store = object : SiteSessionStore by sessions {
            override fun getSecret(siteId: SiteId, key: String): String? {
                if (key == HanimeAuthProvider.HANIME_USER_ID_KEY && sessions.getSecret(siteId, key) == "111") {
                    sessions.saveSecret(siteId, key, "222")
                }
                return sessions.getSecret(siteId, key)
            }
        }
        val http = FakeHttpClientAdapter { SiteHttpResponse(200, it.url, body = page()) }
        assertAuthRequired(signedIn(http, store))
        assertTrue(http.requests.isEmpty())
    }

    @Test
    fun privatePagesPinEpochBeforeUidLookupAndKeepItOnRetry() = runTest {
        for ((section, path) in mapOf("my_likes" to "likes", "my_saves" to "saves", "my_subscriptions" to "SL")) {
            var attempt = 0
            val http = FakeHttpClientAdapter {
                if (++attempt == 1) SiteHttpResponse(429, it.url) else SiteHttpResponse(200, it.url, body = page())
            }
            val plugin = signedIn(http)
            val epoch = sessions.authEpoch(site)
            val result = plugin.feedSource.loadFeed(FeedRequest(site, section = section, page = 2))
            assertEquals("private-list", result.title)
            assertEquals("123", result.items.single().id)
            assertEquals(2, http.requests.size)
            for (request in http.requests) {
                assertEquals("${plugin.descriptor.baseUrl.trimEnd('/')}/user/111/$path?page=2", request.url)
                assertEquals(epoch, request.authEpoch)
                assertFalse(request.allowCache)
            }
        }
    }
}
