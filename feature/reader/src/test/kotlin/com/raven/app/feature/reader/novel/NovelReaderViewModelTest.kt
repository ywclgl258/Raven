package com.raven.app.feature.reader.novel

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.NovelVolume
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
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

    private fun reader(harness: ReaderTestHarness, dir: File, source: NovelSource = fakeNovelSource): NovelReaderViewModel {
        val plugin = object : SitePlugin {
            override val descriptor = sampleSiteDescriptor(SiteId.COPYNOVEL, primaryKind = MediaKind.NOVEL)
            override val novelSource = source
        }
        return NovelReaderViewModel(
            route = RavenRoute.NovelReader(SiteId.COPYNOVEL.value, "overlord", novelUrl, "7-e0", chapterUrl, "不死者之王"),
            siteRegistry = SiteRegistry(listOf(plugin)),
            historyRepository = harness.historyRepository,
            preferencesRepository = harness.preferencesRepository,
            novelChapterCache = NovelChapterCache(dir),
            dispatchers = harness.dispatchers,
        )
    }
}
