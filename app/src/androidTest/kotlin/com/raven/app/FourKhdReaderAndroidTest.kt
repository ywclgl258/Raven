package com.raven.app

import android.graphics.Bitmap
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.common.RustParsers
import com.raven.app.core.media.reader.GalleryPageOptions
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import com.raven.app.core.network.RavenHttpClient
import okhttp3.Dns
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koin.core.context.GlobalContext

internal fun fixtureWebp(width: Int, height: Int): ByteArray = ByteArrayOutputStream().apply {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val webp = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else {
        @Suppress("DEPRECATION") // API 24–29 has only the original WebP encoder.
        Bitmap.CompressFormat.WEBP
    }
    try {
        check(bitmap.compress(webp, 90, this))
    } finally {
        bitmap.recycle()
    }
}.toByteArray()

class FourKhdReaderAndroidTest {
    @get:Rule val temp = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
    private val url = "https://www.4khd.com/content/14/album.html"
    private fun image(number: Int) = "https://i0.wp.com/pic.4khd.com/set/$number.webp"

    @Test
    fun restoredAlbumDecodesLastWebpAndReusesReaderCache() = runBlocking {
        // The installed-base variant deliberately excludes site classes from
        // the instrumentation APK. Exercise the exact DEX verified by the app.
        val koin = GlobalContext.get()
        withTimeout(45_000) { koin.get<SiteBootstrap>().awaitNavigation() }
        val type = koin.get<SiteRegistry>().builtIns.single { it.id == SiteId.FOURKHD }.javaClass
        val loader = requireNotNull(type.classLoader)
        val addresses = loader.loadClass("com.raven.app.sites.gallery.PhotoPageAddress")
        val address: (Int) -> String = { if (it == 1) url else "$url/$it" }
        val built = addresses.getMethod(
            "buildPages", List::class.java, Function1::class.java, Map::class.java, Map::class.java,
        ).invoke(
            addresses.getField("INSTANCE").get(null), List(39) { 20 } + 1, address,
            mapOf(1 to (1..20).map(::image)), emptyMap<Int, List<String?>>(),
        )
        val pages = (built as List<*>).map { it as GalleryPage }
        assertEquals(781, pages.size)
        val item = MediaItem(
            SiteId.FOURKHD, "album", url, MediaKind.PHOTO, "Album", extra = mapOf("albumBlockSize" to "20"),
        )
        val detail = GalleryDetail(item, pageCount = pages.size, pages = pages)
        val requests = mutableListOf<String>()
        val imgBytes = fixtureWebp(64, 64)
        val cert = HeldCertificate.Builder()
            .addSubjectAlternativeName("i0.wp.com")
            .build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val server = MockWebServer()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.protocols = listOf(okhttp3.Protocol.HTTP_1_1)
        repeat(2) {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .addHeader("Content-Type", "image/webp")
                    .addHeader("Connection", "close")
                    .setBody(Buffer().write(imgBytes)),
            )
        }
        server.start(ControlledLoopback.loopback, 0)
        val localImageUrl = "https://i0.wp.com:${server.port}/pic.4khd.com/set/781.webp"
        val site = type.getConstructor(HttpClientAdapter::class.java).newInstance(object : HttpClientAdapter {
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
            proxy = java.net.Proxy.NO_PROXY,
            trustManager = clientTls.trustManager,
        )
        fun repository() = GalleryPageRepository(
            context = null, imageClient = imageClient, storageRootManager = StorageRootManager(null, null, temp.newFolder()),
            localLibraryImporter = LocalLibraryImporter(null, temp.newFolder()), siteRegistryProvider = { registry },
            options = GalleryPageOptions(cacheRootOverride = temp.newFolder()),
        )
        try {
            val repo = repository()
            val rendered = repo.loadRenderedPage(detail, 781)
            assertEquals(781, rendered.page.index)
            assertEquals(localImageUrl, rendered.page.imageUrl)
            assertEquals(64, rendered.bitmap.width)
            assertTrue(repo.loadRenderedPage(detail, 781).fromCache)
            assertEquals(listOf("$url/40"), requests)
            // A fresh root excludes the reading cache. The second offline
            // request must reuse the atomically published page on disk.
            val offline = repository()
            val before = RustParsers.operationCounts()
            val (saved, bytes) = offline.downloadPage(detail, 781)
            assertEquals(781, saved.index)
            assertEquals(imgBytes.size.toLong(), bytes)
            assertEquals(bytes, offline.downloadPage(detail, 781).second)
            assertEquals(2, server.requestCount)
            repeat(2) {
                val request = server.takeRequest()
                assertEquals("/pic.4khd.com/set/781.webp", request.path)
                assertEquals(null, request.getHeader("Cookie"))
                assertEquals(null, request.getHeader("Authorization"))
            }
            if (before != null) {
                val after = checkNotNull(RustParsers.operationCounts())
                assertEquals(1, after.getValue(630).first - (before[630]?.first ?: 0))
            }
        } finally {
            server.shutdown()
        }
    }
}
