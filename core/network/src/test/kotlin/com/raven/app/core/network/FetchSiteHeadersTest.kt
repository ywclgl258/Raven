package com.raven.app.core.network

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteRequestKind
import java.net.InetAddress
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test

class FetchSiteHeadersTest {
    @Test
    fun slowPageTimeoutIsBoundedAndDoesNotCarryToOtherCalls() {
        val registry = SiteRegistry(emptyList())
        val observed = mutableListOf<Int>()
        val client = OkHttpClient.Builder()
            .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .addInterceptor(SiteRequestHeaderInterceptor(SiteRequestKind.PAGE) { registry })
            .addInterceptor { chain ->
                observed += chain.readTimeoutMillis()
                okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(204).message("No Content").build()
            }.build()
        val page = SiteHttpRequest("https://photo.example/", timeoutMs = 60_000L)
        for (siteRequest in listOf(page, page.copy(timeoutMs = null), page.copy(kind = SiteRequestKind.API))) {
            val request = Request.Builder().url(page.url)
                .tag(SiteRequestTag::class.java, SiteRequestTag(siteRequest = siteRequest)).build()
            client.newCall(request).execute().use { assertEquals(204, it.code) }
        }
        assertEquals(listOf(40_000, 12_000, 12_000), observed)
    }


    @Test
    fun apiRequestsUseResolvedFetchSiteAndJsonAccept() {
        val site = descriptor(defaultHost = "nhentai.net", mediaDomains = setOf("nhentai.net"))
        val url = "https://nhentai.net/api/v2/galleries?page=1"
        val original = Request.Builder().url(url).build()
        val builder = original.newBuilder()
        BrowserHeaders.applyBrowserShape(builder, original, site, SiteRequestKind.API)
        val request = builder.build()
        assertEquals("application/json, text/plain, */*", request.header("Accept"))
        assertEquals("empty", request.header("Sec-Fetch-Dest"))
        assertEquals("cors", request.header("Sec-Fetch-Mode"))
        assertEquals("same-origin", request.header("Sec-Fetch-Site"))
    }

    private fun descriptor(
        id: String = "photosite",
        defaultHost: String = "photo.example",
        mirrorHosts: List<String> = emptyList(),
        mediaDomains: Set<String> = setOf("img.photo.example"),
    ): SiteDescriptor = SiteDescriptor(
        id = SiteId(id),
        displayName = id,
        shortName = id,
        primaryKind = MediaKind.PHOTO,
        defaultHost = defaultHost,
        mirrorHosts = mirrorHosts,
        capabilities = setOf(SiteCapability.FEED),
        networkProfile = SiteNetworkProfile(
            userAgent = "TestUA/1.0",
            referer = "https://$defaultHost/",
            mediaReferer = "https://$defaultHost/",
            mediaDomains = mediaDomains,
        ),
    )

    @Test
    fun resolveFetchSiteDistinguishesSameOriginSameSiteAndCrossSite() {
        val apexSite = descriptor(defaultHost = "photo.example", mediaDomains = setOf("img.photo.example"))
        assertEquals("same-origin", BrowserHeaders.resolveFetchSite(apexSite, "photo.example"))
        assertEquals("same-origin", BrowserHeaders.resolveFetchSite(apexSite, "www.photo.example"))
        assertEquals("same-site", BrowserHeaders.resolveFetchSite(apexSite, "img.photo.example"))
        assertEquals("same-site", BrowserHeaders.resolveFetchSite(apexSite, "a.b.photo.example"))
        assertEquals("cross-site", BrowserHeaders.resolveFetchSite(apexSite, "cdn.other.example"))
        assertEquals("cross-site", BrowserHeaders.resolveFetchSite(apexSite, "photo.example.evil.net"))
        assertEquals("cross-site", BrowserHeaders.resolveFetchSite(apexSite, "evilphoto.example"))
        assertEquals("cross-site", BrowserHeaders.resolveFetchSite(apexSite, "127.0.0.1"))
        assertEquals("cross-site", BrowserHeaders.resolveFetchSite(apexSite, ""))

        // Sibling subdomain under www host
        val wwwSite = descriptor(defaultHost = "www.gallery.example", mediaDomains = setOf("pic.gallery.example"))
        assertEquals("same-site", BrowserHeaders.resolveFetchSite(wwwSite, "pic.gallery.example"))

        // Multi-label public suffix (e.g. .co.uk) must not collapse unrelated domains into same-site
        val ukSite = descriptor(defaultHost = "www.album.co.uk", mediaDomains = setOf("img.album.co.uk"))
        assertEquals("same-site", BrowserHeaders.resolveFetchSite(ukSite, "img.album.co.uk"))
        assertEquals("cross-site", BrowserHeaders.resolveFetchSite(ukSite, "other.co.uk"))
        assertEquals("cross-site", BrowserHeaders.resolveFetchSite(ukSite, "img.other.co.uk"))

        // Mirror host or referer host matching target subdomain
        val mirrorSite = descriptor(
            defaultHost = "primary.example",
            mirrorHosts = listOf("mirror.alt.example"),
            mediaDomains = setOf("img.mirror.alt.example"),
        )
        assertEquals("same-site", BrowserHeaders.resolveFetchSite(mirrorSite, "img.mirror.alt.example"))
        assertEquals(
            "same-site",
            BrowserHeaders.resolveFetchSite(
                apexSite,
                "img.referer-domain.example",
                refererUrl = "https://referer-domain.example/album/1",
            ),
        )
    }

