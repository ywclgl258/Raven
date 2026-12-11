package com.raven.app.feature.library

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryHubViewModelTest {
    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `selectTab updates uiState immediately without blocking on initial content emission`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("hub4"))
        val vm = harness.libraryHubViewModel()

        vm.uiState.test {
            assertEquals(LibraryHubTab.FAVORITES, awaitItem().selectedTab)
            vm.selectTab(LibraryHubTab.LOCAL)
            assertEquals(LibraryHubTab.LOCAL, awaitItem().selectedTab)
            vm.selectTab(LibraryHubTab.DOWNLOADS)
            assertEquals(LibraryHubTab.DOWNLOADS, awaitItem().selectedTab)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `null initialTab recomposition preserves previously selected sub tab`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("hub5"))
        val vm = harness.libraryHubViewModel()

        vm.uiState.test {
            assertEquals(LibraryHubTab.FAVORITES, awaitItem().selectedTab)
            vm.selectTab(LibraryHubTab.DOWNLOADS)
            assertEquals(LibraryHubTab.DOWNLOADS, awaitItem().selectedTab)

            // Simulates returning to top-level Library route (initialTab == null): must NOT reset to FAVORITES.
            resolveInitialLibraryHubTab(null)?.let(vm::selectTab)
            assertEquals(LibraryHubTab.DOWNLOADS, vm.uiState.value.selectedTab)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun restoredDownloadTabIsAvailableBeforeLibraryContentLoads() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("restore"))
        val saved = SavedStateHandle()
        harness.libraryHubViewModel(saved).selectTab(LibraryHubTab.DOWNLOADS)
        val restored = SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
        assertEquals(LibraryHubTab.DOWNLOADS, harness.libraryHubViewModel(restored).uiState.value.selectedTab)
    }
}

internal fun LibraryTestHarness.libraryHubViewModel(
    handle: SavedStateHandle = SavedStateHandle(),
    preferencesRepository: com.raven.app.core.database.repository.PreferencesRepository? = null,
    privateLibrary: com.raven.app.core.database.PrivateLibraryAccess? = null,
) =
    LibraryHubViewModel(
        savedStateHandle = handle,
        dependencies = LibraryHubViewModelDependencies(
            shelfRepository = shelfRepository,
            historyRepository = historyRepository,
            favoriteRepository = favoriteRepository,
            bookmarkRepository = bookmarkRepository,
            subscriptionRepository = subscriptionRepository,
            downloadGateway = downloadGateway,
            localLibraryImporter = localLibraryImporter,
            siteRegistry = siteRegistry,
            dispatchers = dispatchers,
            clockMs = clock,
            preferencesRepository = preferencesRepository,
            privateLibrary = privateLibrary,
        ),
    )
