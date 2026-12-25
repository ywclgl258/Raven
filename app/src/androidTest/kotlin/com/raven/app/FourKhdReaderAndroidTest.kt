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
import java.net.InetAddress
import java.net.ServerSocket
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        val server = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        val imgBytes = ByteArrayOutputStream().apply {
            val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            check(bitmap.compress(Bitmap.CompressFormat.WEBP, 90, this))
        }.toByteArray()
        val serverThread = Thread {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    socket.use { s ->
                        val reader = s.getInputStream().bufferedReader()
                        val reqLine = reader.readLine() ?: return@use
                        val headers = mutableListOf<String>()
                        while (true) {
                            val h = reader.readLine() ?: break
                            if (h.isEmpty()) break
                            headers += h
                        }
                        assertTrue(reqLine.startsWith("GET /781.webp "))
                        assertTrue(headers.none { it.startsWith("Cookie:", ignoreCase = true) })
                        assertTrue(headers.none { it.startsWith("Authorization:", ignoreCase = true) })
                        val out = s.getOutputStream()
                        out.write("HTTP/1.1 200 OK\r\nContent-Type: image/webp\r\nContent-Length: ${imgBytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        out.write(imgBytes)
                        out.flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val localImageUrl = "http://127.0.0.1:${server.localPort}/781.webp"
        val site = FourKhdSitePlugin(object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                requests += request.url
                val html = """<div class="entry-content"><img src="$localImageUrl"></div>
                    <ul class="page-links"><li class="numpages current">40</li></ul>"""
                return SiteHttpResponse(200, request.url, body = html.toByteArray())
            }
        })
        val registry = SiteRegistry(listOf(site))
        val repo = GalleryPageRepository(
            context = null, imageClient = RavenHttpClient(), storageRootManager = StorageRootManager(null, null, temp.newFolder()),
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
            runCatching { server.close() }
            serverThread.join(1_000)
        }
    }
}
