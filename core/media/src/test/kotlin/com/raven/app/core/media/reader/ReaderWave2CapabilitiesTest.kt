package com.raven.app.core.media.reader

import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.media.TestMediaFixtures
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import com.raven.app.core.network.RavenHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderWave2CapabilitiesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // ---- 1. SpreadNavigator shiftByOne ----

    @Test
    fun `spread navigator supports shiftByOne offset correction while preserving defaults`() {
        // Default combineCover=false: [1], [2,3], [4,5], [6]
        val defaultSep = SpreadNavigator(pages = (1..6).toList(), spread = 2, combineCover = false)
        assertEquals(listOf(listOf(1), listOf(2, 3), listOf(4, 5), listOf(6)), defaultSep.sheets)

        // shiftByOne=true with combineCover=false -> [1,2], [3,4], [5,6]
        val shiftedSep = SpreadNavigator(pages = (1..6).toList(), spread = 2, combineCover = false, shiftByOne = true)
        assertEquals(listOf(listOf(1, 2), listOf(3, 4), listOf(5, 6)), shiftedSep.sheets)
        assertEquals(0, shiftedSep.sheetIndex(2))
        assertEquals(3, shiftedSep.adjacentPage(2, forward = true))

        // shiftByOne=true with combineCover=true -> [1], [2,3], [4,5], [6]
        val shiftedCombined = SpreadNavigator(pages = (1..6).toList(), spread = 2, combineCover = true, shiftByOne = true)
        assertEquals(listOf(listOf(1), listOf(2, 3), listOf(4, 5), listOf(6)), shiftedCombined.sheets)

        // Non-1 start (selective download [2,3,4,5]) with shiftByOne=true -> [2], [3,4], [5]
        val partialShifted = ReaderGeometry.computeSpreadPairs(
            pages = listOf(2, 3, 4, 5),
            spread = 2,
            combineCover = false,
            shiftByOne = true,
        )
        assertEquals(listOf(listOf(2), listOf(3, 4), listOf(5)), partialShifted)

        // Spread=1 ignores shiftByOne
        assertEquals(
            listOf(listOf(1), listOf(2), listOf(3)),
            ReaderGeometry.computeSpreadPairs(pageCount = 3, spread = 1, combineCover = false, shiftByOne = true),
        )
    }

    // ---- 2. AutoWebtoonDetector ----

    @Test
    fun `auto webtoon detector classifies tall strips and ignores normal manga or single outliers`() {
        // 3 tall webtoon pages (H/W >= 1.85)
        assertTrue(
            AutoWebtoonDetector.isWebtoon(
                listOf(
                    PageDimensions(800, 2400), // 3.0
                    PageDimensions(800, 2000), // 2.5
                    PageDimensions(800, 1600), // 2.0
                ),
            ),
        )

        // Normal cover + 2 tall webtoon strips -> median is 2.4 >= 1.85 -> true
        assertTrue(
            AutoWebtoonDetector.isWebtoon(
                listOf(
                    PageDimensions(1000, 1400), // 1.4 cover
                    PageDimensions(800, 1920),  // 2.4
                    PageDimensions(800, 2400),  // 3.0
                ),
            ),
        )

        // Standard manga pages (~1.42) -> false
        assertFalse(
            AutoWebtoonDetector.isWebtoon(
                listOf(
                    PageDimensions(1000, 1420),
                    PageDimensions(1000, 1410),
                    PageDimensions(1000, 1430),
                ),
            ),
        )

        // Single tall outlier among 2 standard pages -> median is 1.4 -> false
        assertFalse(
            AutoWebtoonDetector.isWebtoon(
                listOf(
                    PageDimensions(800, 2400),  // 3.0 outlier
                    PageDimensions(1000, 1400), // 1.4
                    PageDimensions(1000, 1400), // 1.4
                ),
            ),
        )

        // Width/Height ratios map from ReaderBufferState.ratios (W/H = 0.5 => H/W = 2.0 >= 1.85)
        assertTrue(
            AutoWebtoonDetector.isWebtoonFromWidthToHeightRatios(
                mapOf(1 to 0.7f, 2 to 0.5f, 3 to 0.4f, 4 to 1.0f),
            ),
        )

        // Empty or invalid inputs return false safely
        assertFalse(AutoWebtoonDetector.isWebtoon(emptyList()))
        assertFalse(AutoWebtoonDetector.isWebtoon(listOf(PageDimensions(0, 100), PageDimensions(-1, 500))))
    }

    // ---- 3. ReaderEdgeColorSampler ----

    private class ArrayPixelReader(
        override val width: Int,
        override val height: Int,
        private val pixels: IntArray,
    ) : PagePixelLineReader {
        override fun readLine(horizontal: Boolean, x: Int, y: Int, count: Int, dest: IntArray) {
            if (horizontal) {
                System.arraycopy(pixels, y * width + x, dest, 0, count)
            } else {
                for (i in 0 until count) {
                    dest[i] = pixels[(y + i) * width + x]
                }
            }
        }
    }

    @Test
    fun `edge color sampler averages 4px border and darkens for OLED while ignoring center`() {
        val w = 32
        val h = 32
        // Pure white 4px border + bright red interior (interior must be ignored)
        val whiteBorder = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (x < 4 || x >= w - 4 || y < 4 || y >= h - 4) 0xFFFFFFFF.toInt() else 0xFFFF0000.toInt()
        }
        val sampledWhite = ReaderEdgeColorSampler.sample(ArrayPixelReader(w, h, whiteBorder))
        val wr = (sampledWhite ushr 16) and 0xFF
        val wg = (sampledWhite ushr 8) and 0xFF
        val wb = sampledWhite and 0xFF
        assertEquals(0xFF, (sampledWhite ushr 24) and 0xFF)
        assertEquals(wr, wg)
        assertEquals(wg, wb)
        assertTrue("Expected darkened OLED charcoal <= 48, got $wr", wr in 1..ReaderEdgeColorSampler.DEFAULT_MAX_CHANNEL)

        // Pure black border stays true OLED black
        val blackBorder = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (x < 4 || x >= w - 4 || y < 4 || y >= h - 4) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        assertEquals(0xFF000000.toInt(), ReaderEdgeColorSampler.sample(ArrayPixelReader(w, h, blackBorder)))

        // Blue border preserves subtle blue hue
        val blueBorder = IntArray(w * h) { 0xFF2040E0.toInt() }
        val sampledBlue = ReaderEdgeColorSampler.sample(ArrayPixelReader(w, h, blueBorder))
        val br = (sampledBlue ushr 16) and 0xFF
        val bg = (sampledBlue ushr 8) and 0xFF
        val bb = sampledBlue and 0xFF
        assertTrue(bb > bg && bg > br && bb <= ReaderEdgeColorSampler.DEFAULT_MAX_CHANNEL)

        // Empty / fully transparent falls back to HarmonyOS Dark
        val transparent = IntArray(w * h) { 0x00000000 }
        assertEquals(
            ReaderEdgeColorSampler.DEFAULT_OLED_FALLBACK_ARGB,
            ReaderEdgeColorSampler.sample(ArrayPixelReader(w, h, transparent)),
        )
    }

    // ---- 4. ReaderBuffer adaptive budget, guaranteed anchor+1, and anchor-error non-blocking ----

    private data class FakePage(val page: Int, val bytes: Long)

    @Test
    fun `reader buffer recommends adaptive device budgets and guarantees anchor plus 1 retention`() = runTest {
        assertEquals(48L * 1024L * 1024L, ReaderBuffer.recommendedOffscreenBudgetBytes(false, 440, 411))
        assertEquals(64L * 1024L * 1024L, ReaderBuffer.recommendedOffscreenBudgetBytes(false, 240, 600))
        assertEquals(96L * 1024L * 1024L, ReaderBuffer.recommendedOffscreenBudgetBytes(false, 320, 800))
        assertEquals(32L * 1024L * 1024L, ReaderBuffer.recommendedOffscreenBudgetBytes(true, 320, 800))

        // Single 32 MiB page exceeds 24 MiB budget: anchor + 1 (page 2) MUST still be retained!
        val thirtyTwoMiB = 32L * 1024L * 1024L
        val buffer = ReaderBuffer(
            pageNumbers = (1..5).toList(),
            scope = this,
            byteSizeOf = { it.bytes },
            offscreenBudgetBytes = 24L * 1024L * 1024L,
            maxConcurrency = 2,
            prefetchAhead = 3,
            loader = { page, _ -> FakePage(page, thirtyTwoMiB) },
        )

        buffer.updateWindow(page = 1, visible = setOf(1))
        advanceUntilIdle()

        val pages = buffer.currentPages()
        assertTrue(1 in pages)
        assertTrue("anchor + 1 must be retained even when > offscreenBudgetBytes", 2 in pages)
        assertFalse(3 in pages)
        assertFalse(4 in pages)
        buffer.close()
    }

    @Test
    fun `reader buffer continues prefetching neighbors when anchor page fails to load`() = runTest {
        val buffer = ReaderBuffer(
            pageNumbers = (1..5).toList(),
            scope = this,
            byteSizeOf = { 1024L },
            maxConcurrency = 2,
            prefetchAhead = 2,
            loader = { page, _ ->
                if (page == 2) error("transient page 2 failure")
                FakePage(page, 1024L)
            },
        )

        buffer.updateWindow(page = 2, visible = setOf(2))
        advanceUntilIdle()

        assertTrue(2 in buffer.currentErrors())
        assertTrue("anchor - 1 should prefetch despite anchor failure", 1 in buffer.currentPages())
        assertTrue("anchor + 1 should prefetch despite anchor failure", 3 in buffer.currentPages())
        assertTrue("anchor + 2 should prefetch despite anchor failure", 4 in buffer.currentPages())
        buffer.close()
    }

    @Test
    fun `reader buffer clears a cancelled load and waits for an explicit retry`() = runTest {
        val forces = mutableListOf<Boolean>()
        val buffer = ReaderBuffer(
            pageNumbers = listOf(1),
            scope = this,
            byteSizeOf = FakePage::bytes,
            loader = { page, force ->
                forces += force
                if (forces.size == 1) throw CancellationException("cancel page")
                FakePage(page, 1024L)
            },
        )
        buffer.updateWindow(1)
        advanceUntilIdle()
        assertEquals(listOf(false), forces)
        assertTrue(buffer.currentErrors().isEmpty())
        assertTrue(buffer.state.value.loadingPages.isEmpty())
        assertTrue(buffer.currentPages().isEmpty())

        buffer.retry(1)
        advanceUntilIdle()
        assertEquals(listOf(false, true), forces)
        assertEquals(setOf(1), buffer.currentPages().keys)
        buffer.close()
    }

    // ---- 5. GalleryPageRepository incognito isolation + O(1) isDownloaded ----

    @Test
    fun `gallery page repository isolates incognito cache from disk and clears cleanly`() = runBlocking {
        val server = MockWebServer()
        val png = TestMediaFixtures.validPng("incognito-page-1")
        var incognito = true
        var leaveIncognitoDuringResolution = false
        var requestCount = 0
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                requestCount += 1
                return MockResponse().setBody(Buffer().write(png))
            }
        }
        server.start()
        try {
            val item = MediaItem(
                siteId = SiteId.NHENTAI,
                id = "incog-1",
                url = "https://example.test/g/incog-1/",
                kind = MediaKind.COMIC,
                title = "Incognito Comic",
                pageCount = 1,
            )
            val page = GalleryPage(
                index = 1,
                pageUrl = "https://example.test/g/incog-1/1/",
                imageUrl = server.url("/p1.png").toString(),
            )
            val detail = GalleryDetail(item = item, pageCount = 1, pages = listOf(page))
            val plugin = object : SitePlugin {
                override val descriptor = SiteDescriptor(
                    id = SiteId.NHENTAI,
                    displayName = "nHentai",
                    primaryKind = MediaKind.COMIC,
                    defaultHost = "example.test",
                )
                override val gallerySource = object : GallerySource {
                    override suspend fun loadGalleryDetail(url: String) = detail
                    override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean) = page
                    override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean): GalleryPage {
                        if (leaveIncognitoDuringResolution) incognito = false
                        return page
                    }
                }
            }
            val dispatchers = DefaultAppDispatchers()
            val cacheDir = tempFolder.newFolder("incog-gallery-cache")
            val storage = StorageRootManager(
                context = null,
                settingsDataStore = null,
                privateRootOverride = tempFolder.newFolder("incog-private"),
                sharedRootOverride = null,
                dispatchers = dispatchers,
            )
            val repo = GalleryPageRepository(
                context = null,
                imageClient = RavenHttpClient(),
                storageRootManager = storage,
                localLibraryImporter = LocalLibraryImporter(null, tempFolder.newFolder("incog-local"), dispatchers, requireAndroidImageDecoder = false),
                siteRegistryProvider = { SiteRegistry(listOf(plugin)) },
                dispatchers = dispatchers,
                options = GalleryPageOptions(
                    cacheRootOverride = cacheDir,
                    requireAndroidImageDecoder = false,
                    isIncognito = { siteId -> incognito && siteId == SiteId.NHENTAI },
                ),
            )

            repo.loadDetail(SiteId.NHENTAI, item.id, item.url)
            val first = repo.loadOriginalPage(detail, 1)
            assertArrayEquals(png, first.bytes)
            assertFalse(first.fromCache)
            assertEquals(1, requestCount)

            // Persistent gallery-cache directory must have ZERO files written
            assertEquals(0, cacheDir.walkTopDown().count { it.isFile })

            // Second read hits in-memory incognito cache (no network request)
            val second = repo.loadOriginalPage(detail, 1)
            assertTrue(second.fromCache)
            assertEquals(1, requestCount)

            // Clearing incognito cache drops in-memory copy so subsequent read re-fetches
            repo.clearIncognitoCache()
            val third = repo.loadOriginalPage(detail, 1)
            assertFalse(third.fromCache)
            assertEquals(2, requestCount)
            assertEquals(0, cacheDir.walkTopDown().count { it.isFile })

            repo.clearIncognitoCache()
            leaveIncognitoDuringResolution = true
            val inFlight = repo.loadOriginalPage(detail, 1)
            assertArrayEquals(png, inFlight.bytes)
            assertFalse(incognito)
            assertEquals(3, requestCount)
            assertEquals(0, cacheDir.walkTopDown().count { it.isFile })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `isDownloaded uses O(1) manifest check while isDownloadedDeep catches corrupted pages`() = runBlocking {
        val server = MockWebServer()
        val png = TestMediaFixtures.validPng("manifest-fast")
        server.enqueue(MockResponse().setBody(Buffer().write(png)))
        server.start()
        try {
            val item = MediaItem(
                siteId = SiteId.NHENTAI,
                id = "fast-1",
                url = "https://example.test/g/fast-1/",
                kind = MediaKind.COMIC,
                title = "Fast Check",
                pageCount = 1,
            )
            val page = GalleryPage(
                index = 1,
                pageUrl = "https://example.test/g/fast-1/1/",
                imageUrl = server.url("/fast1.png").toString(),
            )
            val detail = GalleryDetail(item = item, pageCount = 1, pages = listOf(page))
            val plugin = object : SitePlugin {
                override val descriptor = SiteDescriptor(
                    id = SiteId.NHENTAI,
                    displayName = "nHentai",
                    primaryKind = MediaKind.COMIC,
                    defaultHost = "example.test",
                )
                override val gallerySource = object : GallerySource {
                    override suspend fun loadGalleryDetail(url: String) = detail
                    override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean) = page
                    override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean) = page
                }
            }
            val dispatchers = DefaultAppDispatchers()
            val storage = StorageRootManager(
                context = null,
                settingsDataStore = null,
                privateRootOverride = tempFolder.newFolder("fast-private"),
                sharedRootOverride = null,
                dispatchers = dispatchers,
            )
            val repo = GalleryPageRepository(
                context = null,
                imageClient = RavenHttpClient(),
                storageRootManager = storage,
                localLibraryImporter = LocalLibraryImporter(null, tempFolder.newFolder("fast-local"), dispatchers, requireAndroidImageDecoder = false),
                siteRegistryProvider = { SiteRegistry(listOf(plugin)) },
                dispatchers = dispatchers,
                options = GalleryPageOptions(
                    cacheRootOverride = tempFolder.newFolder("fast-cache"),
                    requireAndroidImageDecoder = false,
                ),
            )

            val layout = storage.layout()
            repo.prepareDownload(item, layout)
            repo.downloadPage(detail, 1, layout)
            repo.commitDownload(SiteId.NHENTAI, item.id, layout, setOf(1))

            assertTrue(repo.isDownloaded(SiteId.NHENTAI, item.id))
            assertTrue(repo.isDownloadedDeep(SiteId.NHENTAI, item.id))

            // Corrupt page bytes on disk without removing manifest/complete marker
            val folder = repo.bookFolder(SiteId.NHENTAI, item.id, layout)
            val key = GalleryPageRepository.pageFileKey(page.pageUrl, 1)
            File(folder, "$key.image").writeBytes(TestMediaFixtures.truncatedPng())

            // O(1) manifest check stays fast and does not decode image payloads; deep check detects corruption
            assertTrue(repo.isDownloaded(SiteId.NHENTAI, item.id))
            assertFalse(repo.isDownloadedDeep(SiteId.NHENTAI, item.id))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `thumbnail fetch throttles concurrency with Semaphore(3) and writes into readingCache for reuse`() = runBlocking {
        val server = MockWebServer()
        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val totalRequests = AtomicInteger(0)
        val png = TestMediaFixtures.validPng("thumb-cache")
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                totalRequests.incrementAndGet()
                val current = inFlight.incrementAndGet()
                peakInFlight.updateAndGet { maxOf(it, current) }
                try {
                    // Simulate slight network latency so concurrent requests overlap
                    val gate = CompletableDeferred<Unit>()
                    runBlocking {
                        delay(40)
                        gate.complete(Unit)
                    }
                    return MockResponse().setBody(Buffer().write(png))
                } finally {
                    inFlight.decrementAndGet()
                }
            }
        }
        server.start()
        try {
            val pages = (1..6).map { idx ->
                GalleryPage(
                    index = idx,
                    pageUrl = "https://example.test/g/thumb-1/$idx/",
                    imageUrl = server.url("/t/$idx.png").toString(),
                )
            }
            val item = MediaItem(
                siteId = SiteId.NHENTAI,
                id = "thumb-1",
                url = "https://example.test/g/thumb-1/",
                kind = MediaKind.COMIC,
                title = "Thumb Throttle",
                pageCount = 6,
            )
            val detail = GalleryDetail(item = item, pageCount = 6, pages = pages)
            val plugin = object : SitePlugin {
                override val descriptor = SiteDescriptor(
                    id = SiteId.NHENTAI,
                    displayName = "nHentai",
                    primaryKind = MediaKind.COMIC,
                    defaultHost = "example.test",
                )
                override val gallerySource = object : GallerySource {
                    override suspend fun loadGalleryDetail(url: String) = detail
                    override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean) =
                        pages[pageIndex - 1]
                    override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean) =
                        pages.first { it.pageUrl == pageUrl }
                }
            }
            val dispatchers = DefaultAppDispatchers()
            val storage = StorageRootManager(
                context = null,
                settingsDataStore = null,
                privateRootOverride = tempFolder.newFolder("thumb-private"),
                sharedRootOverride = null,
                dispatchers = dispatchers,
            )
            val repo = GalleryPageRepository(
                context = null,
                imageClient = RavenHttpClient(),
                storageRootManager = storage,
                localLibraryImporter = LocalLibraryImporter(null, tempFolder.newFolder("thumb-local"), dispatchers, requireAndroidImageDecoder = false),
                siteRegistryProvider = { SiteRegistry(listOf(plugin)) },
                dispatchers = dispatchers,
                options = GalleryPageOptions(
                    cacheRootOverride = tempFolder.newFolder("thumb-cache"),
                    requireAndroidImageDecoder = false,
                ),
            )

            // Launch 6 concurrent thumbnail fetches; semaphore must cap peak concurrency at 3
            val fetched = (1..6).map { idx ->
                async(dispatchers.io) { repo.fetchAndCacheThumbnailOriginal(detail, idx) }
            }.awaitAll()
            assertEquals(6, fetched.size)
            assertEquals(6, totalRequests.get())
            assertTrue(
                "Peak thumbnail concurrency ${peakInFlight.get()} must not exceed ${GalleryPageRepository.THUMBNAIL_CONCURRENCY}",
                peakInFlight.get() <= GalleryPageRepository.THUMBNAIL_CONCURRENCY,
            )

            // Subsequent loadOriginalPage hits readingCache with ZERO additional HTTP requests!
            val cached = repo.loadOriginalPage(detail, 1)
            assertTrue(cached.fromCache)
            assertArrayEquals(png, cached.bytes)
            assertEquals(6, totalRequests.get())
        } finally {
            server.shutdown()
        }
    }
}
