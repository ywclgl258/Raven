package com.raven.app.feature.library

import app.cash.turbine.test
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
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
class LibraryHubActionsTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `resolved link text labels video and paged gallery links`() = runTest {
        val pageSite = SiteId.of("page-fixture")
        val pagePlugin = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(
                id = pageSite,
                displayName = "Page Site",
                shortName = "Page",
                primaryKind = MediaKind.PHOTO,
                defaultHost = "page.example",
            ),
            linkHandler = { url -> ResolvedLink.Gallery(pageSite, "g1", url, pageIndex = 2) },
        )
        val harness = LibraryTestHarness(
            mainRule.dispatcher,
            tempFolder.newFolder("hub_links"),
            plugins = defaultTestPlugins() + pagePlugin,
        )
        val viewModel = harness.libraryHubViewModel()

        val video = viewModel.resolveLinkText("https://rule34video.com/video/42/")
        assertEquals("视频", video?.kindLabel)
        assertEquals("Rule34Video", video?.siteLabel)

        val gallery = viewModel.resolveLinkText("https://page.example/album/9")
        assertEquals("图集 · 第 2 页", gallery?.kindLabel)
        assertEquals(pageSite, gallery?.siteId)

        assertNull(viewModel.resolveLinkText("完全不是链接"))
    }

    @Test
    fun `shelf creation trims blank names and protects the built-in watch later shelf`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("hub_shelves"))
        val viewModel = harness.libraryHubViewModel()

        viewModel.uiState.test {
            awaitItem()
            advanceUntilIdle()

            viewModel.createShelf("   ")
            advanceUntilIdle()
            assertEquals("请输入片单名称", expectMostRecentItem().message)

            viewModel.clearMessage()
            advanceUntilIdle()
            assertNull(expectMostRecentItem().message)

            viewModel.createShelf(" 新片单 ")
            advanceUntilIdle()
            assertTrue(harness.shelfRepository.observeShelvesWithSummary().first().any { it.shelf.name == "新片单" })

            viewModel.deleteShelf(Shelf.WATCH_LATER_ID)
            advanceUntilIdle()
            assertEquals("内置「稍后看」片单不可删除", expectMostRecentItem().message)

            val created = harness.shelfRepository.createShelf("待删片单")
            viewModel.deleteShelf(created.id)
            advanceUntilIdle()
            assertFalse(harness.shelfRepository.observeShelvesWithSummary().first().any { it.shelf.id == created.id })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `tutorial completion and private visibility are exposed to the hub`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("hub_tutorials"))
        harness.preferencesRepository.tutorials.resetAllTutorials()
        val access = PrivateLibraryAccess(harness.settingsDataStore, InMemoryPrivateLibraryDao(), backgroundScope)
        val viewModel = harness.libraryHubViewModel(
            preferencesRepository = harness.preferencesRepository,
            privateLibrary = access,
        )
        advanceUntilIdle()

        assertFalse(harness.preferencesRepository.settings.first().hasSeenTutorial(FeatureTutorialIds.LIBRARY_HUB))
        viewModel.completeLibraryTutorial()
        advanceUntilIdle()
        assertTrue(harness.preferencesRepository.settings.first().hasSeenTutorial(FeatureTutorialIds.LIBRARY_HUB))

        viewModel.skipAllTutorials()
        advanceUntilIdle()
        assertTrue(harness.preferencesRepository.settings.first().hasSeenTutorial(FeatureTutorialIds.DETAIL_ACTIONS))

        assertEquals(access.snapshot(), viewModel.currentVisibility())
        assertNotNull(viewModel.visibility.first())

        viewModel.uiState.test {
            awaitItem()
            viewModel.selectTab(LibraryHubTab.DOWNLOADS)
            advanceUntilIdle()
            assertEquals(LibraryHubTab.DOWNLOADS, expectMostRecentItem().selectedTab)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `removing a local book reports the cleanup and refreshes the snapshot`() = runTest {
        val root = tempFolder.newFolder("hub_local")
        val bookId = "c".repeat(64)
        seedLocalBook(root, bookId, "Local Book")
        val harness = LibraryTestHarness(mainRule.dispatcher, root)
        harness.localLibraryImporter.refreshBooksSnapshot()
        val viewModel = harness.libraryHubViewModel()

        viewModel.uiState.test {
            awaitItem()
            advanceUntilIdle()
            assertEquals(1, harness.localLibraryImporter.listBooks().size)

            viewModel.removeLocalBook(bookId)
            advanceUntilIdle()
            assertEquals("已移除本地内容，并清理关联片单、收藏、书签与历史记录", expectMostRecentItem().message)

            assertTrue(harness.localLibraryImporter.listBooks().isEmpty())
            viewModel.refreshLocalBooks()
            advanceUntilIdle()

            viewModel.cancelImport()
            viewModel.retryImport()
            viewModel.clearImportStatus()
            advanceUntilIdle()
            assertNull(viewModel.uiState.value.importState.lastMessage)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
