package com.raven.app.core.network

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.security.InMemoryVaultStorage
import com.raven.app.core.security.SessionVault
import com.raven.app.core.security.SoftwareAesGcmVaultCipher
import com.raven.app.core.sitespi.MediaTransportHook
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.UnwrappedMedia
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class SiteImageTransportUnwrapTest {

    @Test
    fun `image client uses the media host hook and preserves responses the hook declines`() {
        MockWebServer().use { server ->
            server.start()
            val host = "gallery.example.test"
            val mediaHost = "images.example.test"
            val prefix = "wrapped:".encodeToByteArray()
            val image = byteArrayOf(1, 2, 3)
            val wrapped = prefix + image
            val plain = byteArrayOf(4, 5, 6)
            val plugin = object : SitePlugin {
                override val descriptor = SiteDescriptor(
                    id = SiteId.of("image-fixture"),
                    displayName = "Image fixture",
                    primaryKind = MediaKind.COMIC,
                    defaultHost = host,
                    networkProfile = SiteNetworkProfile(mediaDomains = setOf(mediaHost)),
                )

                override val mediaTransportHook = object : MediaTransportHook {
                    override fun requiresFullResponseUnwrap(url: String): Boolean = "/candidate/" in url

                    override fun unwrapMediaBytes(url: String, bytes: ByteArray): UnwrappedMedia? {
                        if (bytes.size < prefix.size || prefix.indices.any { prefix[it] != bytes[it] }) return null
                        return UnwrappedMedia(bytes.copyOfRange(prefix.size, bytes.size), "image/webp")
                    }
                }
            }
            val registry = SiteRegistry(listOf(plugin))
            val vault = SessionVault(SoftwareAesGcmVaultCipher(), InMemoryVaultStorage())
            val pool = RavenOkHttpPool(
                cacheDir = null,
                connectionPool = ConnectionPool(5, 1, TimeUnit.MINUTES),
                dispatcher = Dispatcher(),
                dns = Ipv4FirstDns(delegate = object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> {
                        if (hostname != mediaHost) throw UnknownHostException(hostname)
                        return listOf(InetAddress.getLoopbackAddress())
                    }
                }),
                proxySelector = SystemProxySelector { null },
                cookieJar = SiteCookieJar(vault, registry),
                mediaRedirectCache = MediaRedirectCache(eligible = { false }, rateLimitLog = RateLimitLog()),
                peerTracker = PeerTracker(),
                siteRegistryProvider = { registry },
                sessionStoreProvider = { vault },
            )

            fun assertImage(path: String, wireBytes: ByteArray, expectedBytes: ByteArray, expectedType: String) {
                server.enqueue(
                    MockResponse().setHeader("Content-Type", "image/jpeg").setBody(Buffer().write(wireBytes)),
                )
                val url = server.url(path).newBuilder().host(mediaHost).build()
                val request = Request.Builder().url(url).build()
                pool.imageClient.newCall(request).execute().use { response ->
                    assertEquals(200, response.code)
                    assertEquals(expectedType, response.header("Content-Type"))
                    assertEquals(expectedBytes.size.toLong(), response.body.contentLength())
                    assertArrayEquals(expectedBytes, response.body.bytes())
                }
            }

            assertImage("/candidate/wrapped", wrapped, image, "image/webp")
            assertImage("/candidate/plain", plain, plain, "image/jpeg")
            assertImage("/plain/ineligible", wrapped, wrapped, "image/jpeg")
        }
    }
}
