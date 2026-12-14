package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.model.AdvancedSearchFilters
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.sites.video.HanimeSitePlugin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HanimeFilterSessionTest {
    @get:Rule val main = MainDispatcherRule()
    private val sessions = InMemorySiteSessionStore()
    private val requests = mutableListOf<SiteHttpRequest>()
    private var profile = ""
    private val plugin = HanimeSitePlugin(object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            requests += request
            val html = """
                <header>$profile</header>
                <div class="video-item-container" title="work">
                    <a class="video-link" href="/watch?v=$firstId">watch</a>
                </div>
            """.trimIndent()
            return SiteHttpResponse(200, request.url, body = html.toByteArray())
        }
    }, sessions)
    private var firstId = "111"

    private fun explore(harness: BrowseTestHarness = BrowseTestHarness(main.dispatcher)): ExploreViewModel {
        return ExploreViewModel(
            SiteRegistry(listOf(plugin)), harness.preferencesRepository, harness.historyRepository,
            harness.shelfRepository, harness.dispatchers, ExploreViewModelDependencies(sessionStore = sessions),
        )
    }

    private suspend fun signIn(id: String) {
        firstId = id
        profile = """<a id="user-modal-trigger" href="/user/$id">me</a>"""
        plugin.authProvider.importCookiesFromVerifiedPage(
            mapOf("hanime1_session" to "fixture-$id"), plugin.descriptor.baseUrl, profile,
        )
    }

    private fun <T> TestScope.record(flow: StateFlow<T>): List<T> {
        val states = mutableListOf<T>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.collect { states += it } }
        return states
    }

    private suspend fun TestScope.applyPublicPreset(vm: ExploreViewModel) {
        advanceUntilIdle()
        vm.selectSection(vm.uiState.value.availableSections.single { it.id == "today" })
        advanceUntilIdle()
        vm.applyAdvancedFilters(AdvancedSearchFilters(brand = "public"))
        advanceUntilIdle()
    }

    private suspend fun TestScope.applyAccountBrand(vm: ExploreViewModel) {
        advanceUntilIdle()
        vm.selectSection(vm.uiState.value.availableSections.single { it.id == "my_saves" })
        advanceUntilIdle()
        vm.applyAdvancedFilters(AdvancedSearchFilters(brand = "account-A"))
        advanceUntilIdle()
        assertEquals("account-A", vm.uiState.value.filter.advancedFilters.brand)
    }

    @Test
    fun accountFilterNeverSurvivesLogoutOrAQueuedApply() = runTest(main.dispatcher) {
        signIn("111")
        val vm = explore()
        val states = record(vm.uiState)
        applyAccountBrand(vm)
        val rendered = states.last()
        val late = vm.filterActions(rendered)
        vm.applyAdvancedFilters(AdvancedSearchFilters(brand = "queued-A"))
        plugin.authProvider.logout()
        advanceUntilIdle()
        assertTrue(states.last().authGateRequired)
        assertTrue(states.last().filter.advancedFilters.isEmpty)
        signIn("222")
        advanceUntilIdle()
        late.onApplyDateRange("2023-01-01", null)
        vm.filterActions(rendered).onApplyAdvancedFilters(AdvancedSearchFilters(brand = "late-A"), ComicLanguage.ALL)
        advanceUntilIdle()
        assertEquals("222", states.last().items.single().id)
        assertTrue(states.last().filter.advancedFilters.isEmpty)
    }

    @Test
    fun accountFilterIsDiscardedWhenStoppedAndNeverReplayedForAnotherAccount() = runTest(main.dispatcher) {
        signIn("111")
        val vm = explore()
        vm.uiState.test {
            applyAccountBrand(vm)
            cancelAndIgnoreRemainingEvents()
        }
        runCurrent()
        plugin.authProvider.logout()
        signIn("222")
        val states = record(vm.uiState)
        advanceUntilIdle()
        assertTrue(states.all { it.filter.advancedFilters.isEmpty })
        assertEquals("222", states.last().items.single().id)
    }

    @Test
    fun sameAccountResumeDropsInputAndRejectsStoppedSheet() = runTest(main.dispatcher) {
        signIn("111")
        val vm = explore()
        lateinit var late: ExploreFilterActions
        vm.uiState.test {
            applyAccountBrand(vm)
            late = vm.filterActions(vm.uiState.value)
            cancelAndIgnoreRemainingEvents()
        }
        runCurrent()
        val states = record(vm.uiState)
        advanceUntilIdle()
        late.onApplyDateRange("2023-01-01", null)
        advanceUntilIdle()
        assertTrue(states.all { it.filter.advancedFilters.isEmpty })
        assertEquals("111", states.last().items.single().id)
    }

    @Test
    fun consecutiveEditsStayInSessionAndFilteredEmptyIsNotAnEmptyShelf() = runTest(main.dispatcher) {
        signIn("111")
        val vm = explore()
        val states = record(vm.uiState)
        applyAccountBrand(vm)
        val actions = vm.filterActions(states.last())
        actions.onResetAdvancedFilters()
        actions.onApplyAdvancedFilters(AdvancedSearchFilters(minDurationMinutes = 55), ComicLanguage.ALL)
        advanceUntilIdle()
        val filtered = states.last()
        assertEquals(55, filtered.filter.advancedFilters.minDurationMinutes)
        assertTrue(filtered.items.isEmpty())
        assertNull(filtered.errorMessage)
        assertNull(filtered.watchLaterFeed)
        actions.onResetAdvancedFilters()
        advanceUntilIdle()
        assertEquals("111", states.last().items.single().id)
    }

    @Test
    fun clearingAccountResultsClosesThePageWithoutChangingThePublicPreset() = runTest(main.dispatcher) {
        signIn("111")
        val harness = BrowseTestHarness(main.dispatcher)
        val vm = explore(harness)
        val states = record(vm.uiState)
        applyPublicPreset(vm)
        val preset = harness.preferencesRepository.currentSettings().exploreFilterFor(plugin.id)
        applyAccountBrand(vm)
        val actions = vm.filterActions(states.last())
        actions.onClearFilters()
        advanceUntilIdle()
        assertFalse(states.last().isBrowsing)
        assertNull(states.last().accountFilterEpoch)
        assertEquals("today", states.last().requestedSectionSpec?.id)
        assertEquals(preset, states.last().filter)
        actions.onApplyAdvancedFilters(AdvancedSearchFilters(brand = "late-A"), ComicLanguage.ALL)
        actions.onApplyDateRange("2023-01-01", null)
        advanceUntilIdle()
        assertFalse(states.last().isBrowsing)
        assertEquals(preset, states.last().filter)
        assertEquals(preset, harness.preferencesRepository.currentSettings().exploreFilterFor(plugin.id))
        vm.selectSection(states.last().availableSections.single { it.id == "my_saves" })
        advanceUntilIdle()
        assertTrue(states.last().isBrowsing)
        assertEquals("my_saves", states.last().filter.section)
        assertTrue(states.last().filter.advancedFilters.isEmpty)
    }

    @Test
    fun privateBrandDoesNotReplacePublicPresetWhenChangingSection() = runTest(main.dispatcher) {
        signIn("111")
        val harness = BrowseTestHarness(main.dispatcher)
        val vm = explore(harness = harness)
        val states = record(vm.uiState)
        applyPublicPreset(vm)
        applyAccountBrand(vm)
        val late = vm.filterActions(states.last())
        vm.selectSection(states.last().availableSections.single { it.id == "today" })
        advanceUntilIdle()
        late.onApplyAdvancedFilters(AdvancedSearchFilters(brand = "late-A"), ComicLanguage.ALL)
        advanceUntilIdle()
        assertTrue(requests.none { "account-A" in it.url || "late-A" in it.url })
        val stored = harness.preferencesRepository.currentSettings().exploreFilterFor(plugin.id)
        assertEquals("public", stored.advancedFilters.brand)
        assertEquals("public", states.last().filter.advancedFilters.brand)
    }
}
