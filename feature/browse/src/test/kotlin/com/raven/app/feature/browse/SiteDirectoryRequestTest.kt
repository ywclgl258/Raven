package com.raven.app.feature.browse

import com.raven.app.core.sitespi.DirectorySource
import com.raven.app.core.sitespi.SitePlugin
import app.cash.turbine.test
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SiteDirectoryRequestTest {
    @get:Rule val mainRule = MainDispatcherRule()

    @Test
    fun `clearing an in flight remote query keeps the unfiltered directory`() = runTest(mainRule.dispatcher) {
        val filtered = CompletableDeferred<List<DirectoryEntry>>()
        val vm = directoryModel { _, _, query ->
            if (query == null) listOf(entry("unfiltered")) else withContext(NonCancellable) { filtered.await() }
        }
        vm.uiState.test {
            runCurrent()
            vm.updateFilterQuery("remote")
            vm.submitRemoteFilter()
            runCurrent()

            vm.updateFilterQuery("")
            runCurrent()
            assertEquals(listOf("unfiltered"), expectMostRecentItem().entries.map { it.entry.id })

            filtered.complete(listOf(entry("remote")))
            runCurrent()
            assertEquals(listOf("unfiltered"), vm.uiState.value.entries.map { it.entry.id })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `old pagination failure cannot mark the replacement section as failed`() = runTest(mainRule.dispatcher) {
        val delayedPage = CompletableDeferred<Unit>()
        val vm = directoryModel { section, page, _ ->
            when {
                page == 2 -> withContext(NonCancellable) {
                    delayedPage.await()
                    error("old page failed")
                }
                section == "tags" -> (1..12).map { entry("tag-$it") }
                else -> listOf(entry("artist"))
            }
        }
        vm.uiState.test {
            runCurrent()
            vm.loadNextPage()
            runCurrent()
            vm.selectSection("artists")
            runCurrent()
            delayedPage.complete(Unit)
            runCurrent()

            val state = expectMostRecentItem()
            assertEquals("artists", state.activeSection)
            assertEquals(listOf("artist"), state.entries.map { it.entry.id })
            assertFalse(state.isLoadingMore)
            assertNull(state.paginationErrorMessage)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun loadedDirectoryDoesNotSendTheLocalNeedleOrRequestPageTwo() = runTest(mainRule.dispatcher) {
        val requests = mutableListOf<Pair<Int, String?>>()
        val vm = directoryModel(localSnapshot = true) { _, page, query ->
            requests += page to query
            (1..400).map { entry("name-$it") }
        }
        vm.uiState.test {
            runCurrent()
            vm.updateFilterQuery("name-401")
            vm.submitRemoteFilter()
            vm.loadNextPage()
            runCurrent()
            val empty = expectMostRecentItem()
            assertEquals(400, empty.totalLoadedCount)
            assertEquals(emptyList<DirectoryDisplayEntry>(), empty.entries)
            assertFalse(empty.hasMore)
            vm.updateFilterQuery("name-400")
            vm.refresh()
            runCurrent()
            assertEquals("name-400", expectMostRecentItem().entries.single().entry.id)
            assertEquals(listOf(1 to null, 1 to null), requests)
            vm.selectSection("artists")
            runCurrent()
            assertFalse(expectMostRecentItem().loadedOnly)
            vm.loadNextPage()
            runCurrent()
            assertEquals(2 to null, requests.last())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun filteringPagedArchivesKeepsAllLoadedPagesAndNeverSendsTheNeedle() = runTest(mainRule.dispatcher) {
        val requests = mutableListOf<Pair<Int, String?>>()
        val vm = directoryModel(localPages = true) { _, page, query ->
            requests += page to query
            listOf(entry("name-$page"))
        }
        vm.uiState.test {
            runCurrent()
            vm.loadNextPage()
            runCurrent()
            vm.updateFilterQuery("name-2")
            vm.submitRemoteFilter()
            vm.loadNextPage()
            runCurrent()
            val filtered = expectMostRecentItem()
            assertEquals(2, filtered.totalLoadedCount)
            assertEquals("name-2", filtered.entries.single().entry.id)
            vm.updateFilterQuery("")
            runCurrent()
            vm.loadNextPage()
            runCurrent()
            assertEquals(3, expectMostRecentItem().entries.size)
            assertEquals(listOf(1 to null, 2 to null, 3 to null), requests)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun directoryModel(
        localSnapshot: Boolean = false,
        localPages: Boolean = false,
        load: suspend (String, Int, String?) -> List<DirectoryEntry>,
    ): SiteDirectoryViewModel {
        val harness = BrowseTestHarness(mainRule.dispatcher)
        val plugin = FakeSitePlugin(
            descriptor = SiteDescriptor(
                id = SiteId.R34V,
                displayName = "Directory",
                primaryKind = MediaKind.VIDEO,
                defaultHost = "directory.example",
            ),
            directoryHandler = load,
        )
        val directory = object : SitePlugin by plugin {
            override val directorySource = object : DirectorySource by requireNotNull(plugin.directorySource) {
                override fun loadedOnly(section: String) = localSnapshot && section == "tags"
                override fun filterLoadedPages(section: String) = localPages
            }
        }
        return SiteDirectoryViewModel(
            route = RavenRoute.SiteDirectory(siteId = SiteId.R34V.value, section = "tags"),
            siteRegistry = SiteRegistry(listOf(directory)),
            preferencesRepository = harness.preferencesRepository,
            dispatchers = harness.dispatchers,
        )
    }

    private fun entry(id: String) = DirectoryEntry(
        SiteId.R34V, id, id, "https://directory.example/$id", SearchScope.TAG,
    )
}
