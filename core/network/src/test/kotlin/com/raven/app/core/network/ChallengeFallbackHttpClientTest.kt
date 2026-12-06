package com.raven.app.core.network

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.ChallengeHtmlFetch
import com.raven.app.core.sitespi.ChallengeHtmlTransport
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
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
        override suspend fun fetchPage(siteId: SiteId, url: String): ChallengeHtmlFetch? {
            calls += url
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
    fun `non page requests do not use the browser fallback`() = runTest {
        val transport = RecordingTransport(ChallengeHtmlFetch(200, "https://$host/album/a", "browser-html"))
        val result = client(RecordingDelegate(challengeResponse()), storeWithSession(), transport)
            .execute(request(kind = SiteRequestKind.API))

        assertEquals(403, result.code)
        assertEquals(emptyList<String>(), transport.calls)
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
    fun `currentRouteKey is delegated`() {
        val delegate = RecordingDelegate(SiteHttpResponse(code = 200, finalUrl = origin))
        assertEquals("route-2", client(delegate, InMemorySiteSessionStore(), null).currentRouteKey(listOf("a", "b")))
    }
}
