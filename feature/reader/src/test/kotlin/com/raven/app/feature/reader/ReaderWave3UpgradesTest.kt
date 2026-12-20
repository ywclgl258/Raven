package com.raven.app.feature.reader

import android.net.Uri
import app.cash.turbine.test
import com.raven.app.core.database.entity.SeriesFollowEntity
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.media.reader.ReaderBuffer
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderWave3UpgradesTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    // ---- 1. P0-02: ReaderAppendedChapterCache.trimAround clears bufferState while keeping ratios ----

    @Test
    fun `trimAround evicts bufferState to release bitmaps while preserving pageAspectRatios`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            val chap1 = makeStripChapter("chap-1", pageCount = 3)
            val chap2 = makeStripChapter("chap-2", pageCount = 3)
            val chap3 = makeStripChapter("chap-3", pageCount = 3)
            val stateFlow = MutableStateFlow(
                ReaderUiState(
                    siteId = SiteId.MANGACOPY,
                    mediaId = "primary",
                    url = "https://mangacopy.example/primary",
                    offlineOnly = false,
                    appendedChapters = listOf(chap1, chap2, chap3),
                ),
            )
            val loadedPages = mutableListOf<Pair<String, Int>>()
            val loader = FakeReaderPageLoader(
                detailLoader = { _, _, _, _ -> error("unused") },
                pageHandler = { d, pageIdx, _, _ ->
                    loadedPages += d.item.id to pageIdx
                    LoadedReaderPage(
                        page = d.pages.first { it.index == pageIdx },
                        bitmap = null,
                        pixelWidth = 800,
                        pixelHeight = 1600,
                        byteSize = 4L * 1024L * 1024L,
                        fromCache = false,
                    )
                },
            )
            val cacheScope = CoroutineScope(SupervisorJob() + mainDispatcherRule.dispatcher)
            val cache = ReaderAppendedChapterCache(
                scope = cacheScope,
                dispatchers = harness.dispatchers,
                pageLoader = loader,
                uiState = { stateFlow.value },
                update = { transform -> stateFlow.value = transform(stateFlow.value) },
                memoryBudgetBytes = { 64L * 1024L * 1024L },
                maxConcurrency = { 2 },
                prefetchAhead = { 3 },
                autoTrim = ReaderAutoTrim(stateFlow) { transform -> stateFlow.value = transform(stateFlow.value) },
            )

            cache.attach(chap1, preferOriginal = false)
            cache.attach(chap2, preferOriginal = false)
            cache.attach(chap3, preferOriginal = false)
            advanceUntilIdle()

            // All 3 chapters populated bufferState.pages and ratios
            assertTrue(stateFlow.value.appendedChapters[0].bufferState.pages.isNotEmpty())
            assertEquals(0.5f, stateFlow.value.appendedChapters[0].pageAspectRatios[1]!!, 0.001f)

            // Active chapter moves to chap-3 with keepRadius = 1 -> chap-1 must be evicted
            cache.trimAround(
                activeChapterId = "chap-3",
                orderedChapterIds = listOf("chap-1", "chap-2", "chap-3"),
                keepRadius = 1,
            )
            advanceUntilIdle()

            val evictedChap1 = stateFlow.value.appendedChapters[0]
            assertNull(cache.bufferFor("chap-1"))
            assertTrue("evicted chapter bufferState.pages must be cleared to prevent OOM", evictedChap1.bufferState.pages.isEmpty())
            assertEquals("aspect ratios must survive eviction to avoid scroll height jump", 0.5f, evictedChap1.pageAspectRatios[1]!!, 0.001f)
            assertTrue(stateFlow.value.appendedChapters[2].bufferState.pages.isNotEmpty())

            // Reattaching evicted chapter at explicit initialPage = 3 starts window at page 3 (P1-R4 #6)
            loadedPages.clear()
            cache.attach(evictedChap1, preferOriginal = false, initialPage = 3, initialVisible = setOf(3))
            advanceUntilIdle()
            assertEquals(3, stateFlow.value.appendedChapters[0].bufferState.anchorPage)
            assertTrue(3 in stateFlow.value.appendedChapters[0].bufferState.pages)

            cache.closeAll()
            cacheScope.cancel()
        }

    // ---- 2. P0-16: Window ownership token prevents outgoing screen from clobbering incoming screen ----

    @Test
    fun `outgoing reader window session release does not clobber incoming reader session`() {
        ReaderWindowOwnership.resetForTest()
        val nav = RecordingReaderNavigator()
        var volumeHandler: ((Boolean, Boolean) -> Boolean)? = null

        val sessionA = nav.acquireWindowSession("token-A") { volumeHandler = it }
        sessionA.setSystemBarsVisible(false)
        sessionA.setReaderBrightness(0.4f)
        sessionA.setKeepScreenOn(true)
        sessionA.registerVolumeKeyHandler { _, _ -> true }

        // Incoming reader B mounts before outgoing reader A's onDispose runs
        val sessionB = nav.acquireWindowSession("token-B") { volumeHandler = it }
        val handlerB: (Boolean, Boolean) -> Boolean = { _, _ -> true }
        sessionB.setSystemBarsVisible(false)
        sessionB.setReaderBrightness(0.8f)
        sessionB.setKeepScreenOn(true)
        sessionB.registerVolumeKeyHandler(handlerB)

        // Departing reader A disposes: must NOT reset B's window state or volume key listener
        sessionA.release()
        assertEquals(false, nav.lastSystemBarsVisible)
        assertEquals(0.8f, nav.lastBrightness!!, 0.001f)
        assertEquals(true, nav.lastKeepScreenOn)
        assertTrue(volumeHandler === handlerB)

        // When reader B finally exits, defaults are restored
        sessionB.release()
        assertEquals(true, nav.lastSystemBarsVisible)
        assertEquals(-1f, nav.lastBrightness!!, 0.001f)
        assertEquals(false, nav.lastKeepScreenOn)
        assertNull(volumeHandler)
    }

    // ---- 3. RC-7 / P1-R4 / P1-R8: Appended chapter context, volume keys, render-ready & series read sync ----

    @Test
    fun `appended strip chapter drives adjacent chapters, volume keys, and render readiness`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            val chapters = (1..4).map { idx ->
                MediaItem(
                    siteId = SiteId.MANGACOPY,
                    id = "chap-$idx",
                    url = "https://mangacopy.example/chapter/$idx",
                    kind = MediaKind.SERIAL_COMIC,
                    title = "第 $idx 话",
                    pageCount = 3,
                )
            }
            val details = chapters.associate { it.id to serialDetailOf(it, pageCount = 3) }
            val loader = FakeReaderPageLoader(
                detailLoader = { _, id, _, _ ->
                    OfflineGallerySnapshot(details.getValue(id), emptyList(), emptyList(), "", false)
                },
            )
            val vm = createReaderViewModel(
                harness = harness,
                detail = details.getValue("chap-1"),
                loader = loader,
                chapterLoader = SerialChapterLoader { _, _ -> chapters },
                persistenceScope = backgroundScope,
            )
            advanceUntilIdle()
            vm.setReadingMode(ReaderMode.STRIP)
            vm.setVolumeKeyPaging(true)
            advanceUntilIdle()

            // Append chapter 2 and chapter 3 seamlessly
            vm.onStripEndReached()
            advanceUntilIdle()
            vm.onStripEndReached()
            advanceUntilIdle()
            assertEquals(listOf("chap-2", "chap-3"), vm.uiState.value.appendedChapters.map { it.mediaId })

            // Move viewport into appended chapter 3, page 1
            vm.onStripViewportProgress(
                anchorChapterId = "chap-3",
                anchorPage = 1,
                visiblePagesByChapter = mapOf("chap-3" to setOf(1)),
                scrollOffsetPx = 0,
                remainingItemsToBottom = 10,
            )
            advanceUntilIdle()

            // Single source of truth checks:
            assertEquals("chap-3", vm.uiState.value.displayMediaId)
            assertEquals(chapters[1], vm.uiState.value.effectivePreviousChapter)
            assertEquals(chapters[3], vm.uiState.value.effectiveNextChapter)
            assertTrue(vm.uiState.value.isCurrentPageRenderReady)

            // Volume Down advances to chap-3 page 2 (must NOT jump back to chap-1!)
            vm.handledEvents().test {
                assertTrue(vm.handleVolumeKey(up = false, isLongPress = false))
                val scrollEvent = awaitItem() as ReaderEvent.ScrollToPage
                assertEquals("chap-3", scrollEvent.chapterId)
                assertEquals(2, scrollEvent.page)

                // Next chapter from chap-3 opens chap-4 (not chap-2!)
                vm.openNextChapter()
                advanceUntilIdle()
                val chapterEvent = awaitItem() as ReaderEvent.OpenChapter
                assertEquals("chap-4", chapterEvent.nextItem.id)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `completing serial chapter in paged mode records series chapter read`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            val parent = RavenRoute.ReaderParent("series-99", "Test Series", "https://mangacopy.example/s/99")
            harness.seriesFollowDao.upsert(
                SeriesFollowEntity(
                    siteId = SiteId.MANGACOPY.value,
                    seriesId = parent.seriesId,
                    title = parent.title,
                    url = parent.url,
                    createdAt = 1L,
                ),
            )
            val chapters = (1..2).map { idx ->
                MediaItem(
                    siteId = SiteId.MANGACOPY,
                    id = "series-99:c$idx",
                    url = "https://mangacopy.example/s/99/c$idx",
                    kind = MediaKind.SERIAL_COMIC,
                    title = "第 $idx 话",
                    pageCount = 2,
                )
            }
            val detail = serialDetailOf(chapters[0], pageCount = 2)
            val vm = createReaderViewModel(
                harness = harness,
                detail = detail,
                loader = FakeReaderPageLoader(
                    detailLoader = { _, _, _, _ -> OfflineGallerySnapshot(detail, emptyList(), emptyList(), "", false) },
                ),
                chapterLoader = SerialChapterLoader { _, _ -> chapters },
                persistenceScope = backgroundScope,
                parent = parent,
            )
            advanceUntilIdle()
            vm.setReadingMode(ReaderMode.LTR)
            advanceUntilIdle()

            // Advance to final page (page 2 of 2) and flush progress
            vm.onVisiblePagesChanged(anchorPage = 2, visiblePages = setOf(2))
            vm.controllers.progress.flushNow()
            advanceUntilIdle()

            val follow = harness.seriesFollowDao.getOne(SiteId.MANGACOPY.value, parent.seriesId)
            assertNotNull(follow)
            assertTrue(
                "completing a serial chapter in LTR mode must record it in series follow",
                chapters[0].id in follow!!.seenChapterIds,
            )
        }

    // ---- 4. SPREAD shiftByOne & reorder anti-jump ----

    @Test
    fun `spread shiftByOne syncs spreadPageShift and reorder alignment lock prevents jump`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            val detail = sampleGalleryDetail(SiteId.NHENTAI, mediaId = "spread-book", pageCount = 6)
            val vm = createReaderViewModel(
                harness = harness,
                detail = detail,
                loader = FakeReaderPageLoader(
                    detailLoader = { _, _, _, _ -> OfflineGallerySnapshot(detail, emptyList(), emptyList(), "", false) },
                    pageHandler = { d, pageIdx, _, _ ->
                        val page = d.pages.first { it.index == pageIdx }
                        LoadedReaderPage(
                            page = page,
                            bitmap = null,
                            pixelWidth = page.width ?: 800,
                            pixelHeight = page.height ?: 1200,
                            byteSize = 1024L * 1024L,
                            fromCache = false,
                        )
                    },
                ),
                persistenceScope = backgroundScope,
            )
            advanceUntilIdle()
            vm.onViewportOrientationChanged(isLandscape = true)
            vm.setReadingMode(ReaderMode.SPREAD)
            vm.jumpToPage(3)
            advanceUntilIdle()

            assertEquals(listOf(2, 3), vm.uiState.value.currentSheetPages)
            assertEquals(0, vm.uiState.value.preferences.spreadPageShift)

            vm.toggleSpreadPageShift()
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.preferences.spreadPageShift)
            assertEquals(1, vm.uiState.value.preferences.spreadPageOffset)
            assertEquals(listOf(3, 4), vm.uiState.value.currentSheetPages)

            // Reorder anti-jump: wide page 2 finishes decoding, pushing sheet for page 5 from index 2 to 3
            val reorderedSheets = listOf(listOf(1), listOf(2), listOf(3, 4), listOf(5, 6))
            assertEquals(
                3,
                resolveSpreadRealignmentTarget(
                    sheets = reorderedSheets,
                    currentPage = 5,
                    pagerIndex = 2,
                    isUserScrolling = false,
                ),
            )
            // Must not fight an active user drag
            assertNull(
                resolveSpreadRealignmentTarget(
                    sheets = reorderedSheets,
                    currentPage = 5,
                    pagerIndex = 2,
                    isUserScrolling = true,
                ),
            )
            // Already aligned returns null
            assertNull(
                resolveSpreadRealignmentTarget(
                    sheets = reorderedSheets,
                    currentPage = 5,
                    pagerIndex = 3,
                    isUserScrolling = false,
                ),
            )
        }

    // ---- 5. P1-R7: Wide page auto-split covers swipe, volume keys, and auto-page ----

    @Test
    fun `autoSplitWidePages steps through both halves via volume keys and navigateAdjacentPage`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            val detail = sampleGalleryDetail(SiteId.NHENTAI, mediaId = "wide-split", pageCount = 3).let { d ->
                d.copy(
                    pages = listOf(
                        GalleryPage(1, "u/1", "i/1", width = 800, height = 1200),
                        GalleryPage(2, "u/2", "i/2", width = 2000, height = 1000), // Wide spread (ratio 2.0 > 1.25)
                        GalleryPage(3, "u/3", "i/3", width = 800, height = 1200),
                    ),
                )
            }
            val vm = createReaderViewModel(
                harness = harness,
                detail = detail,
                loader = FakeReaderPageLoader(
                    detailLoader = { _, _, _, _ -> OfflineGallerySnapshot(detail, emptyList(), emptyList(), "", false) },
                    pageHandler = { d, pageIdx, _, _ ->
                        val page = d.pages.first { it.index == pageIdx }
                        LoadedReaderPage(
                            page = page,
                            bitmap = null,
                            pixelWidth = page.width ?: 800,
                            pixelHeight = page.height ?: 1200,
                            byteSize = 1024L * 1024L,
                            fromCache = false,
                        )
                    },
                ),
                persistenceScope = backgroundScope,
            )
            advanceUntilIdle()
            vm.setReadingMode(ReaderMode.LTR)
            vm.setAutoSplitWidePages(true)
            vm.setVolumeKeyPaging(true)
            advanceUntilIdle()

            assertEquals(
                listOf(
                    LogicalReaderPage(1, WidePageHalf.FULL),
                    LogicalReaderPage(2, WidePageHalf.FIRST_HALF),
                    LogicalReaderPage(2, WidePageHalf.SECOND_HALF),
                    LogicalReaderPage(3, WidePageHalf.FULL),
                ),
                vm.uiState.value.logicalPages,
            )

            // Step 1 -> 2 (FIRST_HALF) -> 2 (SECOND_HALF) -> 3 (FULL)
            assertTrue(vm.handleVolumeKey(up = false, isLongPress = false))
            assertEquals(2, vm.uiState.value.currentPage)
            assertEquals(WidePageHalf.FIRST_HALF, vm.uiState.value.currentWidePageHalf)

            assertTrue(vm.handleVolumeKey(up = false, isLongPress = false))
            assertEquals(2, vm.uiState.value.currentPage)
            assertEquals(WidePageHalf.SECOND_HALF, vm.uiState.value.currentWidePageHalf)

            assertTrue(vm.navigateAdjacentPage(forward = true))
            assertEquals(3, vm.uiState.value.currentPage)
            assertEquals(WidePageHalf.FULL, vm.uiState.value.currentWidePageHalf)

            // Stepping backward onto wide page 2 lands on SECOND_HALF (never skips second half!)
            assertTrue(vm.navigateAdjacentPage(forward = false))
            assertEquals(2, vm.uiState.value.currentPage)
            assertEquals(WidePageHalf.SECOND_HALF, vm.uiState.value.currentWidePageHalf)
        }

    // ---- 6. Phase 3: 4 Tap-Zone presets (L_SHAPE, CLASSIC, EDGE, OFF) + reverse ----

    @Test
    fun `L_SHAPE and other tap zone presets map coordinates and reversal accurately`() {
        val lShape = TapZoneConfig(TapZonePreset.L_SHAPE, reversed = false)
        // Bottom edge advances even on the left side (one-handed thumb)
        assertEquals(TapZoneAction.NEXT, resolveTapZoneAction(0.15f, 0.85f, lShape))
        assertEquals(TapZoneAction.NEXT, resolveTapZoneAction(0.85f, 0.40f, lShape))
        assertEquals(TapZoneAction.PREVIOUS, resolveTapZoneAction(0.15f, 0.30f, lShape))
        assertEquals(TapZoneAction.TOGGLE_CHROME, resolveTapZoneAction(0.50f, 0.40f, lShape))

        val lShapeReversed = TapZoneConfig(TapZonePreset.L_SHAPE, reversed = true)
        assertEquals(TapZoneAction.PREVIOUS, resolveTapZoneAction(0.15f, 0.85f, lShapeReversed))
        assertEquals(TapZoneAction.NEXT, resolveTapZoneAction(0.15f, 0.30f, lShapeReversed))
        assertEquals(TapZoneAction.TOGGLE_CHROME, resolveTapZoneAction(0.50f, 0.40f, lShapeReversed))

        val edge = TapZoneConfig(TapZonePreset.EDGE, reversed = false)
        assertEquals(TapZoneAction.TOGGLE_CHROME, resolveTapZoneAction(0.22f, 0.50f, edge))
        assertEquals(TapZoneAction.PREVIOUS, resolveTapZoneAction(0.10f, 0.50f, edge))
        assertEquals(TapZoneAction.NEXT, resolveTapZoneAction(0.90f, 0.50f, edge))

        val off = TapZoneConfig(TapZonePreset.OFF, reversed = true)
        assertEquals(TapZoneAction.TOGGLE_CHROME, resolveTapZoneAction(0.05f, 0.50f, off))
        assertEquals("OFF", off.encode())

        // Round-trip encode/parse
        assertEquals(lShapeReversed, TapZoneConfig.parse(lShapeReversed.encode(), tapZonesEnabled = true))
        assertEquals(TapZonePreset.OFF, TapZoneConfig.parse("CLASSIC", tapZonesEnabled = false).preset)
    }

    // ---- 7. Phase 3/4: Auto-Webtoon automatic STRIP switch + Undo ----

    @Test
    fun `autoWebtoonDetect switches tall pages to STRIP and supports undo without mutating site default`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            // Seed site default as LTR with autoWebtoonDetect enabled
            harness.preferencesRepository.reader.saveReaderPreferences(
                ReaderPreferences(
                    siteId = SiteId.NHENTAI,
                    mediaId = null,
                    mode = ReaderMode.LTR,
                    autoWebtoonDetect = true,
                ),
            )
            val webtoonDetail = sampleGalleryDetail(SiteId.NHENTAI, mediaId = "manhwa-1", pageCount = 4).let { d ->
                d.copy(
                    pages = (1..4).map { idx ->
                        GalleryPage(idx, "u/$idx", "i/$idx", width = 800, height = 2400) // H/W = 3.0 >= 1.85
                    },
                )
            }
            val vm = createReaderViewModel(
                harness = harness,
                detail = webtoonDetail,
                loader = FakeReaderPageLoader(
                    detailLoader = { _, _, _, _ -> OfflineGallerySnapshot(webtoonDetail, emptyList(), emptyList(), "", false) },
                ),
                persistenceScope = backgroundScope,
            )
            advanceUntilIdle()

            assertEquals(ReaderMode.STRIP, vm.uiState.value.preferences.mode)
            assertEquals(ReaderMode.LTR, vm.uiState.value.autoWebtoonUndoFromMode)
            // Site default must remain LTR
            assertEquals(ReaderMode.LTR, harness.readerPrefsDao.get(SiteId.NHENTAI.value, "")?.mode)

            // User clicks "切回翻页" undo button
            vm.undoAutoWebtoonSwitch()
            advanceUntilIdle()
            assertEquals(ReaderMode.LTR, vm.uiState.value.preferences.mode)
            assertNull(vm.uiState.value.autoWebtoonUndoFromMode)
        }

    // ---- 8. Phase 4: Book Posture hinge split & Adaptive offscreen memory budget ----

    @Test
    fun `book posture hinge split and adaptive offscreen memory budget compute expected bounds`() {
        val split = computeBookPostureSplit(viewportWidthDp = 840f, hingeLeftDp = 408f, hingeRightDp = 432f)
        assertNotNull(split)
        assertEquals(408f, split!!.leftPaneWidthDp.value, 0.1f)
        assertEquals(24f, split.hingeWidthDp.value, 0.1f)
        assertEquals(408f, split.rightPaneWidthDp.value, 0.1f)

        // Hinge too close to edge -> no split
        assertNull(computeBookPostureSplit(viewportWidthDp = 400f, hingeLeftDp = 60f, hingeRightDp = 80f))

        // Legacy 24 MiB default adopts recommended device budget (e.g. 96 MiB on high-density tablet)
        assertEquals(
            96L * 1024L * 1024L,
            resolveEffectiveOffscreenBudgetBytes(
                configuredMb = AppSettings.DEFAULT_READER_MEMORY_BUDGET_MB,
                recommendedBytes = ReaderBuffer.HIGH_DENSITY_TABLET_OFFSCREEN_BUDGET_BYTES,
            ),
        )
        // Explicit user choice in 32..96 MiB is respected
        assertEquals(
            64L * 1024L * 1024L,
            resolveEffectiveOffscreenBudgetBytes(
                configuredMb = 64,
                recommendedBytes = ReaderBuffer.DEFAULT_OFFSCREEN_BUDGET_BYTES,
            ),
        )
    }

    // ---- 9. GalleryDetail: Shelf Picker, Incognito Tag Cache Gate, Similar CancellationException ----

    @Test
    fun `gallery detail shelf picker opens, creates shelf, toggles membership, and incognito blocks tag cache`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            // Enable per-site incognito for NHENTAI before opening detail
            harness.preferencesRepository.privacy.setSiteIncognito(SiteId.NHENTAI, true)
            val detail = sampleGalleryDetail(
                siteId = SiteId.NHENTAI,
                mediaId = "secret-book",
                pageCount = 10,
                tags = listOf(TagRef(slug = "solo-female", label = "solo female", namespace = "female")),
            )
            val vm = GalleryDetailViewModel(
                route = RavenRoute.GalleryDetail(SiteId.NHENTAI.value, "secret-book", detail.item.url),
                dependencies = GalleryDetailViewModelDependencies(
                    siteRegistry = SiteRegistry(
                        listOf(FakeGallerySitePlugin(sampleSiteDescriptor(SiteId.NHENTAI), detailHandler = { detail })),
                    ),
                    pageLoader = FakeReaderPageLoader(
                        detailLoader = { _, _, _, _ -> OfflineGallerySnapshot(detail, emptyList(), emptyList(), "", false) },
                    ),
                    localLibraryImporter = harness.localLibraryImporter,
                    downloadGateway = FakeGalleryDownloadGateway(),
                    exportGateway = harness.exportGateway,
                    historyRepository = harness.historyRepository,
                    favoriteRepository = harness.favoriteRepository,
                    shelfRepository = harness.shelfRepository,
                    bookmarkRepository = harness.bookmarkRepository,
                    subscriptionRepository = harness.subscriptionRepository,
                    preferencesRepository = harness.preferencesRepository,
                    dispatchers = harness.dispatchers,
                ),
                options = GalleryDetailViewModelOptions(
                    mediaTagCacheRepository = harness.mediaTagCacheRepository,
                    clock = harness.clock,
                ),
            )
            advanceUntilIdle()

            // Incognito gate: mediaTagCache must NOT record tags for secret-book
            val cachedTags = harness.mediaTagCacheRepository.observeTagsBySite(SiteId.NHENTAI).first()
            assertTrue("incognito site must not write to mediaTagCacheRepository", cachedTags.isEmpty())

            // Shelf picker flow
            assertFalse(vm.uiState.value.showShelfPicker)
            vm.openShelfPicker()
            assertTrue(vm.uiState.value.showShelfPicker)

            vm.createShelfAndAdd("夜间收藏")
            advanceUntilIdle()
            val createdShelf = vm.uiState.value.shelves.firstOrNull { it.shelf.name == "夜间收藏" }
            assertNotNull(createdShelf)
            assertTrue(createdShelf!!.shelf.id in vm.uiState.value.containingShelfIds)

            vm.setShelfMembership(createdShelf.shelf.id, add = false)
            advanceUntilIdle()
            assertFalse(createdShelf.shelf.id in vm.uiState.value.containingShelfIds)

            vm.dismissShelfPicker()
            assertFalse(vm.uiState.value.showShelfPicker)
        }

    @Test
    fun `gallery similar controller propagates cancellation without firing subsequent queries`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            var feedCalls = 0
            val firstStarted = CompletableDeferred<Unit>()
            val gate = CompletableDeferred<Unit>()
            val descriptor = sampleSiteDescriptor(SiteId.NHENTAI)
            val plugin = object : SitePlugin {
                override val descriptor = descriptor
                override val feedSource = object : FeedSource {
                    override suspend fun loadHome(language: ComicLanguage): HomeFeed = HomeFeed(siteId = SiteId.NHENTAI)
                    override suspend fun loadFeed(request: FeedRequest): FeedPage {
                        feedCalls++
                        if (feedCalls == 1) {
                            firstStarted.complete(Unit)
                            gate.await()
                        }
                        return FeedPage(emptyList())
                    }
                }
            }
            val detail = sampleGalleryDetail(
                siteId = SiteId.NHENTAI,
                mediaId = "cancel-book",
                pageCount = 5,
                tags = listOf(TagRef("tag-a", "Tag A")),
            ).let { d ->
                d.copy(
                    item = d.item.copy(title = "Unique Work Title", author = AuthorRef("a1", "Author One")),
                    authors = listOf(AuthorRef("a1", "Author One")),
                )
            }
            val state = MutableStateFlow(
                GalleryDetailUiState(
                    siteId = SiteId.NHENTAI,
                    mediaId = "cancel-book",
                    url = detail.item.url,
                    detail = detail,
                ),
            )
            val controller = GallerySimilarController(
                preferences = harness.preferencesRepository,
                scope = backgroundScope,
                dispatchers = harness.dispatchers,
                siteId = SiteId.NHENTAI,
                plugin = { plugin },
                state = { state.value },
                update = { transform -> state.value = transform(state.value) },
            )

            controller.refresh(detail, expectedMediaId = "cancel-book")
            firstStarted.await()
            // Cancel by starting a refresh with null-detail / cancelling via a second refresh or throwing CancellationException
            gate.completeExceptionally(CancellationException("cancelled"))
            advanceUntilIdle()

            // Because CancellationException is rethrown rather than swallowed, title/tag searches must NOT execute!
            assertEquals(1, feedCalls)
        }

    // ---- Helpers ----

    private fun makeStripChapter(mediaId: String, pageCount: Int): SerialStripChapter {
        val item = MediaItem(
            siteId = SiteId.MANGACOPY,
            id = mediaId,
            url = "https://mangacopy.example/$mediaId",
            kind = MediaKind.SERIAL_COMIC,
            title = "Chapter $mediaId",
            pageCount = pageCount,
        )
        return SerialStripChapter(
            mediaId = mediaId,
            title = item.title,
            url = item.url,
            detail = serialDetailOf(item, pageCount),
            sourceRoot = "",
            pageNumbers = (1..pageCount).toList(),
        )
    }

    private fun serialDetailOf(item: MediaItem, pageCount: Int): GalleryDetail =
        sampleGalleryDetail(
            siteId = item.siteId,
            mediaId = item.id,
            pageCount = pageCount,
            kind = MediaKind.SERIAL_COMIC,
        ).copy(
            item = item,
            chaptersUrl = "https://mangacopy.example/series#chapters",
        )

    private fun createReaderViewModel(
        harness: ReaderTestHarness,
        detail: GalleryDetail,
        loader: ReaderPageLoader,
        chapterLoader: SerialChapterLoader = SerialChapterLoader { _, _ -> emptyList() },
        persistenceScope: kotlinx.coroutines.CoroutineScope,
        parent: RavenRoute.ReaderParent? = null,
    ): ReaderViewModel {
        val registry = SiteRegistry(
            listOf(
                FakeGallerySitePlugin(
                    sampleSiteDescriptor(
                        detail.item.siteId,
                        capabilities = setOf(SiteCapability.ORIGINAL_IMAGES),
                    ),
                    detailHandler = { detail },
                ),
            ),
        )
        return ReaderViewModel(
            route = RavenRoute.Reader(
                siteId = detail.item.siteId.value,
                mediaId = detail.item.id,
                url = detail.item.url,
                startPage = 1,
                parent = parent,
            ),
            dependencies = ReaderViewModelDependencies(
                siteRegistry = registry,
                pageLoader = loader,
                serialChapterLoader = chapterLoader,
                exportGateway = harness.exportGateway,
                historyRepository = harness.historyRepository,
                bookmarkRepository = harness.bookmarkRepository,
                preferencesRepository = harness.preferencesRepository,
                shelfRepository = harness.shelfRepository,
                playbackQueueStore = harness.playbackQueueStore,
                dispatchers = harness.dispatchers,
            ),
            bindings = ReaderViewModelBindings(
                persistenceScope = persistenceScope,
                clock = harness.clock,
                subscriptionRepository = harness.subscriptionRepository,
            ),
        )
    }

    private class RecordingReaderNavigator : ReaderNavigator {
        var lastSystemBarsVisible: Boolean? = null
        var lastBrightness: Float? = null
        var lastKeepScreenOn: Boolean? = null

        override fun openReader(
            siteId: SiteId,
            mediaId: String,
            url: String,
            startPage: Int,
            offlineOnly: Boolean,
            queueToken: String?,
            parent: RavenRoute.ReaderParent?,
        ) = Unit

        override fun openVideo(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String) = Unit
        override fun openTagFeed(siteId: SiteId, tag: TagRef) = Unit
        override fun openAuthorFeed(siteId: SiteId, author: AuthorRef) = Unit
        override fun openTagSearch(tag: TagRef, crossSite: Boolean, sourceSiteId: SiteId?) = Unit
        override fun openAuthorSearch(author: AuthorRef, crossSite: Boolean, sourceSiteId: SiteId?) = Unit
        override fun openSiteAccount(siteId: SiteId) = Unit
        override fun setSystemBarsVisible(visible: Boolean) { lastSystemBarsVisible = visible }
        override fun setReaderBrightness(value: Float) { lastBrightness = value }
        override fun setKeepScreenOn(enabled: Boolean) { lastKeepScreenOn = enabled }
        override fun shareFiles(uris: List<Uri>, mimeType: String, subject: String) = Unit
        override fun navigateBack() = Unit
    }
}
