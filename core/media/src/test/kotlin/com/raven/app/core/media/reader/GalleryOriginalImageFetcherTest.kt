package com.raven.app.core.media.reader

import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.media.TestMediaFixtures
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.SiteRequestTag
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.SiteOriginalImage
import com.raven.app.core.sitespi.SiteOriginalImageSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.test.StandardTestDispatcher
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GalleryOriginalImageFetcherTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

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

    @Test
    fun restoredBlockAlbumUsesItsDetailEvenWhenTheReaderHasAPageHint() = runTest {
        val item = MediaItem(
            SiteId.FOURKHD, "album", "https://www.4khd.com/content/14/album.html", MediaKind.PHOTO, "Album",
            extra = mapOf("albumBlockSize" to "20"),
        )
        val last = GalleryPage(21, "${item.url}/2#21-2-0", "")
        val restored = GalleryDetail(item, pageCount = 21, pages = listOf(last))
        val source = object : GallerySource by OriginalSource({ error("No original") }) {
            override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean): GalleryPage {
                assertSame(restored, detail)
                assertEquals(21, pageIndex)
                assertTrue(forceReload)
                return last.copy(imageUrl = "https://pic.4khd.com/21.webp")
            }
        }
        val resolved = fetcher(byteArrayOf()).resolveOnlineGalleryPage(restored, 21, last.pageUrl, source, false, true)
        assertEquals("https://pic.4khd.com/21.webp", resolved.imageUrl)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `reader original page lookup does not retry a cancelled site request`() = runTest {
        val siteId = SiteId.EHENTAI
        val item = MediaItem(siteId, "42", "https://e-hentai.org/g/42/test/", MediaKind.COMIC, "Gallery")
        val detail = GalleryDetail(item, pageCount = 1, pages = listOf(page))
        val cancellation = SiteException.Cancelled(siteId = siteId)
        val plugin = object : SitePlugin {
            override val descriptor = SiteDescriptor(
                id = siteId, displayName = "Example Gallery", primaryKind = MediaKind.COMIC, defaultHost = "e-hentai.org",
            )
            override val gallerySource = object : GallerySource {
                override suspend fun loadGalleryDetail(url: String): GalleryDetail = detail
                override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean): GalleryPage =
                    error("Cancelled lookups must never refresh gallery pages")

                override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean): GalleryPage {
                    assertTrue(preferOriginal)
                    assertFalse(forceReload)
                    throw cancellation
                }
            }
        }
        val dispatchers = CustomAppDispatchers(StandardTestDispatcher(testScheduler))
        val repo = GalleryPageRepository(
            context = null,
            imageClient = OkHttpClient.Builder().addInterceptor { error("Unexpected image request") }.build(),
            storageRootManager = StorageRootManager(null, null, privateRootOverride = tempFolder.newFolder()),
            localLibraryImporter = LocalLibraryImporter(null, tempFolder.newFolder()),
            siteRegistryProvider = { SiteRegistry(listOf(plugin)) },
            dispatchers = dispatchers,
            options = GalleryPageOptions(
                cacheRootOverride = tempFolder.newFolder(),
                requireAndroidImageDecoder = false,
            ),
        )

        val failure = runCatching { repo.loadOriginalPage(detail, 1, preferOriginal = true) }.exceptionOrNull()
        assertSame(cancellation, failure)
    }

    @Test
    fun `loadOriginalPage flags fellBackFromOriginal when preferOriginal lacks originalImageUrl`() = runTest {
        val siteId = SiteId.EHENTAI
        val item = MediaItem(siteId, "43", "https://e-hentai.org/g/43/test/", MediaKind.COMIC, "Gallery")
        val pageWithoutOriginal = page.copy(originalImageUrl = null)
        val detail = GalleryDetail(item, pageCount = 2, pages = listOf(pageWithoutOriginal, page.copy(index = 2)))
        val plugin = object : SitePlugin {
            override val descriptor = SiteDescriptor(
                id = siteId, displayName = "Example Gallery", primaryKind = MediaKind.COMIC, defaultHost = "e-hentai.org",
            )
            override val gallerySource = object : GallerySource {
                override suspend fun loadGalleryDetail(url: String): GalleryDetail = detail
                override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean): GalleryPage =
                    detail.pages.first { it.index == pageIndex }
                override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean): GalleryPage =
                    detail.pages.first { it.pageUrl == pageUrl }
            }
        }
        val dispatchers = CustomAppDispatchers(StandardTestDispatcher(testScheduler))
        val repo = GalleryPageRepository(
            context = null,
            imageClient = OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(TestMediaFixtures.validPng("fallback").toResponseBody())
                    .build()
            }.build(),
            storageRootManager = StorageRootManager(null, null, privateRootOverride = tempFolder.newFolder()),
            localLibraryImporter = LocalLibraryImporter(null, tempFolder.newFolder()),
            siteRegistryProvider = { SiteRegistry(listOf(plugin)) },
            dispatchers = dispatchers,
            options = GalleryPageOptions(
                cacheRootOverride = tempFolder.newFolder(),
                requireAndroidImageDecoder = false,
            ),
        )

        val fallbackResult = repo.loadOriginalPage(detail, 1, preferOriginal = true)
        assertTrue(fallbackResult.fellBackFromOriginal)

        val originalResult = repo.loadOriginalPage(detail, 2, preferOriginal = true)
        assertFalse(originalResult.fellBackFromOriginal)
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
