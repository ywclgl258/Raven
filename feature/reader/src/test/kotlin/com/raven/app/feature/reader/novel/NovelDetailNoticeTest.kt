package com.raven.app.feature.reader.novel

import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NOVEL_RESUME_DIRECTORY_NOTICE
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.reader.MainDispatcherRule
import com.raven.app.feature.reader.ReaderTestHarness
import com.raven.app.feature.reader.sampleSiteDescriptor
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

    private fun detailViewModel(harness: ReaderTestHarness, notice: String): NovelDetailViewModel = NovelDetailViewModel(
        route = RavenRoute.NovelDetail(
            siteId = SiteId.COPYNOVEL.value,
            mediaId = "overlord",
            url = "https://example.test/book/overlord",
            notice = notice,
        ),
        siteRegistry = SiteRegistry(listOf(fakePlugin())),
        favoriteRepository = harness.favoriteRepository,
        historyRepository = harness.historyRepository,
        novelChapterCache = NovelChapterCache(tempFolder.newFolder()),
        dispatchers = harness.dispatchers,
    )

    private fun fakePlugin() = object : com.raven.app.core.sitespi.SitePlugin {
        override val descriptor = sampleSiteDescriptor(SiteId.COPYNOVEL, primaryKind = MediaKind.NOVEL)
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
