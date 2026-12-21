package com.raven.app.core.network

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.ChallengeBrowserRequest
import com.raven.app.core.sitespi.ChallengeHtmlFetch
import com.raven.app.core.sitespi.ChallengeHtmlTransport
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ChallengeFallbackHttpClientTest {

    private val site = SiteId("challenge-test")
    private val host = "challenge.example.test"
    private val origin = "https://$host/"

    private val plugin = object : SitePlugin {
        override val descriptor = SiteDescriptor(
            id = site,
            displayName = "ChallengeTest",
            primaryKind = MediaKind.PHOTO,
            defaultHost = host,
            capabilities = setOf(SiteCapability.CHALLENGE_VERIFICATION),
            networkProfile = SiteNetworkProfile(mediaDomains = setOf("img.challenge.example.test"), useBrowserChallengeHtml = true),
        )
    }

    private class RecordingDelegate(var response: SiteHttpResponse) : HttpClientAdapter {
        val requests = mutableListOf<SiteHttpRequest>()
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            requests += request
            return response
        }

        override fun currentRouteKey(urls: List<String>): String = "route-${urls.size}"
    }

    private class RecordingTransport(var fetch: ChallengeHtmlFetch?) : ChallengeHtmlTransport {
        val calls = mutableListOf<String>()
        val requests = mutableListOf<ChallengeBrowserRequest>()
        override suspend fun fetchPage(siteId: SiteId, url: String): ChallengeHtmlFetch? {
            calls += url
            return fetch
        }

        override suspend fun fetch(request: ChallengeBrowserRequest): ChallengeHtmlFetch? {
            requests += request
            calls += request.url
            return fetch
        }
    }

    private fun challengeResponse() = SiteHttpResponse(
        code = 403,
        finalUrl = "https://$host/album/a",
        headers = mapOf("cf-mitigated" to listOf("challenge")),
    )

    private fun client(
        delegate: RecordingDelegate,
        store: InMemorySiteSessionStore,
        transport: RecordingTransport?,
    ) = ChallengeFallbackHttpClient(
        delegate = delegate,
        sessionStore = store,
        siteRegistryProvider = { SiteRegistry(listOf(plugin)) },
        transportProvider = { transport },
    )

    private fun request(
        url: String = "https://$host/album/a",
        kind: SiteRequestKind = SiteRequestKind.PAGE,
        method: SiteHttpMethod = SiteHttpMethod.GET,
    ) = SiteHttpRequest(url = url, siteId = site, kind = kind, method = method)

    private fun storeWithSession(sessionOrigin: String = origin): InMemorySiteSessionStore =
        InMemorySiteSessionStore().apply {
            saveChallengeSession(site, ChallengeSession(clearanceCookie = "cf", userAgent = "ua", issuingOrigin = sessionOrigin))
        }

    @Test
    fun `non challenge response never invokes transport`() = runTest {
        val delegate = RecordingDelegate(SiteHttpResponse(code = 200, finalUrl = "https://$host/album/a", body = "ok".toByteArray()))
        val transport = RecordingTransport(ChallengeHtmlFetch(200, "https://$host/album/a", "browser"))
        val result = client(delegate, storeWithSession(), transport).execute(request())

        assertEquals("ok", result.bodyText())
        assertEquals(emptyList<String>(), transport.calls)
    }

    @Test
    fun `challenge falls back to browser only with a valid user session`() = runTest {
        val transport = RecordingTransport(ChallengeHtmlFetch(200, "https://$host/album/a", "browser-html"))
        val withSession = client(RecordingDelegate(challengeResponse()), storeWithSession(), transport)
        val fallback = withSession.execute(request())

        assertEquals(200, fallback.code)
        assertEquals("browser-html", fallback.bodyText())
        assertEquals(listOf("https://$host/album/a"), transport.calls)

        val noSession = RecordingTransport(ChallengeHtmlFetch(200, "https://$host/album/a", "browser-html"))
        val withoutSession = client(RecordingDelegate(challengeResponse()), InMemorySiteSessionStore(), noSession)
        assertEquals(403, withoutSession.execute(request()).code)
        assertEquals(emptyList<String>(), noSession.calls)
    }

    @Test
    fun isolatedProbeWithoutEpochCannotRevokePublicClearance() = runTest {
        val store = storeWithSession()
        val clearance = store.getChallengeSession(site)
        val challengeEpoch = store.challengeEpoch(site)
        val delegate = RecordingDelegate(challengeResponse())
        val transport = RecordingTransport(ChallengeHtmlFetch(200, origin, "browser"))
        val client = client(delegate, store, transport)
        val probe = request(url = origin + "login").copy(sessionScope = RequestSessionScope.ISOLATED)
        assertNull(probe.authEpoch)
        assertEquals(403, client.execute(probe).code)
        assertEquals(listOf(probe), delegate.requests)
        assertEquals(emptyList<String>(), transport.calls)
        assertEquals(clearance, store.getChallengeSession(site))
        assertEquals(challengeEpoch, store.challengeEpoch(site))
        assertEquals("browser", client.execute(request()).bodyText())
        assertEquals(listOf(request().url), transport.calls)
    }

    @Test
    fun epochBoundPagesNeverUseBrowserEvenWhenPreferred() = runTest {
        for (preferBrowser in listOf(false, true)) {
            val store = storeWithSession()
            val delegate = RecordingDelegate(challengeResponse())
            val transport = RecordingTransport(ChallengeHtmlFetch(200, origin, "browser"))
            val client = client(delegate, store, transport)
            if (preferBrowser) assertEquals(200, client.execute(request()).code)
            val privatePage = request(url = "${origin}user/111/saves").copy(authEpoch = store.authEpoch(site), allowCache = false)
            assertEquals(403, client.execute(privatePage).code)
            assertEquals(privatePage, delegate.requests.last())
            assertEquals(if (preferBrowser) listOf(request().url) else emptyList<String>(), transport.calls)
            assertNotNull(store.getChallengeSession(site))
            assertEquals(1L, store.challengeEpoch(site))
            assertEquals("browser", client.execute(request()).bodyText())
            assertEquals(if (preferBrowser) 2 else 1, transport.calls.size)
        }
    }

    @Test
    fun `non page requests do not use the browser fallback`() = runTest {
        val transport = RecordingTransport(ChallengeHtmlFetch(200, "https://$host/album/a", "browser-html"))
        val result = client(RecordingDelegate(challengeResponse()), storeWithSession(), transport)
            .execute(request(kind = SiteRequestKind.API))

        assertEquals(403, result.code)
        assertEquals(emptyList<String>(), transport.calls)
    }

    @Test
    fun `verified browser channel is preferred on later requests`() = runTest {
        val delegate = RecordingDelegate(challengeResponse())
        val transport = RecordingTransport(ChallengeHtmlFetch(200, "https://$host/album/a", "browser-html"))
        val client = client(delegate, storeWithSession(), transport)

        client.execute(request())
        client.execute(request())

        assertEquals(1, delegate.requests.size)
        assertEquals(2, transport.calls.size)
    }

    @Test
    fun `preferred browser channel returning challenge clears preference and session`() = runTest {
        val store = storeWithSession()
        val delegate = RecordingDelegate(challengeResponse())
        val transport = RecordingTransport(ChallengeHtmlFetch(200, "https://$host/album/a", "browser-html"))
        val client = client(delegate, store, transport)
        client.execute(request())

        transport.fetch = ChallengeHtmlFetch(403, "https://$host/album/a", "<title>Just a moment...</title>")
        assertEquals(403, client.execute(request()).code)
        assertNull(store.getChallengeSession(site))
    }

    @Test
    fun accountPostDoesNotUseBrowserEvenWhenTheApiSupportsFallback() = runTest {
        val apiPlugin = object : SitePlugin {
            override val descriptor = plugin.descriptor.copy(
                networkProfile = plugin.descriptor.networkProfile.copy(useBrowserChallengeApi = true),
            )
        }
        val native = RecordingDelegate(challengeResponse())
        val browser = RecordingTransport(ChallengeHtmlFetch(200, "https://$host/api/x", "{}"))
        val store = storeWithSession()
        val client = ChallengeFallbackHttpClient(native, store, { SiteRegistry(listOf(apiPlugin)) }, { browser })
        val post = SiteHttpRequest(
            url = "https://$host/api/x", siteId = site, method = SiteHttpMethod.POST, kind = SiteRequestKind.API,
            allowRetry = false, followRedirects = false, authEpoch = store.authEpoch(site),
        )
        assertEquals(403, client.execute(post).code)
        assertEquals(listOf(post), native.requests)
        assertEquals(0, browser.calls.size)
    }

    @Test
    fun `api opt in routes post through browser without dom expansion`() = runTest {
        val apiPlugin = object : SitePlugin {
            override val descriptor = plugin.descriptor.copy(
                networkProfile = plugin.descriptor.networkProfile.copy(useBrowserChallengeApi = true),
            )
        }
        val transport = RecordingTransport(ChallengeHtmlFetch(200, "https://$host/api/x", "{}"))
        val client = ChallengeFallbackHttpClient(
            delegate = RecordingDelegate(challengeResponse()),
            sessionStore = storeWithSession(),
            siteRegistryProvider = { SiteRegistry(listOf(apiPlugin)) },
            transportProvider = { transport },
        )
        val result = client.execute(
            SiteHttpRequest(
                url = "https://$host/api/x",
                siteId = site,
                kind = SiteRequestKind.API,
                method = SiteHttpMethod.POST,
                body = "{\"a\":1}".toByteArray(),
                contentType = "application/json",
            ),
        )

        assertEquals(200, result.code)
        val sent = transport.requests.single()
        assertEquals(SiteHttpMethod.POST, sent.method)
        assertEquals("{\"a\":1}", sent.body)
        assertEquals("application/json", sent.contentType)
        assertEquals(false, sent.expandDom)
    }

    @Test
    fun preferredBrowserNeverReplaysOneShotOrCredentialBearingRequests() = runTest {
        for (restricted in listOf(
            request().copy(allowRetry = false),
            request().copy(followRedirects = false),
            request().copy(headers = mapOf("X-Api-Key" to "fixture")),
        )) {
            val store = storeWithSession()
            val native = RecordingDelegate(challengeResponse())
            val browser = RecordingTransport(ChallengeHtmlFetch(200, origin, "browser"))
            val client = client(native, store, browser)
            assertEquals(200, client.execute(request()).code)
            assertEquals(403, client.execute(restricted).code)
            assertEquals(2, native.requests.size)
            assertEquals(1, browser.calls.size)
        }
    }

    @Test
    fun unavailablePreferredBrowserFallsBackOnlyOnce() = runTest {
        val store = storeWithSession()
        val native = RecordingDelegate(challengeResponse())
        val browser = RecordingTransport(ChallengeHtmlFetch(200, origin, "browser"))
        val client = client(native, store, browser)
        assertEquals(200, client.execute(request()).code)
        browser.fetch = null
        assertEquals(403, client.execute(request()).code)
        assertEquals(2, browser.calls.size)
        assertEquals(2, native.requests.size)
        assertNull(store.getChallengeSession(site))
    }

    @Test
    fun inFlightSessionReplacementPreventsBrowserRetry() = runTest {
        val store = storeWithSession()
        val native = object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                store.saveChallengeSession(site, ChallengeSession(
                    clearanceCookie = "replacement", userAgent = "ua", issuingOrigin = origin,
                ))
                return challengeResponse()
            }
        }
        val browser = RecordingTransport(ChallengeHtmlFetch(200, origin, "browser"))
        val client = ChallengeFallbackHttpClient(native, store, { SiteRegistry(listOf(plugin)) }, { browser })
        assertEquals(403, client.execute(request()).code)
        assertEquals("replacement", store.getChallengeSession(site)?.clearanceCookie)
        assertEquals(0, browser.calls.size)
    }

    @Test
    fun `same origin challenge lazily clears the stale session`() = runTest {
        val store = storeWithSession()
        client(RecordingDelegate(challengeResponse()), store, transport = null).execute(request())

        assertNull(store.getChallengeSession(site))
        assertEquals(2L, store.challengeEpoch(site))
    }

    @Test
    fun `challenge from another host keeps the session`() = runTest {
        val store = storeWithSession()
        val other = SiteHttpResponse(
            code = 403,
            finalUrl = "https://img.challenge.example.test/pic/a/b/md.avif",
            headers = mapOf("cf-mitigated" to listOf("challenge")),
        )
        client(RecordingDelegate(other), store, transport = null)
            .execute(request(url = "https://img.challenge.example.test/pic/a/b/md.avif"))

        assertNotNull(store.getChallengeSession(site))
        assertEquals(1L, store.challengeEpoch(site))
    }

    @Test
    fun `browser fallback returning challenge still clears stale session`() = runTest {
        val store = storeWithSession()
        val transport = RecordingTransport(ChallengeHtmlFetch(403, "https://$host/album/a", "<html><title>Just a moment...</title></html>"))
        val result = client(RecordingDelegate(challengeResponse()), store, transport).execute(request())

        assertEquals(403, result.code)
        assertNull(store.getChallengeSession(site))
        assertEquals(2L, store.challengeEpoch(site))
    }

    @Test
    fun `http 200 json mentioning challenge markers preserves the valid session`() = runTest {
        val store = storeWithSession()
        val delegate = RecordingDelegate(
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://$host/api/list",
                headers = mapOf("Content-Type" to listOf("application/json")),
                body = """{"message":"Just a moment","cf-mitigated":"challenge","html":"challenge-platform"}""".toByteArray(),
            ),
        )
        val transport = RecordingTransport(ChallengeHtmlFetch(200, "https://$host/api/list", "browser"))
        val result = client(delegate, store, transport).execute(request(kind = SiteRequestKind.API))

        assertEquals(200, result.code)
        assertNotNull(store.getChallengeSession(site))
        assertEquals(emptyList<String>(), transport.calls)
    }

    @Test
    fun `http 200 html with real content and passive challenge script preserves the session`() = runTest {
        val store = storeWithSession()
        val body = """
            <html><head><title>Just a moment...</title></head>
            <body><article class="entry-title">Real page</article>
            <script src="/cdn-cgi/challenge-platform/scripts/jsd/main.js"></script></body></html>
        """.trimIndent()
        val delegate = RecordingDelegate(
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://$host/album/a",
                headers = mapOf("Content-Type" to listOf("text/html")),
                body = body.toByteArray(),
            ),
        )
        val transport = RecordingTransport(ChallengeHtmlFetch(200, "https://$host/album/a", "browser"))
        val result = client(delegate, store, transport).execute(request())

        assertEquals(200, result.code)
        assertNotNull(store.getChallengeSession(site))
        assertEquals(emptyList<String>(), transport.calls)
    }

    @Test
    fun `binary media responses are not decoded as challenge text`() = runTest {
        val store = storeWithSession()
        val body = "<html><title>Just a moment...</title></html>"
        val delegate = RecordingDelegate(
            SiteHttpResponse(code = 200, finalUrl = "https://$host/media/1", body = body.toByteArray()),
        )
        val transport = RecordingTransport(ChallengeHtmlFetch(200, "https://$host/media/1", "browser"))
        val result = client(delegate, store, transport).execute(request(url = "https://$host/media/1", kind = SiteRequestKind.MEDIA))

        assertEquals(200, result.code)
        assertEquals(body, result.bodyText())
        assertNotNull(store.getChallengeSession(site))
        assertEquals(emptyList<String>(), transport.calls)
    }

    @Test
    fun `http 200 html challenge still falls back to the browser`() = runTest {
        val store = storeWithSession()
        val delegate = RecordingDelegate(
            SiteHttpResponse(
                code = 200,
                finalUrl = "https://$host/album/a",
                headers = mapOf("Content-Type" to listOf("text/html")),
                body = "<html><head><title>Just a moment...</title></head></html>".toByteArray(),
            ),
        )
        val transport = RecordingTransport(ChallengeHtmlFetch(200, "https://$host/album/a", "browser"))
        val result = client(delegate, store, transport).execute(request())

        assertEquals(200, result.code)
        assertEquals("browser", result.bodyText())
        assertEquals(listOf("https://$host/album/a"), transport.calls)
        assertNotNull(store.getChallengeSession(site))
    }

    @Test
    fun `currentRouteKey is delegated`() {
        val delegate = RecordingDelegate(SiteHttpResponse(code = 200, finalUrl = origin))
        assertEquals("route-2", client(delegate, InMemorySiteSessionStore(), null).currentRouteKey(listOf("a", "b")))
    }
}
