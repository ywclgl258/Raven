package com.raven.app.sites.video

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.suspendRunCatching
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class R34vAccountTest {
    @Test
    fun `private list server errors preserve cookies and a late rejection cannot expire a new login`() = runTest {
        val http = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val plugin = R34vSitePlugin(http, store)
        val url = "https://rule34video.com/my/favourites/videos/"
        fun signIn(name: String) {
            store.replaceCookies(plugin.id, mapOf("PHPSESSID" to "fixture-$name"))
            store.saveUsername(plugin.id, name)
        }
        suspend fun read() = suspendRunCatching {
            plugin.feedSource.loadFeed(FeedRequest(plugin.id, section = "favorites"))
        }.exceptionOrNull()
        signIn("A")
        val original = plugin.authProvider.currentAuthState()
        http.onGet(url, 500, """<form id="login_username"></form>""")
        assertTrue(read() is SiteException.Network)
        assertEquals(original, plugin.authProvider.currentAuthState())
        http.onGetDynamic(url) {
            signIn("B")
            SiteHttpResponse(401, it.url)
        }
        assertTrue(read() is SiteException.Cancelled)
        assertEquals("B", plugin.authProvider.currentAuthState().username)
        assertFalse(store.sessionExpired(plugin.id))
        http.onGet(url, 401)
        assertTrue(read() is SiteException.AuthRequired)
        assertTrue(plugin.authProvider.currentAuthState().sessionExpired)
        assertFalse(store.hasSession(plugin.id))
    }

    @Test
    fun `r34v form auth persists PHPSESSID and logout isolates site`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        store.saveBearerToken(SiteId.IWARA, "iwara-jwt-keep")

        fakeHttp.onGet(
            "https://rule34video.com/login/",
            body = """<form><input name="remember_me_csrf_token" value="csrf_abc123" /></form>""",
            headers = mapOf("Set-Cookie" to listOf("kt_rt_popunder=1; Path=/")),
        )
        fakeHttp.onPost("https://rule34video.com/login/") { req ->
            val formBody = String(req.body ?: ByteArray(0), Charsets.UTF_8)
            assertTrue(formBody.contains("remember_me_csrf_token=csrf_abc123"))
            assertTrue(formBody.contains("username=alice"))
            assertTrue(formBody.contains("action=login"))
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://rule34video.com/",
                headers = mapOf("Set-Cookie" to listOf("PHPSESSID=sess_xyz; Path=/; HttpOnly")),
                body = """<html><body><a href="/logout/">Logout</a></body></html>""".toByteArray(),
            )
        }

        val plugin = R34vSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        assertEquals(AuthMode.FormCredentials, plugin.authProvider.mode)
        assertFalse(plugin.authProvider.currentAuthState().isAuthenticated)

        val state = plugin.authProvider.loginWithCredentials("alice", "secret99")
        assertTrue(state.isAuthenticated)
        assertEquals("alice", state.username)
        assertEquals("sess_xyz", store.getCookies(SiteId.R34V)["PHPSESSID"])

        plugin.authProvider.logout()
        assertFalse(plugin.authProvider.currentAuthState().isAuthenticated)
        assertEquals("iwara-jwt-keep", store.getBearerToken(SiteId.IWARA))
    }

    @Test
    fun `r34v verifies isolated 302 PHPSESSID and parses absolute top-characters works directory`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()

        fakeHttp.onGet(
            "https://rule34video.com/login/",
            body = """<form><input name="remember_me_csrf_token" value="csrf_302" /></form>""",
            headers = mapOf("Set-Cookie" to listOf("PHPSESSID=guest_before_login; Path=/")),
        )
        fakeHttp.onPost("https://rule34video.com/login/") {
            assertFalse(it.followRedirects)
            SiteHttpResponse(
                code = 302, finalUrl = it.url,
                headers = mapOf("Set-Cookie" to listOf("PHPSESSID=authed_302_session; Path=/")),
            )
        }
        fakeHttp.onGetDynamic("https://rule34video.com/") {
            assertTrue(it.headers["Cookie"].orEmpty().contains("PHPSESSID=authed_302_session"))
            assertTrue(store.getCookies(SiteId.R34V).isEmpty())
            SiteHttpResponse(200, it.url, body = """<a href="/logout/">Logout</a>""".toByteArray())
        }
        fakeHttp.onGet(
            "https://rule34video.com/top-characters/",
            body = """
                <html><body>
                <a href="https://rule34video.com/top-characters/overwatch/">Overwatch</a>
                <a href="/top-characters/genshin-impact/">All 123</a>
                <a href="/top-characters/nier-automata/">NieR:Automata</a>
                </body></html>
            """.trimIndent(),
        )

        val plugin = R34vSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        val auth = plugin.authProvider.loginWithCredentials("alice", "pw")
        assertTrue(auth.isAuthenticated)
        assertEquals("authed_302_session", store.getCookies(SiteId.R34V)["PHPSESSID"])

        val works = plugin.directorySource.loadDirectory("works")
        assertEquals(listOf("overwatch", "nier-automata"), works.map { it.id })
    }

    @Test
    fun `r34v account switch replaces old cookie bucket and failed login restores prior session`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        store.replaceCookies(
            SiteId.R34V,
            mapOf("PHPSESSID" to "sess_old_a", "legacy_pref" to "stale_a", "cf_clearance" to "cf_keep"),
        )
        store.saveUsername(SiteId.R34V, "alice")

        fakeHttp.onGetDynamic("https://rule34video.com/login/") { req ->
            val cookieHeader = req.headers["Cookie"].orEmpty()
            assertFalse("Old PHPSESSID must not be sent to CSRF GET", cookieHeader.contains("sess_old_a"))
            assertTrue(cookieHeader.contains("cf_clearance=cf_keep"))
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                headers = mapOf("Set-Cookie" to listOf("guest_tok=g1; Path=/")),
                body = """<form><input name="remember_me_csrf_token" value="csrf_sw" /></form>""".toByteArray(),
            )
        }
        fakeHttp.onPost("https://rule34video.com/login/") { req ->
            val cookieHeader = req.headers["Cookie"].orEmpty()
            assertFalse("Old PHPSESSID must not be sent to login POST", cookieHeader.contains("sess_old_a"))
            assertTrue(cookieHeader.contains("guest_tok=g1"))
            // Failed login without PHPSESSID must reject and restore old account bucket.
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://rule34video.com/",
                body = """<html><body>Welcome guest</body></html>""".toByteArray(),
            )
        }

        val plugin = R34vSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)
        try {
            plugin.authProvider.loginWithCredentials("bob", "wrong")
            fail("Expected SiteException.AuthRequired when PHPSESSID is absent")
        } catch (_: SiteException.AuthRequired) {
            // expected
        }
        assertEquals(
            mapOf("PHPSESSID" to "sess_old_a", "legacy_pref" to "stale_a", "cf_clearance" to "cf_keep"),
            store.getCookies(SiteId.R34V),
        )
        assertEquals("alice", store.getUsername(SiteId.R34V))

        // Returning the unchanged PHPSESSID without a logout marker proving login must also reject.
        fakeHttp.onPost("https://rule34video.com/login/") {
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://rule34video.com/",
                headers = mapOf("Set-Cookie" to listOf("PHPSESSID=sess_old_a; Path=/")),
                body = """<html><body>No logout proof</body></html>""".toByteArray(),
            )
        }
        try {
            plugin.authProvider.loginWithCredentials("bob", "wrong")
            fail("Expected SiteException.AuthRequired when PHPSESSID is unchanged without logout proof")
        } catch (_: SiteException.AuthRequired) {
            // expected
        }
        assertEquals("sess_old_a", store.getCookies(SiteId.R34V)["PHPSESSID"])
        assertEquals("alice", store.getUsername(SiteId.R34V))

        // Successful switch replaces the old bucket cleanly without retaining legacy_pref.
        fakeHttp.onPost("https://rule34video.com/login/") {
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://rule34video.com/",
                headers = mapOf("Set-Cookie" to listOf("PHPSESSID=sess_new_b; Path=/")),
                body = """<html><body><a href="/logout/">Logout</a></body></html>""".toByteArray(),
            )
        }
        val bobState = plugin.authProvider.loginWithCredentials("bob", "right")
        assertTrue(bobState.isAuthenticated)
        assertEquals("bob", bobState.username)
        assertEquals(mapOf("PHPSESSID" to "sess_new_b"), store.getCookies(SiteId.R34V))
        assertEquals("bob", store.getUsername(SiteId.R34V))
        assertEquals("bob", plugin.authProvider.currentAuthState().username)
    }

    @Test
    fun `r34v distinguishes rate limits and 403 blocks from genuine login walls`() = runTest {
        val fakeHttp = FakeHttpClientAdapter()
        val store = InMemorySiteSessionStore()
        val plugin = R34vSitePlugin(fakeHttp, store, rateLimitBackoffMs = 0L)

        // 1. HTTP 429 must throw RateLimited with route-switch guidance (never AuthRequired).
        fakeHttp.onGetDynamic("https://rule34video.com/latest-updates/") { req ->
            SiteHttpResponse(
                code = 429,
                finalUrl = req.url,
                headers = mapOf("Retry-After" to listOf("25")),
                body = "Too Many Requests".toByteArray(),
            )
        }
        val err429 = runCatching { plugin.feedSource.loadFeed(FeedRequest(SiteId.R34V)) }.exceptionOrNull()
        assertTrue("Expected RateLimited on 429, got $err429", err429 is SiteException.RateLimited)
        assertEquals(25L, (err429 as SiteException.RateLimited).retryAfterSeconds)
        assertTrue(err429.message.contains("限流"))
        assertTrue(err429.message.contains("路线") || err429.message.contains("节点"))

        // 2. HTTP 200 soft rate-limit page WITH global header login modal (`id="login_username"`)
        // must throw RateLimited rather than AuthRequired — both before and after login.
        val softRateLimitWithHeaderModal = """
            <html>
            <head><title>Error 1015 - You are being rate limited</title></head>
            <body>
                <header><div class="popup"><form><input id="login_username" name="username" /></form></div></header>
                <main><h1>You are being rate limited</h1><p>Too many requests from your IP.</p></main>
            </body>
            </html>
        """.trimIndent()
        fakeHttp.onGetDynamic("https://rule34video.com/latest-updates/") { req ->
            SiteHttpResponse(code = 200, finalUrl = req.url, body = softRateLimitWithHeaderModal.toByteArray())
        }
        val softGuestErr = runCatching { plugin.feedSource.loadFeed(FeedRequest(SiteId.R34V)) }.exceptionOrNull()
        assertTrue("Guest soft rate limit must be RateLimited, got $softGuestErr", softGuestErr is SiteException.RateLimited)
        val softGuestMsg = (softGuestErr as SiteException.RateLimited).message
        assertTrue(softGuestMsg.contains("限流"))
        assertTrue(softGuestMsg.contains("路线") || softGuestMsg.contains("节点"))

        // Signed-in session hitting the same rate-limit page still reports RateLimited cleanly.
        store.storeSessionSnapshot(
            siteId = SiteId.R34V,
            cookies = mapOf("PHPSESSID" to "authed_sess"),
            secrets = mapOf("r34v_logged_in" to "1"),
        )
        val softAuthedErr = runCatching { plugin.feedSource.loadFeed(FeedRequest(SiteId.R34V)) }.exceptionOrNull()
        assertTrue("Authed soft rate limit must be RateLimited, got $softAuthedErr", softAuthedErr is SiteException.RateLimited)

        // 3. HTTP 403 rate-limit page maps to RateLimited; plain 403 maps to Forbidden (not AuthRequired).
        fakeHttp.onGetDynamic("https://rule34video.com/video/4031/demo/") { req ->
            SiteHttpResponse(
                code = 403,
                finalUrl = req.url,
                body = "<html><body><h1>Error 1015</h1><p>You are being rate limited</p></body></html>".toByteArray(),
            )
        }
        val detail403Rate = runCatching { plugin.videoSource.loadVideoDetail("https://rule34video.com/video/4031/demo/") }.exceptionOrNull()
        assertTrue("403 rate-limit body must map to RateLimited, got $detail403Rate", detail403Rate is SiteException.RateLimited)

        fakeHttp.onGetDynamic("https://rule34video.com/video/4032/demo/") { req ->
            SiteHttpResponse(code = 403, finalUrl = req.url, body = "<html><body>Forbidden</body></html>".toByteArray())
        }
        val detail403Plain = runCatching { plugin.videoSource.loadVideoDetail("https://rule34video.com/video/4032/demo/") }.exceptionOrNull()
        assertTrue("Plain 403 must map to Forbidden, got $detail403Plain", detail403Plain is SiteException.Forbidden)
        assertFalse((detail403Plain as SiteException.Forbidden).isChallenge)

        // 4. Blank 200 response (dropped by rate limiter) must map to RateLimited, not AuthRequired.
        fakeHttp.onGetDynamic("https://rule34video.com/video/4033/demo/") { req ->
            SiteHttpResponse(code = 200, finalUrl = req.url, body = ByteArray(0))
        }
        val blankErr = runCatching { plugin.videoSource.loadVideoDetail("https://rule34video.com/video/4033/demo/") }.exceptionOrNull()
        assertTrue("Blank 200 must map to RateLimited, got $blankErr", blankErr is SiteException.RateLimited)

        // 5. Genuine login redirect or explicit members-only login wall still maps to AuthRequired.
        fakeHttp.onGetDynamic("https://rule34video.com/for-you/") {
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://rule34video.com/login/",
                body = """<html><head><title>Log in</title></head><body><form><input id="login_username" /></form></body></html>""".toByteArray(),
            )
        }
        val loginRedirectErr = runCatching {
            plugin.feedSource.loadFeed(FeedRequest(SiteId.R34V, section = "foryou"))
        }.exceptionOrNull()
        assertTrue("Login redirect must map to AuthRequired, got $loginRedirectErr", loginRedirectErr is SiteException.AuthRequired)

        fakeHttp.onGetDynamic("https://rule34video.com/video/4034/private/") { req ->
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                body = """
                    <html><body>
                    <header><div class="popup"><form><input id="login_username" /></form></div></header>
                    <main><p>This is a private video. Please log in to watch.</p></main>
                    </body></html>
                """.trimIndent().toByteArray(),
            )
        }
        val privateDetailErr = runCatching {
            plugin.videoSource.loadVideoDetail("https://rule34video.com/video/4034/private/")
        }.exceptionOrNull()
        assertTrue("Private video login prompt must map to AuthRequired, got $privateDetailErr", privateDetailErr is SiteException.AuthRequired)

        // 6. Rate-limit error returned during login POST maps to RateLimited rather than AuthRequired.
        fakeHttp.onGetDynamic("https://rule34video.com/login/") { req ->
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                body = """<form><input name="remember_me_csrf_token" value="tok_rl" /></form>""".toByteArray(),
            )
        }
        fakeHttp.onPost("https://rule34video.com/login/") { req ->
            SiteHttpResponse(
                code = 200,
                finalUrl = req.url,
                body = """<html><body><div class="generic-error">Too many requests, please slow down.</div></body></html>""".toByteArray(),
            )
        }
        val loginRateErr = runCatching { plugin.authProvider.loginWithCredentials("alice", "pw") }.exceptionOrNull()
        assertTrue("Login POST rate limit must map to RateLimited, got $loginRateErr", loginRateErr is SiteException.RateLimited)
    }
}
