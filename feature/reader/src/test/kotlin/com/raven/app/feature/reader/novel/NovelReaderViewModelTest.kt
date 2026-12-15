package com.raven.app.feature.reader.novel

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.NovelVolume
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReadingResumeTarget
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.resolveReadingResume
import com.raven.app.core.model.toResumeRecord
import kotlinx.coroutines.flow.first
import com.raven.app.core.sitespi.NovelSource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.reader.MainDispatcherRule
import com.raven.app.feature.reader.ReaderTestHarness
import com.raven.app.feature.reader.sampleSiteDescriptor
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Regression guard: opening the novel reader must not throw while the ViewModel is still being
 * constructed. The delegates are consumed from `init`, so they have to be initialised first
 * (Kotlin runs property initialisers and `init` blocks in declaration order).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NovelReaderViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val novelUrl = "https://example.test/book/overlord"
    private val chapterUrl = "$novelUrl/volume/7-e0"

    private val fakeNovelSource = object : NovelSource {
        override suspend fun loadNovelDetail(url: String): NovelDetail = NovelDetail(
            item = MediaItem(
                siteId = SiteId.COPYNOVEL,
                id = "overlord",
                url = novelUrl,
                kind = MediaKind.NOVEL,
                title = "不死者之王",
            ),
            volumes = listOf(
                NovelVolume(
                    title = "第七卷 冒险者",
                    id = "7",
                    detailUrl = "$novelUrl/volume/7",
                    lazyChapters = true,
                    chapters = listOf(NovelChapterRef("7-e0", "序章", chapterUrl, "第七卷 冒险者")),
                ),
            ),
        )

        override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent = NovelChapterContent(
            siteId = SiteId.COPYNOVEL,
            novelId = "overlord",
            chapterId = "7-e0",
            title = "序章",
            url = chapterUrl,
            blocks = listOf(NovelContentBlock.Paragraph("第一段正文")),
        )
    }

    @Test
    fun `reader entry loads the chapter without touching uninitialised delegates`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            val viewModel = reader(harness, tempFolder.newFolder())

            advanceUntilIdle()

            assertEquals("序章", viewModel.uiState.value.content?.title)
            assertEquals(listOf("7-e0"), viewModel.uiState.value.volumes.flatMap { volume -> volume.chapters.map { it.id } })
        }

    @Test
    fun incognitoNeverPersistsChaptersOrReadingPositions() = runTest(mainDispatcherRule.dispatcher) {
        for (global in listOf(true, false)) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            val cacheDir = tempFolder.newFolder()
            val privacy = harness.preferencesRepository.privacy
            if (global) privacy.setIncognitoMode(true) else privacy.setIncognitoSiteIds(setOf(SiteId.COPYNOVEL.value))
            val reader = reader(harness, cacheDir)
            advanceUntilIdle()
            reader.progressDelegate.report(7, 42)
            advanceUntilIdle()
            assertEquals(42, reader.uiState.value.readingPercent)
            assertEquals(emptyList<File>(), cacheDir.walk().filter { it.isFile }.toList())
            assertEquals(0, harness.readingDao.getAll().size)
        }
    }

    @Test
    fun leavingPrivateModeDoesNotFlushThePrivatePositionOnExit() = runTest(mainDispatcherRule.dispatcher) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val dir = tempFolder.newFolder()
        val reader = reader(harness, dir)
        advanceUntilIdle()
        reader.progressDelegate.report(3, 25)
        advanceUntilIdle()
        val privacy = harness.preferencesRepository.privacy
        privacy.setIncognitoMode(true)
        reader.progressDelegate.report(9, 90)
        privacy.setIncognitoMode(false)
        reader.progressDelegate.flush()
        advanceUntilIdle()
        val reopened = reader(harness, dir)
        advanceUntilIdle()
        assertEquals(25, reopened.uiState.value.readingPercent)
        assertEquals(3, reopened.uiState.value.initialBlockIndex)
    }

    @Test
    fun changingChaptersIgnoresAnOlderResponse() = runTest(mainDispatcherRule.dispatcher) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val gate = CompletableDeferred<Unit>()
        val source = object : NovelSource by fakeNovelSource {
            override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent {
                if (chapterUrl == "slow") gate.await()
                return fakeNovelSource.loadChapterContent(chapterUrl).copy(chapterId = chapterUrl)
            }
        }
        val reader = reader(harness, tempFolder.newFolder(), source)
        advanceUntilIdle()
        reader.loadChapter("slow", "slow")
        runCurrent()
        reader.loadChapter("fast", "fast")
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("fast", reader.uiState.value.content?.chapterId)
    }

    @Test
    fun `resume mid second chapter restores chapter and block position from persisted progress`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            val dir = tempFolder.newFolder()
            val ch2Url = "$novelUrl/chapter/2"
            NovelChapterCache(dir).saveChapterProgress(SiteId.LINOVELIB, "overlord", "ch2", 40, 5)
            val threeChapters = object : NovelSource {
                override suspend fun loadNovelDetail(url: String): NovelDetail = NovelDetail(
                    item = MediaItem(SiteId.LINOVELIB, "overlord", novelUrl, MediaKind.NOVEL, "不死者之王"),
                    statusLabel = "完结",
                    volumes = listOf(
                        NovelVolume(
                            title = "第一卷",
                            chapters = listOf(
                                NovelChapterRef("ch1", "第一章", "$novelUrl/chapter/1"),
                                NovelChapterRef("ch2", "第二章", ch2Url),
                                NovelChapterRef("ch3", "第三章", "$novelUrl/chapter/3"),
                            ),
                        ),
                    ),
                )

                override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent {
                    val id = chapterUrl.substringAfterLast('/').let { "ch$it" }
                    return NovelChapterContent(
                        siteId = SiteId.LINOVELIB,
                        novelId = "overlord",
                        chapterId = id,
                        title = if (id == "ch2") "第二章" else "章节",
                        url = chapterUrl,
                        blocks = listOf(NovelContentBlock.Paragraph("正文")),
                    )
                }
            }
            val reader = reader(harness, dir, threeChapters, chapterId = "ch2", routeChapterUrl = ch2Url, siteId = SiteId.LINOVELIB)
            advanceUntilIdle()

            assertEquals("ch2", reader.uiState.value.content?.chapterId)
            assertEquals(5, reader.uiState.value.initialBlockIndex)
            assertEquals(40, reader.uiState.value.readingPercent)
            assertEquals(listOf("ch1", "ch2", "ch3"), reader.uiState.value.volumes.flatMap { it.chapters }.map { it.id })

            val progress = harness.historyRepository.observeReadingHistory().first().single()
            assertEquals("overlord:ch2", progress.mediaId)
            assertEquals(2, progress.currentPage)
            assertEquals(3, progress.totalPages)
            assertEquals("overlord", progress.seriesId)
            assertEquals(novelUrl, progress.seriesUrl)
            assertEquals(ch2Url, progress.url)
            val target = resolveReadingResume(progress.toResumeRecord())
            assertEquals(
                ReadingResumeTarget.NovelChapter(
                    RavenRoute.NovelReader(
                        SiteId.LINOVELIB.value, "overlord", novelUrl, "ch2", ch2Url, "不死者之王", "",
                    ),
                ),
                target,
            )
            val resume = (target as ReadingResumeTarget.NovelChapter).route
            val restored = reader(harness, dir, threeChapters, resume.chapterId, resume.chapterUrl, SiteId.LINOVELIB)
            advanceUntilIdle()
            assertEquals("ch2", restored.uiState.value.content?.chapterId)
            assertEquals(5, restored.uiState.value.initialBlockIndex)
            assertEquals(40, restored.uiState.value.readingPercent)
        }

    @Test
    fun `missing chapter does not guess the first chapter and points back to directory`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            val source = object : NovelSource by fakeNovelSource {
                override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent =
                    error("chapter missing from directory")
            }
            val reader = reader(harness, tempFolder.newFolder(), source, chapterId = "gone", routeChapterUrl = "$novelUrl/gone")
            advanceUntilIdle()

            assertEquals(null, reader.uiState.value.content)
            assertEquals(NOVEL_CHAPTER_MISSING_MESSAGE, reader.uiState.value.errorMessage)
            assertEquals(true, reader.uiState.value.chapterMissing)
        }

    @Test
    fun `stale volume index returning another chapter enters missing state without caching it`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            val dir = tempFolder.newFolder()
            val source = object : NovelSource {
                override suspend fun loadNovelDetail(url: String): NovelDetail = NovelDetail(
                    item = MediaItem(SiteId.COPYNOVEL, "overlord", novelUrl, MediaKind.NOVEL, "不死者之王"),
                    volumes = listOf(
                        NovelVolume(
                            title = "第一卷",
                            chapters = listOf(
                                NovelChapterRef("7-e0", "第一章", "$novelUrl/volume/7-e0"),
                                NovelChapterRef("7-e2", "第二章", "$novelUrl/volume/7-e2"),
                            ),
                        ),
                    ),
                )

                override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent = NovelChapterContent(
                    siteId = SiteId.COPYNOVEL,
                    novelId = "overlord",
                    chapterId = "7-e0",
                    title = "第一章",
                    url = "$novelUrl/volume/7-e0",
                    blocks = listOf(NovelContentBlock.Paragraph("错误章节")),
                )
            }
            val reader = reader(harness, dir, source, chapterId = "7-e2", routeChapterUrl = "$novelUrl/volume/7-e2")
            advanceUntilIdle()

            assertEquals(null, reader.uiState.value.content)
            assertEquals(true, reader.uiState.value.chapterMissing)
            assertEquals(NOVEL_CHAPTER_MISSING_MESSAGE, reader.uiState.value.errorMessage)
            assertEquals(0, harness.readingDao.getAll().size)
            assertEquals(emptyList<File>(), dir.walk().filter { it.isFile }.toList())
        }

    @Test
    fun `lazy volume catalog does not report missing when chapter identity matches`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            val lazyUrl = "$novelUrl/volume/1-e3"
            val source = object : NovelSource {
                override suspend fun loadNovelDetail(url: String): NovelDetail = NovelDetail(
                    item = MediaItem(SiteId.COPYNOVEL, "overlord", novelUrl, MediaKind.NOVEL, "不死者之王"),
                    volumes = listOf(
                        NovelVolume(title = "第一卷", id = "1", lazyChapters = true, chapters = emptyList()),
                        NovelVolume(
                            title = "第二卷",
                            id = "2",
                            chapters = listOf(NovelChapterRef("2-e0", "第二章首节", "$novelUrl/volume/2-e0")),
                        ),
                    ),
                )

                override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent = NovelChapterContent(
                    siteId = SiteId.COPYNOVEL,
                    novelId = "overlord",
                    chapterId = "1-e3",
                    title = "第一章第三节",
                    url = lazyUrl,
                    blocks = listOf(NovelContentBlock.Paragraph("正文")),
                )
            }
            val reader = reader(harness, tempFolder.newFolder(), source, chapterId = "1-e3", routeChapterUrl = lazyUrl)
            advanceUntilIdle()

            assertEquals("1-e3", reader.uiState.value.content?.chapterId)
            assertEquals(false, reader.uiState.value.chapterMissing)
            assertEquals(null, reader.uiState.value.errorMessage)
        }

    @Test
    fun `copynovel bare volume address shows the first chapter instead of reporting missing`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            val volumeUrl = "$novelUrl/volume/7"
            val source = object : NovelSource {
                override suspend fun loadNovelDetail(url: String): NovelDetail = NovelDetail(
                    item = MediaItem(SiteId.COPYNOVEL, "overlord", novelUrl, MediaKind.NOVEL, "不死者之王"),
                    volumes = listOf(
                        NovelVolume(
                            title = "第七卷",
                            id = "7",
                            chapters = listOf(NovelChapterRef("7-e0", "第一章", "$volumeUrl-e0")),
                        ),
                    ),
                )

                override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent = NovelChapterContent(
                    siteId = SiteId.COPYNOVEL,
                    novelId = "overlord",
                    chapterId = "7-e0",
                    title = "第一章",
                    url = "$volumeUrl-e0",
                    blocks = listOf(NovelContentBlock.Paragraph("正文")),
                )
            }
            val reader = reader(harness, tempFolder.newFolder(), source, chapterId = "7", routeChapterUrl = volumeUrl)
            advanceUntilIdle()

            assertEquals("7-e0", reader.uiState.value.content?.chapterId)
            assertEquals(false, reader.uiState.value.chapterMissing)
            assertEquals(null, reader.uiState.value.errorMessage)
        }

    @Test
    fun `copynovel last chapter sentinel keeps the resolved chapter instead of reporting missing`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            val lastUrl = "$novelUrl/volume/1-last"
            val source = object : NovelSource {
                override suspend fun loadNovelDetail(url: String): NovelDetail = NovelDetail(
                    item = MediaItem(SiteId.COPYNOVEL, "overlord", novelUrl, MediaKind.NOVEL, "不死者之王"),
                    volumes = listOf(
                        NovelVolume(
                            title = "第一卷",
                            id = "1",
                            chapters = listOf(NovelChapterRef("1-e5", "最后一章", "$novelUrl/volume/1-e5")),
                        ),
                    ),
                )

                override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent = NovelChapterContent(
                    siteId = SiteId.COPYNOVEL,
                    novelId = "overlord",
                    chapterId = "1-e5",
                    title = "最后一章",
                    url = "$novelUrl/volume/1-e5",
                    blocks = listOf(NovelContentBlock.Paragraph("正文")),
                )
            }
            val reader = reader(harness, tempFolder.newFolder(), source, chapterId = "1-last", routeChapterUrl = lastUrl)
            advanceUntilIdle()

            assertEquals("1-e5", reader.uiState.value.content?.chapterId)
            assertEquals(false, reader.uiState.value.chapterMissing)
            assertEquals(null, reader.uiState.value.errorMessage)
        }

    @Test
    fun `catalog load failure keeps the retryable chapter error`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            val source = object : NovelSource {
                override suspend fun loadNovelDetail(url: String): NovelDetail = error("catalog offline")
                override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent = error("network timeout")
            }
            val reader = reader(
                harness, tempFolder.newFolder(), source,
                chapterId = "1-e3", routeChapterUrl = "$novelUrl/volume/1-e3",
            )
            advanceUntilIdle()

            assertEquals(null, reader.uiState.value.content)
            assertEquals(false, reader.uiState.value.chapterMissing)
            assertEquals("network timeout", reader.uiState.value.errorMessage)
        }

    @Test
    fun `complete catalog without the chapter reports missing and never opens the first chapter`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            val source = object : NovelSource {
                override suspend fun loadNovelDetail(url: String): NovelDetail = NovelDetail(
                    item = MediaItem(SiteId.COPYNOVEL, "overlord", novelUrl, MediaKind.NOVEL, "不死者之王"),
                    volumes = listOf(
                        NovelVolume(
                            title = "第一卷",
                            chapters = listOf(
                                NovelChapterRef("1-e0", "第一章", "$novelUrl/volume/1-e0"),
                                NovelChapterRef("1-e1", "第二章", "$novelUrl/volume/1-e1"),
                            ),
                        ),
                    ),
                )

                override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent =
                    error("chapter removed")
            }
            val reader = reader(
                harness, tempFolder.newFolder(), source,
                chapterId = "1-e9", routeChapterUrl = "$novelUrl/volume/1-e9",
            )
            advanceUntilIdle()

            assertEquals(null, reader.uiState.value.content)
            assertEquals(true, reader.uiState.value.chapterMissing)
            assertEquals(NOVEL_CHAPTER_MISSING_MESSAGE, reader.uiState.value.errorMessage)
        }

    private fun reader(
        harness: ReaderTestHarness,
        dir: File,
        source: NovelSource = fakeNovelSource,
        chapterId: String = "7-e0",
        routeChapterUrl: String = chapterUrl,
        siteId: SiteId = SiteId.COPYNOVEL,
    ): NovelReaderViewModel {
        val plugin = object : SitePlugin {
            override val descriptor = sampleSiteDescriptor(siteId, primaryKind = MediaKind.NOVEL)
            override val novelSource = source
        }
        return NovelReaderViewModel(
            route = RavenRoute.NovelReader(siteId.value, "overlord", novelUrl, chapterId, routeChapterUrl, "不死者之王"),
            siteRegistry = SiteRegistry(listOf(plugin)),
            historyRepository = harness.historyRepository,
            preferencesRepository = harness.preferencesRepository,
            novelChapterCache = NovelChapterCache(dir),
            dispatchers = harness.dispatchers,
        )
    }
}
