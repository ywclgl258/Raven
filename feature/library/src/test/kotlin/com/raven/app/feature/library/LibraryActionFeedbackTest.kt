package com.raven.app.feature.library

import com.raven.app.core.database.dao.FavoriteDao
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryActionFeedbackTest {
    @get:Rule val mainRule = MainDispatcherRule()
    @get:Rule val tempFolder = TemporaryFolder()

    @Test
    fun `slow active collector receives repeated results in order and replacement sees only fresh results`() = runTest {
        val feedback = LibraryActionFeedback(backgroundScope)
        val firstShown = CompletableDeferred<Unit>()
        val shown = mutableListOf<String>()
        val collector = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            feedback.messages.collect { message ->
                shown += message
                firstShown.await()
            }
        }

        feedback.show("first")
        feedback.show("repeated")
        feedback.show("repeated")
        runCurrent()
        assertEquals(listOf("first"), shown)
        firstShown.complete(Unit)
        runCurrent()
        assertEquals(listOf("first", "repeated", "repeated"), shown)

        collector.cancelAndJoin()
        feedback.show("while away")
        shown.clear()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            feedback.messages.collect { shown += it }
        }
        runCurrent()
        assertTrue(shown.isEmpty())
        feedback.show("after return")
        runCurrent()
        assertEquals(listOf("after return"), shown)
    }

    @Test
    fun `favorite removal reports a partial failure and keeps the failed item selected`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder())
        val dao = object : FavoriteDao by harness.favoriteDao {
            override suspend fun delete(siteId: String, kind: FavoriteKind, targetId: String) {
                check(targetId != "blocked") { "Fixture write failure" }
                harness.favoriteDao.delete(siteId, kind, targetId)
            }
        }
        val repository = FavoriteRepository(dao, harness.transactionRunner)
        val removed = FavoriteItem(SiteId.IWARA, "removed", FavoriteKind.VIDEO, "Removed", "https://example.invalid/removed", addedAt = 1)
        val blocked = removed.copy(targetId = "blocked", title = "Blocked", url = "https://example.invalid/blocked")
        repository.add(removed)
        repository.add(blocked)
        val viewModel = FavoritesViewModel(
            favoriteRepository = repository,
            folderRepository = harness.favoriteFolderRepository,
            authorOverrideRepository = harness.mediaAuthorOverrideRepository,
            tagOverrideRepository = harness.mediaTagOverrideRepository,
            mediaTagCacheRepository = harness.mediaTagCacheRepository,
            preferencesRepository = harness.preferencesRepository,
            shelfRepository = harness.shelfRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
        )
        val messages = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.actionFeedback.collect { messages += it } }
        advanceUntilIdle()

        viewModel.selectAllVisible()
        advanceUntilIdle()
        viewModel.removeSelected()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(listOf(blocked), state.items)
        assertTrue(state.selectionMode)
        assertEquals(setOf(blocked.compositeKey), state.selectedKeys)
        assertEquals(listOf("已移除 1 项收藏，1 项移除失败"), messages)
    }
}
