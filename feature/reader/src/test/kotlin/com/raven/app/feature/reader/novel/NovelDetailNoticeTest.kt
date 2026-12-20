package com.raven.app.feature.reader.novel

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NovelChapterContent
import com.raven.app.core.model.NovelChapterRef
import com.raven.app.core.model.NovelDetail
import com.raven.app.core.model.NovelVolume
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.sitespi.NovelSource
import com.raven.app.core.model.NOVEL_RESUME_DIRECTORY_NOTICE
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.reader.MainDispatcherRule
import com.raven.app.feature.reader.ReaderTestHarness
import com.raven.app.feature.reader.sampleSiteDescriptor
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class NovelDetailNoticeTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun detailViewModel(harness: ReaderTestHarness, notice: String, source: NovelSource? = null): NovelDetailViewModel = NovelDetailViewModel(
        route = RavenRoute.NovelDetail(
            siteId = SiteId.COPYNOVEL.value,
            mediaId = "overlord",
            url = "https://example.test/book/overlord",
            notice = notice,
        ),
        siteRegistry = SiteRegistry(listOf(fakePlugin(source))),
        favoriteRepository = harness.favoriteRepository,
        historyRepository = harness.historyRepository,
        novelChapterCache = NovelChapterCache(tempFolder.newFolder()),
        dispatchers = harness.dispatchers,
    )

    private fun fakePlugin(source: NovelSource?) = object : com.raven.app.core.sitespi.SitePlugin {
        override val novelSource = source
        override val descriptor = sampleSiteDescriptor(SiteId.COPYNOVEL, primaryKind = MediaKind.NOVEL)
    }

    @Test
    fun failedRefreshKeepsTheCatalogUntilRetrySucceeds() = runTest(mainDispatcherRule.dispatcher) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        var title: String? = "原目录"
        val source = object : NovelSource {
            override suspend fun loadNovelDetail(url: String) = NovelDetail(
                item = MediaItem(SiteId.COPYNOVEL, "overlord", url, MediaKind.NOVEL, title ?: throw IOException("连接中断")),
                volumes = listOf(NovelVolume(title = "第一卷", id = "v1")),
            )
            override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent = error("详情不应加载正文")
        }
        val vm = detailViewModel(harness, "", source)
        advanceUntilIdle()
        val original = requireNotNull(vm.uiState.value.detail)
        title = null
        vm.load(forceRefresh = true)
        advanceUntilIdle()
        assertEquals(original, vm.uiState.value.detail)
        assertEquals("连接中断", vm.uiState.value.errorMessage)
        title = "新目录"
        vm.load(forceRefresh = true)
        advanceUntilIdle()
        assertNull(vm.uiState.value.errorMessage)
        assertEquals(title, vm.uiState.value.detail?.item?.title)
    }

    @Test
    fun lateHistoryActivatesTheCorrectLazyVolumeWithIdenticalChapterNumbers() = runTest(mainDispatcherRule.dispatcher) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        val book = "https://example.test/book/overlord"
        val source = object : NovelSource {
            override suspend fun loadNovelDetail(url: String) = NovelDetail(
                item = MediaItem(SiteId.COPYNOVEL, "overlord", book, MediaKind.NOVEL, "小说"),
                volumes = listOf("7", "8").map { id ->
                    NovelVolume(title = "第${id}卷", id = id, detailUrl = "$book/volume/$id", lazyChapters = true)
                },
            )
            override suspend fun loadVolumeChapters(volumeUrl: String) = (0..2).map { index ->
                NovelChapterRef("${volumeUrl.substringAfterLast('/')}-e$index", "第${index + 1}章", "$volumeUrl-e$index")
            }
            override suspend fun loadChapterContent(chapterUrl: String): NovelChapterContent = error("详情不应加载正文")
        }
        val vm = detailViewModel(harness, "", source)
        advanceUntilIdle()
        assertNull(vm.uiState.value.resumeChapter)
        val previous = ReadingProgress(
            siteId = SiteId.COPYNOVEL, mediaId = "overlord:7-e0", url = "$book/volume/7-e0", title = "第一章",
            kind = MediaKind.NOVEL, currentPage = 1, totalPages = 3, updatedAt = 1L, seriesId = "overlord", seriesUrl = book,
        )
        harness.historyRepository.saveReadingProgress(previous)
        advanceUntilIdle()
        assertEquals("7-e0", vm.uiState.value.resumeChapter?.id)
        harness.historyRepository.saveReadingProgress(
            previous.copy(mediaId = "overlord:8-e0", url = "$book/volume/8-e0", updatedAt = 2L),
        )
        advanceUntilIdle()
        val state = vm.uiState.value
        assertEquals(1, state.resumeVolumeIndex)
        assertEquals("8-e0", state.resumeChapter?.id)
        assertEquals("$book/volume/8-e0", state.resumeChapter?.url)
        assertEquals(4, state.resumeCatalogIndex())
        assertEquals(3, state.resumeCatalogIndex(twoPane = true))
        vm.toggleOrder()
        assertEquals(5, vm.uiState.value.resumeCatalogIndex())
        assertEquals(4, vm.uiState.value.resumeCatalogIndex(twoPane = true))
        assertNull(state.copy(history = previous.copy(mediaId = "overlord:8-e9")).resumeChapter)
    }

    @Test
    fun `route notice shows on first composition and can be re-shown for a reused destination`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
            val viewModel = detailViewModel(harness, NOVEL_RESUME_DIRECTORY_NOTICE)
            advanceUntilIdle()

            assertEquals(NOVEL_RESUME_DIRECTORY_NOTICE, viewModel.uiState.value.actionMessage)

            viewModel.clearMessage()
            assertNull(viewModel.uiState.value.actionMessage)

            viewModel.showNotice(NOVEL_RESUME_DIRECTORY_NOTICE)
            assertEquals(NOVEL_RESUME_DIRECTORY_NOTICE, viewModel.uiState.value.actionMessage)

            viewModel.showNotice("")
            assertEquals(NOVEL_RESUME_DIRECTORY_NOTICE, viewModel.uiState.value.actionMessage)
        }
}
