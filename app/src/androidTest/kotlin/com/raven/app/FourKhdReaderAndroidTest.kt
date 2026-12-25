package com.raven.app

import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.media.reader.GalleryPageOptions
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.sites.gallery.FourKhdSitePlugin
import com.raven.app.sites.gallery.PhotoPageAddress
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import com.raven.app.core.network.RavenHttpClient
import okhttp3.Dns
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FourKhdReaderAndroidTest {
    @get:Rule val temp = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
    private val url = "https://www.4khd.com/content/14/album.html"
    private fun image(number: Int) = "https://i0.wp.com/pic.4khd.com/set/$number.webp"

    @Test
    fun restoredAlbumDecodesLastWebpAndReusesReaderCache() = runBlocking {
        val pages = PhotoPageAddress.buildPages(
            List(39) { 20 } + 1, { if (it == 1) url else "$url/$it" }, mapOf(1 to (1..20).map(::image)),
        )
        val item = MediaItem(
            SiteId.FOURKHD, "album", url, MediaKind.PHOTO, "Album", extra = mapOf("albumBlockSize" to "20"),
        )
        val detail = GalleryDetail(item, pageCount = pages.size, pages = pages)
        val requests = mutableListOf<String>()
        val imgBytes = ByteArrayOutputStream().apply {
            val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            check(bitmap.compress(Bitmap.CompressFormat.WEBP, 90, this))
        }.toByteArray()
        val cert = HeldCertificate.Builder()
            .addSubjectAlternativeName("i0.wp.com")
            .build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val server = MockWebServer()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                assertEquals("/pic.4khd.com/set/781.webp", request.path)
                assertEquals(null, request.getHeader("Cookie"))
                assertEquals(null, request.getHeader("Authorization"))
                return MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "image/webp")
                    .setBody(Buffer().write(imgBytes))
            }
        }
        server.start(ControlledLoopback.loopback, 0)
        val localImageUrl = "https://i0.wp.com:${server.port}/pic.4khd.com/set/781.webp"
        val site = FourKhdSitePlugin(object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                requests += request.url
                val html = """<div class="entry-content"><img src="$localImageUrl"></div>
                    <ul class="page-links"><li class="numpages current">40</li></ul>"""
                return SiteHttpResponse(200, request.url, body = html.toByteArray())
            }
        })
        val registry = SiteRegistry(listOf(site))
        val imageClient = RavenHttpClient(
            dns = Dns { listOf(ControlledLoopback.loopback) },
            trustManager = clientTls.trustManager,
        )
        val repo = GalleryPageRepository(
            context = null, imageClient = imageClient, storageRootManager = StorageRootManager(null, null, temp.newFolder()),
            localLibraryImporter = LocalLibraryImporter(null, temp.newFolder()), siteRegistryProvider = { registry },
            options = GalleryPageOptions(cacheRootOverride = temp.newFolder()),
        )
        try {
            val rendered = repo.loadRenderedPage(detail, 781)
            assertEquals(781, rendered.page.index)
            assertEquals(localImageUrl, rendered.page.imageUrl)
            assertEquals(64, rendered.bitmap.width)
            assertTrue(repo.loadRenderedPage(detail, 781).fromCache)
            assertEquals(listOf("$url/40"), requests)
        } finally {
            server.shutdown()
        }
    }
}
