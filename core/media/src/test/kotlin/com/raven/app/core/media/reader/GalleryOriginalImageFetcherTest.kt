package com.raven.app.core.media.reader

import com.raven.app.core.media.TestMediaFixtures
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.SiteRequestTag
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.SiteOriginalImage
import com.raven.app.core.sitespi.SiteOriginalImageSource
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryOriginalImageFetcherTest {
    private val page = GalleryPage(
        index = 1,
        pageUrl = "https://e-hentai.org/s/aaaa0001/42-1?nl=fixture",
        imageUrl = "https://img.hath.network/display.png",
        originalImageUrl = "https://e-hentai.org/fullimg.php?gid=42&page=1&key=fixture",
        reloadToken = "fixture",
    )
    private val requests = mutableListOf<Request>()

    @Test
    fun `only explicit originals use the native hook`() = runTest {
        val readerBytes = TestMediaFixtures.validPng("reader")
        val originalBytes = TestMediaFixtures.validPng("original")
        val fetcher = fetcher(readerBytes)
        val source = OriginalSource { SiteOriginalImage.Bytes(originalBytes) }

        val display = fetcher.fetchRawImageBytesWithReload(SiteId.EHENTAI, page, source, false, null)
        val readerOriginal = fetcher.fetchRawImageBytesWithReload(SiteId.EHENTAI, page, source, true, null)
        val download = fetcher.fetchRawImageBytesWithReload(SiteId.EHENTAI, page, source, false, null, requireOriginal = true)

        assertArrayEquals(readerBytes, display.second)
        assertArrayEquals(readerBytes, readerOriginal.second)
        assertArrayEquals(originalBytes, download.second)
        assertEquals(1, source.originalRequests)
        assertEquals(listOf(page.imageUrl, page.originalImageUrl), requests.map { it.url.toString() })
    }

    @Test
    fun `an original location uses the image client without account credentials or a page token`() = runTest {
        val originalBytes = TestMediaFixtures.validPng("cdn")
        val cdnUrl = "https://img.hath.network/original.png?sig=fixture"
        val source = OriginalSource { SiteOriginalImage.Location(cdnUrl) }

        val result = fetcher(originalBytes).fetchRawImageBytesWithReload(
            SiteId.EHENTAI, page, source, true, page.originalImageUrl, requireOriginal = true,
        )

        assertArrayEquals(originalBytes, result.second)
        assertEquals(1, source.originalRequests)
        val request = requests.single()
        assertEquals(cdnUrl, request.url.toString())
        assertEquals("https://e-hentai.org/", request.header("Referer"))
        assertNull(request.header("Cookie"))
        assertNull(request.header("Authorization"))
        assertFalse(requireNotNull(request.tag(SiteRequestTag::class.java)?.siteRequest).allowCookies)
    }

    @Test
    fun `CDN failure after native lookup never reloads or downloads a display image`() = runTest {
        val cdnUrl = "https://img.hath.network/original.png"
        val source = OriginalSource { SiteOriginalImage.Location(cdnUrl) }
        val failure = runCatching {
            fetcher(ByteArray(0), status = 500).fetchRawImageBytesWithReload(
                SiteId.EHENTAI, page, source, true, null, requireOriginal = true,
            )
        }.exceptionOrNull()

        assertTrue((failure as OriginalImageDownloadFailure).siteError is SiteException.Network)
        assertEquals(1, source.originalRequests)
        assertEquals(listOf(cdnUrl), requests.map { it.url.toString() })
    }

    @Test
    fun `missing original metadata fails before either transport is called`() = runTest {
        val bytes = TestMediaFixtures.validPng()
        val source = OriginalSource { SiteOriginalImage.Bytes(bytes) }
        val failure = runCatching {
            fetcher(bytes).fetchRawImageBytesWithReload(
                SiteId.EHENTAI, page.copy(originalImageUrl = null), source, true, null, requireOriginal = true,
            )
        }.exceptionOrNull()

        assertTrue(failure is SiteException.NotFound)
        assertEquals(0, source.originalRequests)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `a truncated native image fails structural validation without retry`() = runTest {
        val source = OriginalSource { SiteOriginalImage.Bytes(TestMediaFixtures.truncatedPng()) }
        val failure = runCatching {
            fetcher(TestMediaFixtures.validPng()).fetchRawImageBytesWithReload(
                SiteId.EHENTAI, page, source, true, null, requireOriginal = true,
            )
        }.exceptionOrNull()

        assertTrue((failure as OriginalImageDownloadFailure).siteError is SiteException.ParseError)
        assertEquals(1, source.originalRequests)
        assertTrue(requests.isEmpty())
    }

    private fun fetcher(bytes: ByteArray, status: Int = 200): GalleryImageFetcher = GalleryImageFetcher(
        imageClient = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message("Fixture")
                .body(bytes.toResponseBody())
                .build()
        }.build(),
        siteRegistryProvider = { SiteRegistry(emptyList()) },
        unscrambler = JmcomicBitmapUnscrambler(),
        requireAndroidImageDecoder = false,
        hostPacer = null,
        errorReporter = null,
    )

    private class OriginalSource(fetch: suspend () -> SiteOriginalImage) : GallerySource {
        var originalRequests = 0
            private set

        override val originalImageSource = SiteOriginalImageSource { _, _ ->
            originalRequests++
            fetch()
        }

        override suspend fun loadGalleryDetail(url: String): GalleryDetail = error("Unexpected gallery load")

        override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean): GalleryPage =
            error("Unexpected page load")

        override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean): GalleryPage =
            error("Unexpected page reload")

        override fun reloadUrlOnError(cause: SiteException, page: GalleryPage): String? =
            page.pageUrl.takeIf { cause is SiteException.Network }
    }
}
