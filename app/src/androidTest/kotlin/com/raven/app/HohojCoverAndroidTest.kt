package com.raven.app

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Size
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.MediaRedirectCache
import com.raven.app.core.network.PeerTracker
import com.raven.app.core.network.RavenImageLoaderFactory
import com.raven.app.core.network.RavenOkHttpPool
import com.raven.app.core.network.SiteCookieJar
import com.raven.app.core.network.SystemProxySelector
import com.raven.app.core.network.ravenSiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.MediaTransportHook
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.sites.video.HohojSitePlugin
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Protocol
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HohojCoverAndroidTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val temp = TemporaryFolder(app.cacheDir)

    @Test
    fun lazyCoverRetriesWithoutCredentialsAndReopensFromDisk() = runBlocking(Dispatchers.IO) {
        RustParsers.loadOrThrow()
        val cdn = "cdn-1.ggjav.com"
        val site = HohojSitePlugin(object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                assertEquals("https://hohoj.tv/", request.url)
                val html = """<div class="video-item"><a href="/video?id=12">
                    <img src="/icon.gif"><img src="data:image/gif,x" data-src="//$cdn/12.webp">
                    <span class="video-item-title">Clip</span></a></div>"""
                return SiteHttpResponse(200, request.url, body = html.encodeToByteArray())
            }
        })
        val card = requireNotNull(site.feedSource.loadHome().primaryFeedPage).items.single()
        assertEquals(SiteId.HOHOJ, card.siteId)
        assertEquals("https://$cdn/12.webp", card.coverUrl)
        val sessions = InMemorySiteSessionStore().apply {
            saveCookies(site.id, mapOf("sid" to "fixture"))
            saveBearerToken(site.id, "fixture")
        }
        // Prove that a plugin offering credentials cannot put them on the CDN wire.
        val registry = SiteRegistry(listOf(object : SitePlugin by site {
            override val mediaTransportHook = object : MediaTransportHook {
                override fun extraMediaHeaders(url: String) = mapOf(
                    "X-Cover-Fixture" to "yes",
                    "Cookie" to "sid=${sessions.getCookies(site.id).getValue("sid")}",
                    "Authorization" to "Bearer ${sessions.getBearerToken(site.id)}",
                )
            }
        }))
        val pool = RavenOkHttpPool(
            cacheDir = null, connectionPool = ConnectionPool(), dispatcher = Dispatcher(),
            dns = Dns { host -> check(host == cdn); listOf(ControlledLoopback.loopback) },
            proxySelector = SystemProxySelector { null }, cookieJar = SiteCookieJar(sessions, registry),
            mediaRedirectCache = MediaRedirectCache(eligible = { false }), peerTracker = PeerTracker(),
            siteRegistryProvider = { registry }, sessionStoreProvider = { sessions },
        )
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getCacheDir() = temp.root
        }
        val cert = HeldCertificate.Builder().addSubjectAlternativeName(cdn).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val factory = RavenImageLoaderFactory(
            context, pool.imageClient.copy(trustManager = clientTls.trustManager, isolated = true),
            siteRegistryProvider = { registry }, originCalls = pool::siteOriginCalls,
        )
        val request = MockWebServer().use { server ->
            val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
            server.useHttps(serverTls.sslSocketFactory(), false)
            server.protocols = listOf(Protocol.HTTP_1_1)
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().addHeader("Content-Type", "image/webp").setBody(Buffer().write(fixtureWebp(48, 32))))
            server.start(ControlledLoopback.loopback, 0)
            val url = card.coverUrl.toHttpUrl().newBuilder().port(server.port).build().toString()
            val load = ImageRequest.Builder(context).data(url).ravenSiteId(card.siteId).size(Size.ORIGINAL).build()
            factory.withLoader { loader ->
                assertTrue(withTimeout(10_000) { loader.execute(load) } is ErrorResult)
                assertEquals(1, server.requestCount)
                loader.assertCover(load, DataSource.NETWORK)
                loader.assertCover(load, DataSource.MEMORY_CACHE)
            }
            assertEquals(2, server.requestCount)
            repeat(2) {
                val received = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                assertEquals("/12.webp", received.path)
                assertEquals("https://hohoj.tv/", received.getHeader("Referer"))
                assertEquals("yes", received.getHeader("X-Cover-Fixture"))
                assertNull(received.getHeader("X-Raven-Site-Id"))
                assertNull(received.getHeader("Cookie"))
                assertNull(received.getHeader("Authorization"))
            }
            load
        }
        factory.withLoader { it.assertCover(request, DataSource.DISK) }
    }

    private suspend fun ImageLoader.assertCover(request: ImageRequest, expected: DataSource) {
        val result = withTimeout(10_000) { execute(request) }
        if (result is ErrorResult) throw AssertionError("Cover missing from $expected", result.throwable)
        check(result is SuccessResult)
        assertEquals(expected, result.dataSource)
        assertEquals(48, result.image.width)
        assertEquals(32, result.image.height)
    }

    private suspend fun RavenImageLoaderFactory.withLoader(test: suspend (ImageLoader) -> Unit) {
        val loader = create()
        try {
            test(loader)
        } finally {
            loader.shutdown()
            loader.diskCache?.shutdown()
        }
    }
}
