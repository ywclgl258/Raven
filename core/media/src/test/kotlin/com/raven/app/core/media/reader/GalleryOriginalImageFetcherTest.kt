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
import com.raven.app.core.network.RavenHttpClient
import com.raven.app.core.sitespi.CbcImageTransportHook
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.ImageUnscrambler
import com.raven.app.core.sitespi.SiteOriginalImage
import com.raven.app.core.sitespi.SiteOriginalImageSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GalleryOriginalImageFetcherTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var clientTls: HandshakeCertificates
    private lateinit var page: GalleryPage
    private var responseBytes: ByteArray = byteArrayOf()
    private var responseStatus: Int = 200
    private val requests = mutableListOf<RecordedRequest>()
    private val cookiesLoaded = mutableListOf<HttpUrl>()

    @Before
    fun setUp() {
        val cert = HeldCertificate.Builder()
            .addSubjectAlternativeName("e-hentai.org")
            .addSubjectAlternativeName("img.hath.network")
            .build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        server = MockWebServer()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return MockResponse().setResponseCode(responseStatus).setBody(Buffer().write(responseBytes))
            }
        }
        server.start()
        page = GalleryPage(
            index = 1,
            pageUrl = "https://e-hentai.org:${server.port}/s/aaaa0001/42-1?nl=fixture",
            imageUrl = "https://img.hath.network:${server.port}/display.png",
            originalImageUrl = "https://e-hentai.org:${server.port}/fullimg.php?gid=42&page=1&key=fixture",
            reloadToken = "fixture",
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun testClient(failOnRequest: Boolean = false): RavenHttpClient = RavenHttpClient(
        dns = Dns {
            if (failOnRequest) error("Unexpected image request")
            listOf(InetAddress.getLoopbackAddress())
        },
        trustManager = clientTls.trustManager,
        cookieJar = object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                cookiesLoaded += url
                return listOf(Cookie.Builder().name("ipb_session_id").value("secret").hostOnlyDomain(url.host).build())
            }
        },
    )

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
        assertEquals(
            listOf("/display.png", "/fullimg.php?gid=42&page=1&key=fixture"),
            requests.map { it.path },
        )
    }

    @Test
    fun `an original location rejects non-443 ports and standard image fetches send no account cookies`() = runTest {
        val originalBytes = TestMediaFixtures.validPng("cdn")
        val nonStandardCdnUrl = "https://img.hath.network:${server.port}/original.png?sig=fixture"
        val badSource = OriginalSource { SiteOriginalImage.Location(nonStandardCdnUrl) }

        val rejected = runCatching {
            fetcher(originalBytes).fetchRawImageBytesWithReload(
                SiteId.EHENTAI, page, badSource, true, page.originalImageUrl, requireOriginal = true,
            )
        }.exceptionOrNull()
        assertTrue((rejected as OriginalImageDownloadFailure).siteError is SiteException.ParseError)
        assertTrue(requests.isEmpty())

        // Standard image read over HTTPS verifies Referer and strict cookie isolation.
        val result = fetcher(originalBytes).fetchRawImageBytesWithReload(
            SiteId.EHENTAI, page, OriginalSource { error("No original") }, false, page.pageUrl,
        )
        assertArrayEquals(originalBytes, result.second)
        val request = requests.single()
        assertEquals("/display.png", request.path)
        assertEquals("https://e-hentai.org:${server.port}/", request.getHeader("Referer"))
        assertNull(request.getHeader("Cookie"))
        assertNull(request.getHeader("Authorization"))
        assertTrue(cookiesLoaded.isEmpty())
    }

    @Test
    fun `CDN failure after native lookup never reloads or downloads a display image`() = runTest {
        val cdnUrl = "https://img.hath.network:${server.port}/original.png"
        val source = OriginalSource { SiteOriginalImage.Location(cdnUrl) }
        val failure = runCatching {
            fetcher(ByteArray(0), status = 500).fetchRawImageBytesWithReload(
                SiteId.EHENTAI, page, source, true, null, requireOriginal = true,
            )
        }.exceptionOrNull()

        assertTrue((failure as OriginalImageDownloadFailure).siteError is SiteException.ParseError)
        assertEquals(1, source.originalRequests)
        assertTrue(requests.isEmpty())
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
            imageClient = testClient(failOnRequest = true),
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
        responseBytes = TestMediaFixtures.validPng("fallback")
        responseStatus = 200
        val repo = GalleryPageRepository(
            context = null,
            imageClient = testClient(),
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

    @Test
    fun nativePlainAndOriginalResponsesKeepTheValidatedFileThroughPublication() = runTest {
        val source = object : GallerySource by OriginalSource({ error("No original hook") }) {
            override val originalImageSource: SiteOriginalImageSource? = null
        }
        for (original in listOf(false, true)) {
            val bytes = TestMediaFixtures.validPng("direct-$original")
            val folder = tempFolder.newFolder()
            val staged = stageGalleryPage(folder)
            val (resolved, result) = fetcher(bytes).fetchWithReload(
                SiteId.EHENTAI, page, source, original, null, original, ImageUnscrambler.None, staged,
            )
            check(result is GalleryImageResponse.Staged)
            assertSame(staged, result.file)
            assertEquals(bytes.size.toLong(), result.length)
            val key = downloadPageFileKey(resolved.pageUrl, resolved.index)
            publishSavedPage(folder, key, resolved, result, Json)
            assertFalse(staged.exists())
            val saved = checkNotNull(readDownloadedPage(folder, page.pageUrl, 1, Json, quality = null))
            assertTrue(saved.isValid(requireAndroidDecoder = false))
            assertArrayEquals(bytes, saved.file.readBytes())
        }
        assertEquals(listOf("/display.png", "/fullimg.php?gid=42&page=1&key=fixture"), requests.map { it.path })
        assertTrue(requests.all { it.getHeader("Cookie") == null })
    }

    @Test
    fun cancellationOrChangedStagingLengthCannotReplaceAnExistingPage() = runTest {
        val folder = tempFolder.newFolder()
        val key = downloadPageFileKey(page.pageUrl, 1)
        val previous = TestMediaFixtures.validPng("before")
        writeSavedPage(folder, key, page, previous, Json)
        val staged = stageGalleryPage(folder).apply { writeBytes(TestMediaFixtures.validPng("after")) }
        val pending = GalleryImageResponse.Staged(staged, staged.length())
        val job = launch {
            cancel()
            publishSavedPage(folder, key, page, pending, Json)
        }
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(staged.exists())
        staged.appendBytes(byteArrayOf(0))
        val failure = runCatching { publishSavedPage(folder, key, page, pending, Json) }.exceptionOrNull()
        assertTrue(failure is GalleryStorageException)
        val saved = checkNotNull(readDownloadedPage(folder, page.pageUrl, 1, Json, quality = null))
        assertTrue(saved.isValid(requireAndroidDecoder = false))
        assertArrayEquals(previous, saved.file.readBytes())
    }

    @Test
    fun cbcDownloadStagesPlaintextAndClearsTheRequestKeyWithoutCallingTheBufferHook() = runTest {
        val plain = TestMediaFixtures.validPng("cbc")
        val key = ByteArray(32) { (it + 1).toByte() }
        val iv = ByteArray(16) { (it + 2).toByte() }
        val encrypted = iv + Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            doFinal(plain)
        }
        val source = OriginalSource { error("No original") }
        val plugin = object : SitePlugin {
            override val descriptor = SiteDescriptor(
                id = SiteId.EHENTAI, displayName = "Example Gallery", primaryKind = MediaKind.COMIC, defaultHost = "e-hentai.org",
            )
            override val gallerySource = source
            override val mediaTransportHook = object : CbcImageTransportHook {
                override fun requiresFullResponseUnwrap(url: String) = true
                override fun imageDrainKey(url: String): ByteArray = key
                override fun unwrapMediaBytes(url: String, bytes: ByteArray) = error("Plaintext was read back into the JVM")
            }
        }
        val staged = stageGalleryPage(tempFolder.newFolder())
        val (_, result) = fetcher(encrypted, registry = SiteRegistry(listOf(plugin))).fetchWithReload(
            SiteId.EHENTAI, page, source, false, null, false, ImageUnscrambler.None, staged,
        )
        check(result is GalleryImageResponse.Staged)
        assertEquals(plain.size.toLong(), result.length)
        assertArrayEquals(plain, staged.readBytes())
        assertTrue(key.all { it == 0.toByte() })
        assertEquals(1, requests.size)
    }

    @Test
    fun invalidPageLeavesPreviousFileIntactAndReloadPublishesOnceUnderTheOriginalLink() = runTest {
        val site = SiteId.EHENTAI
        val item = MediaItem(site, "42", "https://e-hentai.org/g/42/test/", MediaKind.COMIC, "Gallery")
        val detail = GalleryDetail(item, pageCount = 1, pages = listOf(page))
        val replacement = TestMediaFixtures.validPng("replacement")
        var recover = false
        val plugin = object : SitePlugin {
            override val descriptor = SiteDescriptor(
                id = site, displayName = "Example Gallery", primaryKind = MediaKind.COMIC, defaultHost = "e-hentai.org",
            )
            override val gallerySource = object : GallerySource by OriginalSource({ error("No original") }) {
                override fun reloadUrlOnError(cause: SiteException, page: GalleryPage): String? =
                    if (recover && cause is SiteException.Network) page.pageUrl else null

                override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean): GalleryPage {
                    assertTrue(forceReload)
                    responseBytes = replacement
                    return page.copy(pageUrl = "$pageUrl&refresh=1", imageUrl = page.imageUrl.replace("display.png", "fresh.png"))
                }
            }
        }
        val repo = GalleryPageRepository(
            context = null,
            imageClient = testClient(),
            storageRootManager = StorageRootManager(null, null, privateRootOverride = tempFolder.newFolder()),
            localLibraryImporter = LocalLibraryImporter(null, tempFolder.newFolder()),
            siteRegistryProvider = { SiteRegistry(listOf(plugin)) },
            dispatchers = CustomAppDispatchers(StandardTestDispatcher(testScheduler)),
            options = GalleryPageOptions(cacheRootOverride = tempFolder.newFolder(), requireAndroidImageDecoder = false),
        )
        val folder = repo.bookFolder(site, item.id, repo.downloadLayout()).apply { mkdirs() }
        val previous = TestMediaFixtures.validPng("previous")
        val target = File(folder, "${downloadPageFileKey(page.pageUrl, 1)}.image").apply { writeBytes(previous) }
        responseBytes = TestMediaFixtures.truncatedPng()
        assertTrue(runCatching { repo.downloadPage(detail, 1) }.exceptionOrNull() is SiteException.Network)
        assertArrayEquals(previous, target.readBytes())
        assertTrue(folder.listFiles().orEmpty().none { it.extension == "part" })
        recover = true
        val saved = repo.downloadPage(detail, 1)
        assertEquals(page.pageUrl, saved.first.pageUrl)
        assertEquals(replacement.size.toLong(), saved.second)
        assertArrayEquals(replacement, target.readBytes())
        assertTrue(folder.listFiles().orEmpty().none { it.extension == "part" })
        assertEquals(saved, repo.downloadPage(detail, 1))
        assertEquals(listOf("/display.png", "/display.png", "/fresh.png"), requests.map { it.path })
    }

    private fun fetcher(bytes: ByteArray, status: Int = 200, registry: SiteRegistry = SiteRegistry(emptyList())): GalleryImageFetcher {
        responseBytes = bytes
        responseStatus = status
        return GalleryImageFetcher(
            imageClient = testClient(),
            siteRegistryProvider = { registry },
            unscrambler = JmcomicBitmapUnscrambler(),
            requireAndroidImageDecoder = false,
            hostPacer = null,
            errorReporter = null,
        )
    }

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
