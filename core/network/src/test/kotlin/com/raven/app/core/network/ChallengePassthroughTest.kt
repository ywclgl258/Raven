package com.raven.app.core.network

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChallengePassthroughTest {

    private fun testPlugin(
        id: SiteId,
        host: String,
        mediaHost: String,
        supportsChallenge: Boolean,
    ): SitePlugin = object : SitePlugin {
        override val descriptor = SiteDescriptor(
            id = id,
            displayName = id.value,
            shortName = id.value,
            primaryKind = MediaKind.PHOTO,
            defaultHost = host,
            capabilities = buildSet {
                add(SiteCapability.FEED)
                if (supportsChallenge) add(SiteCapability.CHALLENGE_VERIFICATION)
            },
            networkProfile = SiteNetworkProfile(
                userAgent = "DefaultRavenUA",
                mediaDomains = setOf(mediaHost),
            ),
        )
    }

    @Test
    fun challengeSessionAttachesOnlyClearanceCookieAndUaOnDeclaredSiteAndMediaHosts() {
        val server = MockWebServer()
        server.start()
        try {
            val host = server.hostName
            val challengeSiteId = SiteId("testchallenge")
            val normalSiteId = SiteId("testnormal")
            val registry = SiteRegistry(
                listOf(
                    testPlugin(challengeSiteId, host = "origin.example", mediaHost = host, supportsChallenge = true),
                    testPlugin(normalSiteId, host = "normal.example", mediaHost = host, supportsChallenge = false),
                ),
            )
            val store = InMemorySiteSessionStore().apply {
                saveChallengeSession(
                    challengeSiteId,
                    ChallengeSession(clearanceCookie = "clear-123", userAgent = "ExactWebViewUA/1.0", updatedAt = 1L),
                )
                saveChallengeSession(
                    normalSiteId,
                    ChallengeSession(clearanceCookie = "should-not-send", userAgent = "OtherUA", updatedAt = 1L),
                )
            }

            val imageClient = OkHttpClient.Builder()
                .addInterceptor(SiteRequestHeaderInterceptor(SiteRequestKind.IMAGE, { registry }, { store }))
                .addNetworkInterceptor(CrossHostCredentialGuardInterceptor { registry })
                .build()

            // 1. Challenge-capable site hitting its media host receives ONLY cf_clearance + matching UA,
            //    and any accidental Authorization / account cookie is scrubbed by CrossHostCredentialGuardInterceptor.
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            val req1 = Request.Builder()
                .url(server.url("/pic/1/md.avif"))
                .header("Authorization", "Bearer leaked-secret")
                .header("Cookie", "session_id=account-secret")
                .tag(
                    SiteRequestTag::class.java,
                    SiteRequestTag(
                        siteId = challengeSiteId,
                        siteRequest = SiteHttpRequest(
                            url = server.url("/pic/1/md.avif").toString(),
                            siteId = challengeSiteId,
                            kind = SiteRequestKind.IMAGE,
                        ),
                    ),
                )
                .build()
            imageClient.newCall(req1).execute().close()
            val recorded1 = server.takeRequest()
            assertEquals("ExactWebViewUA/1.0", recorded1.getHeader("User-Agent"))
            assertEquals("cf_clearance=clear-123", recorded1.getHeader("Cookie"))
            assertNull(recorded1.getHeader("Authorization"))

            // 2. Site WITHOUT CHALLENGE_VERIFICATION never receives cf_clearance on its media host.
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            val req2 = Request.Builder()
                .url(server.url("/pic/2/md.avif"))
                .tag(
                    SiteRequestTag::class.java,
                    SiteRequestTag(
                        siteId = normalSiteId,
                        siteRequest = SiteHttpRequest(
                            url = server.url("/pic/2/md.avif").toString(),
                            siteId = normalSiteId,
                            kind = SiteRequestKind.IMAGE,
                        ),
                    ),
                )
                .build()
            imageClient.newCall(req2).execute().close()
            val recorded2 = server.takeRequest()
            assertEquals("DefaultRavenUA", recorded2.getHeader("User-Agent"))
            assertNull(recorded2.getHeader("Cookie"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun pageNoCookieNoRetryClientStillDeliversChallengeClearanceAndWebViewUa() {
        val server = MockWebServer()
        server.start()
        try {
            val host = server.hostName
            val challengeSiteId = SiteId("testchallenge")
            val registry = SiteRegistry(
                listOf(testPlugin(challengeSiteId, host = host, mediaHost = "img.example", supportsChallenge = true)),
            )
            val store = InMemorySiteSessionStore().apply {
                saveChallengeSession(
                    challengeSiteId,
                    ChallengeSession(clearanceCookie = "page-clear-777", userAgent = "ExactWebViewUA/2.0", updatedAt = 1L),
                )
            }
            val pool = RavenOkHttpPool(
                cacheDir = null,
                connectionPool = ConnectionPool(),
                dispatcher = Dispatcher(),
                dns = Dns.SYSTEM,
                proxySelector = SystemProxySelector(),
                cookieJar = SiteCookieJar(store, { registry }),
                mediaRedirectCache = MediaRedirectCache(eligible = { false }),
                peerTracker = PeerTracker(),
                siteRegistryProvider = { registry },
                sessionStoreProvider = { store },
            )

            // Exact request flags used by CosersloveSitePlugin: allowCookies=false, allowRetry=false, followRedirects=true
            val siteRequest = SiteHttpRequest(
                url = server.url("/album/11111111-1111-4111-8111-111111111111").toString(),
                siteId = challengeSiteId,
                kind = SiteRequestKind.PAGE,
                followRedirects = true,
                allowCookies = false,
                allowCache = false,
                allowRetry = false,
                sessionScope = RequestSessionScope.SITE,
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Set-Cookie", "__cf_bm=ephemeral; Path=/")
                    .setBody("<main>ok</main>"),
            )
            val client = pool.clientFor(siteRequest)
            val okReq = Request.Builder()
                .url(siteRequest.url)
                .tag(SiteRequestTag::class.java, SiteRequestTag(siteId = challengeSiteId, siteRequest = siteRequest))
                .build()
            client.newCall(okReq).execute().close()

            val recorded = server.takeRequest()
            assertEquals("ExactWebViewUA/2.0", recorded.getHeader("User-Agent"))
            assertEquals("cf_clearance=page-clear-777", recorded.getHeader("Cookie"))
            // Ephemeral Set-Cookie must NOT pollute the account session bucket.
            assertTrue(store.getCookies(challengeSiteId).isEmpty())

            // HTTP 503 with Cf-Mitigated: challenge maps to Forbidden(isChallenge = true).
            val challenge503 = SiteHttpErrorMapper.fromResponse(
                SiteHttpResponse(
                    code = 503,
                    finalUrl = siteRequest.url,
                    headers = mapOf("Cf-Mitigated" to listOf("challenge")),
                    body = "Checking your browser".toByteArray(),
                ),
                siteId = challengeSiteId,
            )
            assertTrue(challenge503 is SiteException.Forbidden && challenge503.isChallenge)
        } finally {
            server.shutdown()
        }
    }
}
