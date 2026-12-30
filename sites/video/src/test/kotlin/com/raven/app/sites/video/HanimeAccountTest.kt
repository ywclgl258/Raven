package com.raven.app.sites.video

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteAccountList
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HanimeAccountTest {
    @Test
    fun `subscription HTTP 500 is retryable and only the current account rejection expires the session`() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val plugin = HanimeSitePlugin(http, store)
        val profile = """<a id="user-modal-trigger" href="/user/4242">me</a>"""
        plugin.authProvider.importCookiesFromVerifiedPage(mapOf("hanime1_session" to "fixture"), plugin.descriptor.baseUrl, profile)
        val original = plugin.authProvider.currentAuthState()
        val url = "https://hanime1.me/user/4242/SL"
        val request = FeedRequest(plugin.id, section = "my_subscriptions")
        http.onGet(url, 500, profile)
        assertTrue(suspendRunCatching { plugin.feedSource.loadFeed(request) }.exceptionOrNull() is SiteException.Network)
        assertEquals(original, plugin.authProvider.currentAuthState())
        http.onGet(url, body = profile)
        assertTrue(plugin.feedSource.loadFeed(request).items.isEmpty())
        assertTrue(http.requests.all { it.authEpoch == original.epoch && !it.allowCache })
        http.onGet(url, 401)
        assertTrue(suspendRunCatching { plugin.feedSource.loadFeed(request) }.exceptionOrNull() is SiteException.AuthRequired)
        assertTrue(plugin.authProvider.currentAuthState().sessionExpired)
    }

    @Test
    fun `hanime1 login verifies 404 on second login GET and persists session`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        var loggedIn = false

        fakeHttp.onGetDynamic("https://hanime1.me/login") {
            if (!loggedIn) {
                SiteHttpResponse(
                    code = 200,
                    finalUrl = "https://hanime1.me/login",
                    headers = mapOf("Set-Cookie" to listOf("XSRF-TOKEN=xsrf1; Path=/")),
                    body = """<form><input name="_token" value="laravel_tok" /></form>""".toByteArray(),
                )
            } else {
                SiteHttpResponse(code = 404, finalUrl = "https://hanime1.me/login")
            }
        }
        fakeHttp.onPost("https://hanime1.me/login") { req ->
            val body = String(req.body ?: ByteArray(0), Charsets.UTF_8)
            assertTrue(body.contains("_token=laravel_tok"))
            assertTrue(body.contains("email=user%40example.com"))
            loggedIn = true
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://hanime1.me/",
                headers = mapOf("Set-Cookie" to listOf("hanime1_session=h_sess_1; Path=/")),
                body = "<html>ok</html>".toByteArray(),
            )
        }

        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        fakeHttp.onGet("https://hanime1.me/", body = """<a id="user-modal-trigger" href="/user/42">me</a>""")
        val auth = plugin.authProvider.loginWithCredentials("user@example.com", "pw123")
        assertEquals("42", store.getSecret(SiteId.HANIME1, "hanime_user_id"))
        assertTrue(auth.isAuthenticated)
        assertEquals("user@example.com", auth.username)
        assertEquals("user@example.com", store.getUsername(SiteId.HANIME1))
        assertEquals("user@example.com", plugin.authProvider.currentAuthState().username)
        assertEquals("h_sess_1", store.getCookies(SiteId.HANIME1)["hanime1_session"])

        val resolved = plugin.linkResolver.resolve("https://hanime1.me/watch?v=4242") as ResolvedLink.Video
        assertEquals("4242", resolved.id)
        assertNull(plugin.linkResolver.resolve("https://other.example/watch?v=1"))

        // Bad password where second GET /login returns 200 must throw AuthRequired
        loggedIn = false
        fakeHttp.onPost("https://hanime1.me/login") {
            SiteHttpResponse(code = 200, finalUrl = "https://hanime1.me/login", body = "<html>bad</html>".toByteArray())
        }
        try {
            plugin.authProvider.loginWithCredentials("user@example.com", "wrong")
            fail("Expected SiteException.AuthRequired")
        } catch (_: SiteException.AuthRequired) {
            // expected
        }
    }

    @Test
    fun `hanime1 ignores anonymous cookies for auth state and parses js source stream fallback`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        store.saveCookies(SiteId.HANIME1, mapOf("hanime1_session" to "anonymous_visitor"))

        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        assertFalse(plugin.authProvider.currentAuthState().isAuthenticated)

        fakeHttp.onGet(
            "https://hanime1.me/watch?v=9090",
            body = """
                <html>
                <head><meta property="og:title" content="JS Source Demo" /></head>
                <body>
                <h1>JS Source Demo</h1>
                <script>const source = 'https://cdn.hanime.test/fallback/720.mp4';</script>
                </body></html>
            """.trimIndent(),
        )
        val detail = plugin.videoSource.loadVideoDetail("https://hanime1.me/watch?v=9090")
        assertEquals("https://cdn.hanime.test/fallback/720.mp4", detail.streams.single().url)
        assertFalse(detail.streams.single().isHls)
    }

    @Test
    fun `hanime1 exposes webview login with a credential fallback and imports verified cookies`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()

        // A signed-in homepage: hanime1 renders the header's `/user/<uid>` link only for accounts.
        fakeHttp.onGetDynamic("https://hanime1.me/") { req ->
            assertEquals("PHPSESSID=php-sess-1; cf_clearance=cf-clear-1", req.headers["Cookie"])
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://hanime1.me/",
                body = """<html><a id="user-modal-trigger" href="/user/4242">me</a></html>""".toByteArray(),
            )
        }
        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)

        // Primary path is the site's own browser flow; credential POST stays available as fallback.
        val mode = plugin.authProvider.mode
        assertTrue(mode is AuthMode.WebViewCookie)
        mode as AuthMode.WebViewCookie
        assertEquals("https://hanime1.me/login", mode.loginUrl)
        assertTrue(mode.requiredCookies.isNotEmpty())
        assertTrue(plugin.authProvider.supportsCredentialFallback)

        // WebView import persists the verified session and reports signed in.
        val imported = plugin.authProvider.importCookies(
            mapOf("PHPSESSID" to "php-sess-1", "cf_clearance" to "cf-clear-1"),
        )
        assertTrue(imported.isAuthenticated)
        assertEquals("php-sess-1", store.getCookies(SiteId.HANIME1)["PHPSESSID"])
        assertTrue(plugin.authProvider.currentAuthState().isAuthenticated)
        // Verified identity is what makes the native account sections addressable.
        assertEquals("UID 4242", imported.username)
        assertEquals("UID 4242", store.getUsername(SiteId.HANIME1))
        assertEquals("UID 4242", plugin.authProvider.currentAuthState().username)
        assertEquals("4242", store.getSecret(SiteId.HANIME1, "hanime_user_id"))
        // Verification ran isolated: the site jar was never consulted for this probe.
        assertFalse(fakeHttp.requests.single().allowCookies)
        assertEquals(
            com.raven.app.core.sitespi.RequestSessionScope.ISOLATED,
            fakeHttp.requests.single().sessionScope,
        )

        // Cookies without a recognisable session are rejected before touching the store.
        store.clearSite(SiteId.HANIME1)
        var rejected: Throwable? = null
        try {
            plugin.authProvider.importCookies(mapOf("unrelated" to "value"))
        } catch (e: Throwable) {
            rejected = e
        }
        assertTrue(rejected is SiteException.AuthRequired)
        assertFalse(plugin.authProvider.currentAuthState().isAuthenticated)
        assertTrue(store.getCookies(SiteId.HANIME1).isEmpty())
    }

    @Test
    fun `hanime1 rejects an anonymous 200 on cookie import and never disturbs the live account`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        // A different live account already signed in; every candidate probe must leave it intact.
        store.saveCookies(SiteId.HANIME1, mapOf("PHPSESSID" to "live-sess", "cf_clearance" to "live-cf"))
        store.saveSecret(SiteId.HANIME1, "hanime_session_ok", "1")
        store.saveSecret(SiteId.HANIME1, "hanime_user_id", "1111")
        val liveEpoch = store.authEpoch(SiteId.HANIME1)
        val liveCookies = store.getCookies(SiteId.HANIME1)

        // Anonymous homepage: HTTP 200, no `/user/<uid>` link, and a tempting Set-Cookie.
        fakeHttp.onGetDynamic("https://hanime1.me/") {
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://hanime1.me/",
                headers = mapOf("Set-Cookie" to listOf("anon_session=leak; Path=/")),
                body = "<html><body>welcome, guest</body></html>".toByteArray(),
            )
        }
        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)

        // 200 OK alone must NOT be accepted as signed in.
        var rejected: Throwable? = null
        try {
            plugin.authProvider.importCookies(mapOf("PHPSESSID" to "php-sess-2", "cf_clearance" to "cf-2"))
        } catch (e: Throwable) {
            rejected = e
        }
        assertTrue("anonymous 200 must be rejected, got $rejected", rejected is SiteException.AuthRequired)

        // Isolation guarantees: live cookies and epoch untouched, response cookie never persisted.
        assertEquals(liveCookies, store.getCookies(SiteId.HANIME1))
        assertEquals(liveEpoch, store.authEpoch(SiteId.HANIME1))
        assertTrue(store.getCookies(SiteId.HANIME1).none { it.key == "anon_session" })
        val probe = fakeHttp.requests.single()
        assertEquals(com.raven.app.core.sitespi.RequestSessionScope.ISOLATED, probe.sessionScope)
        assertFalse(probe.allowCookies)

        // A real account page is accepted and atomically replaces the candidate set.
        fakeHttp.onGetDynamic("https://hanime1.me/") {
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://hanime1.me/",
                body = """<html><a id="user-modal-trigger" href="/user/2222">me</a></html>""".toByteArray(),
            )
        }
        val imported = plugin.authProvider.importCookies(mapOf("PHPSESSID" to "php-sess-2", "cf_clearance" to "cf-2"))
        assertTrue(imported.isAuthenticated)
        assertEquals("php-sess-2", store.getCookies(SiteId.HANIME1)["PHPSESSID"])
        assertEquals("2222", store.getSecret(SiteId.HANIME1, "hanime_user_id"))
        assertEquals("UID 2222", imported.username)
        assertEquals("UID 2222", store.getUsername(SiteId.HANIME1))
        assertEquals("UID 2222", plugin.authProvider.currentAuthState().username)
        assertTrue(store.authEpoch(SiteId.HANIME1) > liveEpoch)
    }

    @Test
    fun `hanime1 groups its private lists and only accepts verified empty saves`() = runTest {
        val profile = """<a id="user-modal-trigger" href="/user/4242">me</a>"""
        val client = FakeHttpClientAdapter { SiteHttpResponse(200, it.url, body = profile.toByteArray()) }
        val plugin = HanimeSitePlugin(client, InMemorySiteSessionStore())
        val privateLists = plugin.descriptor.sections.filter { it.requiresAuth }
        assertEquals(listOf("my_likes", "my_saves", "my_subscriptions"), privateLists.map { it.id })
        assertTrue(privateLists.all { it.groupTitle == "原站账号" })
        val saves = privateLists.single { it.accountList == SiteAccountList.WATCH_LATER }
        val request = FeedRequest(plugin.id, section = saves.id)
        plugin.authProvider.importCookiesFromVerifiedPage(mapOf("hanime1_session" to "fixture"), plugin.descriptor.baseUrl, profile)
        val empty = plugin.feedSource.loadFeed(request)
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)
        assertTrue(client.requests.single().url.endsWith("/user/4242/saves"))
        plugin.authProvider.logout()
        assertFalse(plugin.authProvider.currentAuthState().sessionExpired)
    }

    @Test
    fun `hanime1 native account sections resolve to user paths and require a parsed account id`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)

        val ids = plugin.descriptor.sections.map { it.id }.toSet()
        assertTrue("my_likes" in ids)
        assertTrue("my_saves" in ids)
        assertTrue("my_subscriptions" in ids)

        // Anonymous access fails fast instead of requesting a malformed /user//path.
        var denied: Throwable? = null
        try {
            HanimeSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.HANIME1, section = "my_likes"),
                accountUserId = null,
            )
        } catch (e: Throwable) {
            denied = e
        }
        assertTrue(denied is SiteException.AuthRequired)

        // With a signed-in account id, each native surface maps to its own endpoint.
        assertEquals(
            "https://hanime1.me/user/4242/likes",
            HanimeSitePlugin.resolveFeedUrl(FeedRequest(SiteId.HANIME1, section = "my_likes"), accountUserId = "4242"),
        )
        assertEquals(
            "https://hanime1.me/user/4242/saves",
            HanimeSitePlugin.resolveFeedUrl(FeedRequest(SiteId.HANIME1, section = "my_saves"), accountUserId = "4242"),
        )
        assertEquals(
            "https://hanime1.me/user/4242/SL",
            HanimeSitePlugin.resolveFeedUrl(FeedRequest(SiteId.HANIME1, section = "my_subscriptions"), accountUserId = "4242"),
        )
        assertEquals(
            "https://hanime1.me/user/4242/likes?page=3",
            HanimeSitePlugin.resolveFeedUrl(
                FeedRequest(SiteId.HANIME1, section = "my_likes", page = 3),
                accountUserId = "4242",
            ),
        )

        // The header's /user/<uid> link is what makes those sections addressable.
        val headerHtml = """<a id="user-modal-trigger" href="/user/4242">me</a>"""
        assertEquals("4242", HanimeSitePlugin.extractUserId(headerHtml))
        assertNull(HanimeSitePlugin.extractUserId("<html><body>anonymous</body></html>"))
    }

    @Test
    fun `hanime1 preserves email on same-uid import and clears stale email on uid switch`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        var loggedIn = false
        fakeHttp.onGetDynamic("https://hanime1.me/login") {
            if (!loggedIn) {
                SiteHttpResponse(
                    code = 200,
                    finalUrl = "https://hanime1.me/login",
                    body = """<form><input name="_token" value="tok1" /></form>""".toByteArray(),
                )
            } else {
                SiteHttpResponse(
                    code = 404,
                    finalUrl = "https://hanime1.me/login",
                    body = """<html><a id="user-modal-trigger" href="/user/7001">me</a></html>""".toByteArray(),
                )
            }
        }
        fakeHttp.onPost("https://hanime1.me/login") { req ->
            loggedIn = true
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                headers = mapOf("Set-Cookie" to listOf("hanime1_session=s1; Path=/")),
                body = "<html>ok</html>".toByteArray(),
            )
        }
        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        val loginAuth = plugin.authProvider.loginWithCredentials("alice@example.com", "pw")
        assertEquals("alice@example.com", loginAuth.username)
        assertEquals("alice@example.com", plugin.authProvider.currentAuthState().username)

        // Importing cookies for the same UID preserves alice's email as persisted username.
        fakeHttp.onGetDynamic("https://hanime1.me/") {
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://hanime1.me/",
                body = """<html><a id="user-modal-trigger" href="/user/7001">me</a></html>""".toByteArray(),
            )
        }
        val sameUidImport = plugin.authProvider.importCookies(mapOf("PHPSESSID" to "s2"))
        assertEquals("alice@example.com", sameUidImport.username)
        assertEquals("alice@example.com", plugin.authProvider.currentAuthState().username)

        // Importing cookies for a different UID drops alice's email and persists the new UID label.
        fakeHttp.onGetDynamic("https://hanime1.me/") {
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://hanime1.me/",
                body = """<html><a id="user-modal-trigger" href="/user/8002">me</a></html>""".toByteArray(),
            )
        }
        val otherUidImport = plugin.authProvider.importCookies(mapOf("PHPSESSID" to "s3"))
        assertEquals("UID 8002", otherUidImport.username)
        assertEquals("UID 8002", store.getUsername(SiteId.HANIME1))
        assertEquals("UID 8002", plugin.authProvider.currentAuthState().username)
    }

    @Test
    fun `hanime1 supports challenge verification, separates cf_clearance from account cookies, and verifies fallback page`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val plugin = HanimeSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)

        assertTrue(plugin.descriptor.hasCapability(SiteCapability.CHALLENGE_VERIFICATION))
        assertTrue(plugin.descriptor.networkProfile.useBrowserChallengeHtml)
        val mode = plugin.authProvider.mode as AuthMode.WebViewCookie
        assertEquals(setOf("hanime1_session"), mode.requiredCookies)
        assertFalse("cf_clearance" in mode.requiredCookies)

        // Having only cf_clearance (without a real session cookie) must never count as authenticated.
        store.saveCookies(SiteId.HANIME1, mapOf("cf_clearance" to "cf-only"))
        store.saveSecret(SiteId.HANIME1, "hanime_session_ok", "1")
        store.saveSecret(SiteId.HANIME1, "hanime_user_id", "4242")
        assertFalse(plugin.authProvider.currentAuthState().isAuthenticated)
        assertTrue(
            runCatching { plugin.authProvider.importCookies(mapOf("cf_clearance" to "cf-only")) }
                .exceptionOrNull() is SiteException.AuthRequired,
        )

        // Verified-page fallback rejects challenge HTML, anonymous pages, and foreign hosts,
        // and accepts an authenticated official page while keeping cf_clearance out of account cookies.
        store.clearSite(SiteId.HANIME1)
        val candidate = mapOf("hanime1_session" to "sess-99", "cf_clearance" to "cf-99")
        val challengeErr = runCatching {
            plugin.authProvider.importCookiesFromVerifiedPage(
                candidate,
                "https://hanime1.me/",
                "<html><title>Just a moment...</title></html>",
            )
        }.exceptionOrNull()
        assertTrue(challengeErr is SiteException.Forbidden && challengeErr.isChallenge)

        val anonErr = runCatching {
            plugin.authProvider.importCookiesFromVerifiedPage(candidate, "https://hanime1.me/", "<html><body>guest</body></html>")
        }.exceptionOrNull()
        assertTrue(anonErr is SiteException.AuthRequired)

        val foreignErr = runCatching {
            plugin.authProvider.importCookiesFromVerifiedPage(candidate, "https://evil.example/", """<a id="user-modal-trigger" href="/user/777">me</a>""")
        }.exceptionOrNull()
        assertTrue(foreignErr is SiteException.AuthRequired)

        val verified = plugin.authProvider.importCookiesFromVerifiedPage(
            candidate,
            "https://hanime1.me/",
            """<html><body><a id="user-modal-trigger" href="/user/777">me</a></body></html>""",
        )
        assertTrue(verified.isAuthenticated)
        assertEquals("UID 777", verified.username)
        assertEquals("sess-99", store.getCookies(SiteId.HANIME1)["hanime1_session"])
        assertNull(store.getCookies(SiteId.HANIME1)["cf_clearance"])

        // Credential login reuses the stored ChallengeSession's cf_clearance and browser UA.
        store.saveChallengeSession(
            SiteId.HANIME1,
            com.raven.app.core.sitespi.ChallengeSession(
                clearanceCookie = "cf-from-challenge",
                userAgent = "CustomWebViewUA/1.0",
                issuingOrigin = "https://hanime1.me/",
                secChUa = "\"Chromium\";v=\"130\"",
            ),
        )
        var loggedIn = false
        fakeHttp.onGetDynamic("https://hanime1.me/login") { req ->
            assertTrue(req.headers["Cookie"].orEmpty().contains("cf_clearance=cf-from-challenge"))
            assertEquals("CustomWebViewUA/1.0", req.headers["User-Agent"])
            assertEquals("\"Chromium\";v=\"130\"", req.headers["Sec-CH-UA"])
            if (!loggedIn) {
                SiteHttpResponse(200, req.url, body = """<form><input name="_token" value="tok_cf" /></form>""".toByteArray())
            } else {
                SiteHttpResponse(404, req.url, body = """<a id="user-modal-trigger" href="/user/888">me</a>""".toByteArray())
            }
        }
        fakeHttp.onPost("https://hanime1.me/login") { req ->
            loggedIn = true
            SiteHttpResponse(
                200,
                req.url,
                headers = mapOf("Set-Cookie" to listOf("hanime1_session=s_cf; Path=/")),
                body = "ok".toByteArray(),
            )
        }
        val authed = plugin.authProvider.loginWithCredentials("user@hanime.test", "pw")
        assertTrue(authed.isAuthenticated)
        assertEquals("s_cf", store.getCookies(SiteId.HANIME1)["hanime1_session"])
        assertNull(store.getCookies(SiteId.HANIME1)["cf_clearance"])
    }
}
