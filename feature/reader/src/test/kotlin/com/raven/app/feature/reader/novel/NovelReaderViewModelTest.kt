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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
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
            val plugin = object : SitePlugin {
                override val descriptor = sampleSiteDescriptor(SiteId.COPYNOVEL, primaryKind = MediaKind.NOVEL)
                override val novelSource = fakeNovelSource
            }

            val viewModel = NovelReaderViewModel(
                route = RavenRoute.NovelReader(
                    siteId = SiteId.COPYNOVEL.value,
                    mediaId = "overlord",
                    novelUrl = novelUrl,
                    chapterId = "7-e0",
                    chapterUrl = chapterUrl,
                    novelTitle = "不死者之王",
                ),
                siteRegistry = SiteRegistry(listOf(plugin)),
                historyRepository = harness.historyRepository,
                preferencesRepository = harness.preferencesRepository,
                novelChapterCache = NovelChapterCache(File(tempFolder.newFolder(), "novel-cache")),
                dispatchers = harness.dispatchers,
            )

            advanceUntilIdle()

            assertEquals("序章", viewModel.uiState.value.content?.title)
            assertEquals(listOf("7-e0"), viewModel.uiState.value.volumes.flatMap { volume -> volume.chapters.map { it.id } })
        }
}
