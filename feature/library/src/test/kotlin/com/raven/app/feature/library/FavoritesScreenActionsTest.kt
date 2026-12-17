package com.raven.app.feature.library

import app.cash.turbine.test
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class FavoritesScreenActionsTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val videoFavorite = FavoriteItem(
        siteId = SiteId.R34V,
        targetId = "v1",
        kind = FavoriteKind.VIDEO,
        title = "Action Clip",
        url = "https://rule34video.com/video/v1/",
        addedAt = 100L,
    )
    private val comicFavorite = FavoriteItem(
        siteId = SiteId.NHENTAI,
        targetId = "c1",
        kind = FavoriteKind.COMIC,
        title = "Classic Manga",
        url = "https://nhentai.net/g/c1/",
        addedAt = 200L,
    )

    private fun viewModel(harness: LibraryTestHarness) = FavoritesViewModel(
        favoriteRepository = harness.favoriteRepository,
        folderRepository = harness.favoriteFolderRepository,
        authorOverrideRepository = harness.mediaAuthorOverrideRepository,
        tagOverrideRepository = harness.mediaTagOverrideRepository,
        mediaTagCacheRepository = harness.mediaTagCacheRepository,
        preferencesRepository = harness.preferencesRepository,
        shelfRepository = harness.shelfRepository,
        siteRegistry = harness.siteRegistry,
        dispatchers = harness.dispatchers,
    )

    private suspend fun harness(name: String): LibraryTestHarness {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder(name))
        harness.favoriteRepository.add(videoFavorite)
        harness.favoriteRepository.add(comicFavorite)
        return harness
    }

    private fun TestScope.collectFeedback(vm: FavoritesViewModel): List<String> {
        val messages = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.actionFeedback.toList(messages) }
        return messages
    }

    @Test
    fun `search grouping collapse and selection actions drive the favorites state`() = runTest {
        val vm = viewModel(harness("fav_actions_filters"))
        val actions = favoritesScreenActions(vm)

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            assertEquals(2, expectMostRecentItem().totalCount)

            actions.filters.updateSearchQuery("clip")
            advanceUntilIdle()
            assertEquals(listOf("v1"), expectMostRecentItem().items.map { it.targetId })

            actions.filters.updateSearchQuery("")
            actions.filters.selectGroupMode(FavoriteGroupMode.SITE)
            advanceUntilIdle()
            val grouped = expectMostRecentItem()
            assertEquals(FavoriteGroupMode.SITE, grouped.groupMode)
            assertEquals(2, grouped.sections.size)

            actions.filters.selectGroupMode(FavoriteGroupMode.NONE)
            advanceUntilIdle()
            actions.filters.toggleSection("NONE:all")
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().sections.single().isCollapsed)

            actions.filters.toggleSection("NONE:all")
            advanceUntilIdle()
            assertFalse(expectMostRecentItem().sections.single().isCollapsed)

            actions.selection.toggleSelectionMode()
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().selectionMode)

            actions.selection.toggleSelectItem(videoFavorite)
            advanceUntilIdle()
            assertEquals(setOf(videoFavorite.compositeKey), expectMostRecentItem().selectedKeys)

            actions.selection.selectRange(emptyList())
            advanceUntilIdle()
            assertEquals(setOf(videoFavorite.compositeKey), vm.uiState.value.selectedKeys)

            actions.selection.selectRange(listOf(comicFavorite.compositeKey))
            advanceUntilIdle()
            assertEquals(2, expectMostRecentItem().selectedKeys.size)

            actions.selection.selectAllVisible()
            advanceUntilIdle()
            assertEquals(2, vm.uiState.value.selectedKeys.size)

            actions.selection.clearSelection()
            advanceUntilIdle()
            val cleared = expectMostRecentItem()
            assertFalse(cleared.selectionMode)
            assertTrue(cleared.selectedKeys.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `removal actions delete favorites and publish feedback`() = runTest {
        val vm = viewModel(harness("fav_actions_remove"))
        val actions = favoritesScreenActions(vm)
        val messages = collectFeedback(vm)

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()

            actions.item.removeFavorite(videoFavorite)
            advanceUntilIdle()
            assertEquals(listOf("c1"), expectMostRecentItem().items.map { it.targetId })
            assertEquals("已取消收藏", messages.last())

            actions.selection.toggleSelectItem(comicFavorite)
            advanceUntilIdle()
            actions.item.removeSelected()
            advanceUntilIdle()
            val emptied = expectMostRecentItem()
            assertEquals(0, emptied.totalCount)
            assertTrue(emptied.selectedKeys.isEmpty())
            assertEquals("已移除 1 项收藏", messages.last())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `clearing a site reports the site label and keeps other sites`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("fav_actions_clear"))
        harness.favoriteRepository.add(videoFavorite)
        harness.favoriteRepository.add(comicFavorite)
        harness.favoriteRepository.add(comicFavorite.copy(targetId = "c2", addedAt = 300L))
        val vm = viewModel(harness)
        val actions = favoritesScreenActions(vm)
        val messages = collectFeedback(vm)

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            assertEquals(3, expectMostRecentItem().totalCount)

            actions.item.clearSiteFavorites(SiteId.NHENTAI)
            advanceUntilIdle()
            val remaining = expectMostRecentItem()
            assertEquals(listOf("v1"), remaining.items.map { it.targetId })
            assertEquals("已清空 nHentai 当前可见的收藏", messages.last())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `folder overrides and shelf actions persist their results`() = runTest {
        val harness = harness("fav_actions_folders")
        val vm = viewModel(harness)
        val actions = favoritesScreenActions(vm)
        val messages = collectFeedback(vm)

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()

            actions.folders.createFolder("稍后整理")
            advanceUntilIdle()
            actions.folders.createFolder("精选")
            advanceUntilIdle()
            val created = expectMostRecentItem().folders
            assertEquals(listOf("稍后整理", "精选"), created.map { it.name })
            val firstId = created.first().id
            val secondId = created.last().id

            actions.folders.renameFolder(firstId, "重新整理")
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().folders.any { it.name == "重新整理" })

            actions.folders.reorderFolders(listOf(secondId, firstId))
            advanceUntilIdle()
            assertEquals(listOf(secondId, firstId), expectMostRecentItem().folders.map { it.id })

            actions.folders.setFoldersForItems(listOf(videoFavorite), setOf(firstId))
            advanceUntilIdle()
            val assigned = expectMostRecentItem()
            assertTrue(assigned.foldersByKey.values.any { firstId in it })
            assertEquals(1, assigned.folders.first { it.id == firstId }.count)
            assertEquals(0, assigned.folders.first { it.id == secondId }.count)

            actions.folders.deleteFolder(firstId)
            advanceUntilIdle()
            assertEquals(listOf(secondId), expectMostRecentItem().folders.map { it.id })

            actions.metadata.setAuthorOverride(videoFavorite, "作者甲")
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().effectiveAuthors.values.any { "作者甲" in it })

            actions.metadata.setTagOverride(videoFavorite, listOf("触手"))
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().tagsByKey.values.any { tags -> tags.isNotEmpty() })

            val shelf = harness.shelfRepository.createShelf("收藏片单")
            actions.item.addFavoritesToShelf(shelf.id, listOf(videoFavorite, comicFavorite))
            advanceUntilIdle()
            assertEquals(2, harness.shelfRepository.observeShelfItems(shelf.id).first().size)

            val shelvesBefore = harness.shelfRepository.observeShelvesWithSummary().first().size
            actions.item.createShelfAndAddFavorites("新收藏片单", listOf(videoFavorite))
            advanceUntilIdle()
            assertEquals("已创建「新收藏片单」并加入 1 项作品", messages.last())
            assertEquals(shelvesBefore + 1, harness.shelfRepository.observeShelvesWithSummary().first().size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `removing favorites supports one-shot undo restoring folder memberships and resetFilters`() = runTest {
        val harness = harness("fav_undo_and_reset")
        val vm = viewModel(harness)
        val actions = favoritesScreenActions(vm)
        val events = mutableListOf<LibraryFeedbackEvent>()
        val collectEvents = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.feedbackEvents.collect { events += it }
        }

        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()

            actions.folders.createFolder("我的精选")
            advanceUntilIdle()
            val folderId = expectMostRecentItem().folders.single().id
            actions.folders.setFoldersForItems(listOf(videoFavorite), setOf(folderId))
            advanceUntilIdle()
            assertTrue(folderId in expectMostRecentItem().foldersByKey[videoFavorite.compositeKey].orEmpty())

            actions.item.removeFavorite(videoFavorite)
            advanceUntilIdle()
            assertEquals(listOf("c1"), expectMostRecentItem().items.map { it.targetId })
            val undoEvent = events.last()
            assertEquals("撤销", undoEvent.actionLabel)

            undoEvent.onAction?.invoke()
            advanceUntilIdle()
            val restored = expectMostRecentItem()
            assertEquals(2, restored.totalCount)
            assertTrue(folderId in restored.foldersByKey[videoFavorite.compositeKey].orEmpty())

            actions.filters.updateSearchQuery("never-matches-anything")
            advanceUntilIdle()
            assertEquals(0, expectMostRecentItem().items.size)
            actions.filters.resetFilters()
            advanceUntilIdle()
            assertEquals(2, expectMostRecentItem().items.size)

            cancelAndIgnoreRemainingEvents()
        }
        collectEvents.cancel()
    }
}
