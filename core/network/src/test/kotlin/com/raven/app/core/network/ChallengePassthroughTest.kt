package com.raven.app.core.network

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import okhttp3.Cookie
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChallengePassthroughTest {
    private val siteId = SiteId("testchallenge")
    private val host = "gallery.example"
    private val cdnHost = "img.gallery.example"
    private val mirrorHost = "mirror.example"
    private val registry = SiteRegistry(listOf(object : SitePlugin {
        override val descriptor = SiteDescriptor(
            id = siteId,
            displayName = siteId.value,
            primaryKind = MediaKind.PHOTO,
            defaultHost = host,
            mirrorHosts = listOf(mirrorHost),
            capabilities = setOf(SiteCapability.CHALLENGE_VERIFICATION),
            networkProfile = SiteNetworkProfile(userAgent = "RavenUA", mediaDomains = setOf(cdnHost)),
        )
    }))
    private val store = InMemorySiteSessionStore()
    private val pool = RavenOkHttpPool(
        cacheDir = null,
        connectionPool = ConnectionPool(),
        dispatcher = Dispatcher(),
        dns = Dns { listOf(InetAddress.getLoopbackAddress()) },
        proxySelector = SystemProxySelector { null },
        cookieJar = SiteCookieJar(store, registry),
        mediaRedirectCache = MediaRedirectCache(eligible = { false }),
        peerTracker = PeerTracker(),
        siteRegistryProvider = { registry },
        sessionStoreProvider = { store },
    )

    @Test
    fun `clearance merges with site cookies only on its issuing origin across redirects`() = withServer { server, tls ->
        val origin = server.url("/").newBuilder().host(host).build()
        val mirror = origin.newBuilder().host(mirrorHost).build()
        val cdn = origin.newBuilder().host(cdnHost).build()
        store.saveChallengeSession(siteId, ChallengeSession("verified", "WebViewUA", issuingOrigin = origin.toString()))
        store.saveCookies(siteId, mapOf("account" to "active", "cf_clearance" to "legacy-unscoped"))

        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/next")
            .addHeader("Set-Cookie", "theme=dark; Path=/; Secure")
            .addHeader("Set-Cookie", "cf_clearance=unscoped-response; Path=/; Secure"))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", mirror.toString()))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", cdn.toString()))
        server.enqueue(MockResponse().setBody("image"))
        tls(pool.pageClient).open(taggedRequest(origin, SiteRequestKind.PAGE)).execute().close()

        assertEquals("account=active; cf_clearance=verified", server.recorded().getHeader("Cookie"))
        val sameOrigin = server.recorded()
        assertEquals("WebViewUA", sameOrigin.getHeader("User-Agent"))
        assertEquals(setOf("account=active", "theme=dark", "cf_clearance=verified"),
            sameOrigin.getHeader("Cookie")?.split("; ")?.toSet())
        repeat(2) {
            val otherOrigin = server.recorded()
            assertEquals("RavenUA", otherOrigin.getHeader("User-Agent"))
            assertNull(otherOrigin.getHeader("Cookie"))
        }
        assertEquals(
            mapOf("account" to "active", "cf_clearance" to "legacy-unscoped", "theme" to "dark"),
            store.getCookies(siteId),
        )
    }

    @Test
    fun `image and no-jar page clients retain scoped clearance while excluding stored account cookies`() = withServer { server, tls ->
        val origin = server.url("/").newBuilder().host(host).build()
        val cdn = origin.newBuilder().host(cdnHost).encodedPath("/image.jpg").build()
        val image = origin.newBuilder().encodedPath("/image.jpg").build()
        store.saveChallengeSession(siteId, ChallengeSession("verified", "WebViewUA", issuingOrigin = origin.toString()))
        pool.cookieJar.replaceSiteCookies(siteId, listOf(Cookie.Builder()
            .name("account").value("active").hostOnlyDomain(host).secure().build()))

        val page = SiteHttpRequest(url = origin.toString(), siteId = siteId, allowCookies = false, allowRetry = false)
        server.enqueue(MockResponse().addHeader("Set-Cookie", "visitor=discarded; Path=/"))
        tls(pool.clientFor(page)).open(taggedRequest(origin, SiteRequestKind.PAGE, page)).execute().close()
        assertEquals("cf_clearance=verified", server.recorded().getHeader("Cookie"))

        val referer = origin.newBuilder().encodedPath("/gallery/private").query("view=1").build().toString()
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", cdn.toString()))
        server.enqueue(MockResponse().addHeader("Set-Cookie", "visitor=discarded; Path=/"))
        val imageRequest = taggedRequest(image, SiteRequestKind.IMAGE).newBuilder().header("Referer", referer).build()
        tls(pool.imageClient).open(imageRequest).execute().close()
        val originalImage = server.recorded()
        assertEquals(referer, originalImage.getHeader("Referer"))
        assertEquals("cf_clearance=verified", originalImage.getHeader("Cookie"))
        val redirectedImage = server.recorded()
        assertEquals(origin.toString(), redirectedImage.getHeader("Referer"))
        assertNull(redirectedImage.getHeader("Cookie"))
        assertEquals(mapOf("account" to "active"), store.getCookies(siteId))
    }

    @Test
    fun foreignClearanceCannotRideAlongWithAnAccountCookie() = withBothGuards { server, origin, send ->
        val foreign = origin.newBuilder().host(mirrorHost).build()
        store.saveChallengeSession(siteId, ChallengeSession("verified", "WebViewUA", issuingOrigin = foreign.toString()))
        val explicit = taggedRequest(origin, SiteRequestKind.PAGE).newBuilder()
            .header("Cookie", "account=active; CF_Clearance=obsolete; theme=dark")
            .build()
        server.enqueue(MockResponse().setBody("ok"))
        send(explicit)
        assertEquals("account=active; theme=dark", server.recorded().getHeader("Cookie"))
    }

    @Test
    fun staleAccountCannotAcquireTheNewSessionsClearance() = withBothGuards { server, origin, send ->
        store.saveChallengeSession(siteId, ChallengeSession("current", "WebViewUA", issuingOrigin = origin.toString()))
        val stale = SiteHttpRequest(origin.toString(), siteId, authEpoch = store.authEpoch(siteId) + 1)
        val request = taggedRequest(origin, SiteRequestKind.PAGE, stale).newBuilder()
            .header("Authorization", "stale")
            .header("Cookie", "account=stale")
            .build()
        server.enqueue(MockResponse().setBody("ok"))
        send(request)
        val sent = server.recorded()
        assertNull(sent.getHeader("Authorization"))
        assertNull(sent.getHeader("Cookie"))
    }

    @Test
    fun validClearanceReplacesEveryLegacyValueButLeavesIsolatedCandidatesAlone() =
        withBothGuards { server, origin, send ->
            store.saveChallengeSession(siteId, ChallengeSession("current", "WebViewUA", issuingOrigin = origin.toString()))
            val caller = "account=active; cf_clearance=candidate"
            for (scope in RequestSessionScope.entries) {
                val policy = SiteHttpRequest(origin.toString(), siteId, sessionScope = scope)
                val request = taggedRequest(origin, SiteRequestKind.PAGE, policy).newBuilder()
                    .header("Cookie", caller)
                    .build()
                server.enqueue(MockResponse().setBody("ok"))
                send(request)
                val sent = server.recorded()
                val isolated = scope == RequestSessionScope.ISOLATED
                assertEquals(if (isolated) caller else "account=active; cf_clearance=current", sent.getHeader("Cookie"))
            }
        }

    private fun withBothGuards(block: (MockWebServer, HttpUrl, (Request) -> Unit) -> Unit) =
        withServer { server, tls ->
            val origin = server.url("/").newBuilder().host(host).build()
            val native = tls(pool.pageClient)
            val trust = requireNotNull(native.trustManager)
            val ssl = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
            val legacy = OkHttpClient.Builder()
                .dns(Dns { listOf(InetAddress.getLoopbackAddress()) })
                .proxy(java.net.Proxy.NO_PROXY)
                .sslSocketFactory(ssl.socketFactory, trust)
                .addNetworkInterceptor(CrossHostCredentialGuardInterceptor({ registry }, { store }))
                .build()
            try {
                block(server, origin) { legacy.newCall(it).execute().close() }
                block(server, origin) { native.open(it).execute().close() }
            } finally {
                legacy.connectionPool.evictAll()
            }
        }

    @Test
    fun `isolated request keeps caller supplied clearance cookie on official host`() = withServer { server, tls ->
        val origin = server.url("/").newBuilder().host(host).build()
        val isolatedReq = SiteHttpRequest(
            url = origin.toString(),
            siteId = siteId,
            kind = SiteRequestKind.PAGE,
            allowCookies = false,
            allowRetry = false,
            sessionScope = RequestSessionScope.ISOLATED,
        )
        server.enqueue(MockResponse().setBody("ok"))
        val request = taggedRequest(origin, SiteRequestKind.PAGE, isolatedReq).newBuilder()
            .header("Cookie", "hanime1_session=s1; cf_clearance=caller-cf")
            .build()
        tls(pool.clientFor(isolatedReq)).open(request).execute().close()

        assertEquals("hanime1_session=s1; cf_clearance=caller-cf", server.recorded().getHeader("Cookie"))
    }

    private fun taggedRequest(
        url: HttpUrl,
        kind: SiteRequestKind,
        siteRequest: SiteHttpRequest = SiteHttpRequest(url.toString(), siteId = siteId, kind = kind),
    ): Request = Request.Builder().url(url)
        .tag(SiteRequestTag::class.java, SiteRequestTag(siteId, siteRequest)).build()

    private fun MockWebServer.recorded(): RecordedRequest = requireNotNull(takeRequest(2, TimeUnit.SECONDS))

    private fun withServer(block: (MockWebServer, (RavenHttpClient) -> RavenHttpClient) -> Unit) {
        val certificate = HeldCertificate.Builder()
            .addSubjectAlternativeName(host)
            .addSubjectAlternativeName(mirrorHost)
            .addSubjectAlternativeName(cdnHost)
            .build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        MockWebServer().use { server ->
            server.useHttps(serverTls.sslSocketFactory(), false)
            server.start()
            block(server) { client ->
                client.copy(trustManager = clientTls.trustManager)
            }
        }
    }
}