    @Test
    fun imageAndMediaRequestsEmitSameSiteForSubdomainMediaHostsAndCrossSiteForForeignCdns() {
        val server = MockWebServer()
        server.start()
        try {
            val siteId = SiteId("photosite")
            val siteDesc = descriptor(
                id = "photosite",
                defaultHost = "photo.example",
                mediaDomains = setOf("img.photo.example", "cdn.foreign.example"),
            )
            val plugin = object : SitePlugin {
                override val descriptor: SiteDescriptor = siteDesc
            }
            val registry = SiteRegistry(listOf(plugin))
            val loopbackHosts = setOf("photo.example", "img.photo.example", "media.photo.example", "cdn.foreign.example")
            val localDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    if (hostname in loopbackHosts) listOf(InetAddress.getLoopbackAddress()) else Dns.SYSTEM.lookup(hostname)
            }

            val imageClient = OkHttpClient.Builder()
                .dns(localDns)
                .addInterceptor(SiteRequestHeaderInterceptor(SiteRequestKind.IMAGE, { registry }))
                .build()
            val mediaClient = OkHttpClient.Builder()
                .dns(localDns)
                .addInterceptor(SiteRequestHeaderInterceptor(SiteRequestKind.MEDIA, { registry }))
                .build()

            fun executeImage(host: String): okhttp3.mockwebserver.RecordedRequest {
                server.enqueue(MockResponse().setResponseCode(200).setBody("img"))
                val url = "http://$host:${server.port}/pic/1/md.avif"
                val req = Request.Builder()
                    .url(url)
                    .tag(
                        SiteRequestTag::class.java,
                        SiteRequestTag(
                            siteId = siteId,
                            siteRequest = SiteHttpRequest(url = url, siteId = siteId, kind = SiteRequestKind.IMAGE),
                        ),
                    )
                    .build()
                imageClient.newCall(req).execute().close()
                return server.takeRequest()
            }

            // 1. Subdomain image host -> Sec-Fetch-Site: same-site (avoids hotlink placeholder traps)
            val subImg = executeImage("img.photo.example")
            assertEquals("image", subImg.getHeader("Sec-Fetch-Dest"))
            assertEquals("no-cors", subImg.getHeader("Sec-Fetch-Mode"))
            assertEquals("same-site", subImg.getHeader("Sec-Fetch-Site"))
            assertEquals("https://photo.example/", subImg.getHeader("Referer"))

            // 2. Origin host image -> Sec-Fetch-Site: same-origin
            val originImg = executeImage("photo.example")
            assertEquals("same-origin", originImg.getHeader("Sec-Fetch-Site"))

            // 3. Foreign CDN image -> Sec-Fetch-Site: cross-site
            val foreignImg = executeImage("cdn.foreign.example")
            assertEquals("cross-site", foreignImg.getHeader("Sec-Fetch-Site"))

            // 4. Subdomain media stream -> Sec-Fetch-Site: same-site; foreign CDN -> cross-site
            server.enqueue(MockResponse().setResponseCode(200).setBody("vid"))
            val subMediaUrl = "http://media.photo.example:${server.port}/clip.mp4"
            mediaClient.newCall(
                Request.Builder()
                    .url(subMediaUrl)
                    .tag(
                        SiteRequestTag::class.java,
                        SiteRequestTag(
                            siteId = siteId,
                            siteRequest = SiteHttpRequest(url = subMediaUrl, siteId = siteId, kind = SiteRequestKind.MEDIA),
                        ),
                    )
                    .build(),
            ).execute().close()
            val subMedia = server.takeRequest()
            assertEquals("video", subMedia.getHeader("Sec-Fetch-Dest"))
            assertEquals("same-site", subMedia.getHeader("Sec-Fetch-Site"))

            server.enqueue(MockResponse().setResponseCode(200).setBody("vid"))
            val foreignMediaUrl = "http://cdn.foreign.example:${server.port}/clip.mp4"
            mediaClient.newCall(
                Request.Builder()
                    .url(foreignMediaUrl)
                    .tag(
                        SiteRequestTag::class.java,
                        SiteRequestTag(
                            siteId = siteId,
                            siteRequest = SiteHttpRequest(url = foreignMediaUrl, siteId = siteId, kind = SiteRequestKind.MEDIA),
                        ),
                    )
                    .build(),
            ).execute().close()
            val foreignMedia = server.takeRequest()
            assertEquals("video", foreignMedia.getHeader("Sec-Fetch-Dest"))
            assertEquals("cross-site", foreignMedia.getHeader("Sec-Fetch-Site"))
        } finally {
            server.shutdown()
        }
    }
}
