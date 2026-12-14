package com.raven.app.feature.browse

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.view.drawToBitmap
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.sites.video.HanimeSitePlugin
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h600dp-night-xhdpi")
class HanimeOriginInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val harness = BrowseTestHarness(UnconfinedTestDispatcher())
    private val sessions = InMemorySiteSessionStore()
    private val profile = """<a id="user-modal-trigger" href="/user/111">me</a>"""
    private val card = """
        <div class="video-item-container" title="星空之旅">
            <a class="video-link" href="https://hanime1.me/watch?v=123&amp;list=private-fixture">watch</a>
        </div>
    """.trimIndent()
    private var body = profile
    private val requests = mutableListOf<SiteHttpRequest>()
    private val plugin = HanimeSitePlugin(object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            requests += request
            return SiteHttpResponse(200, request.url, body = body.toByteArray())
        }
    }, sessions)
    private val registry = SiteRegistry(listOf(plugin))
    private var opened: Pair<MediaItem, Long>? = null
    private val navigator = object : BrowseNavigator by ScreenshotBrowseNavigator {
        override fun openAccountWatchLaterVideo(item: MediaItem, authEpoch: Long) {
            opened = item to authEpoch
        }
    }

    private fun signIn() = runBlocking {
        plugin.authProvider.importCookiesFromVerifiedPage(mapOf("hanime1_session" to "fixture"), plugin.descriptor.baseUrl, profile)
    }

    private fun renderFeed(): SiteFeedViewModel {
        val route = RavenRoute.SiteFeed(plugin.id.value, section = "my_saves", title = "稍后再看")
        val vm = SiteFeedViewModel(
            route, registry, harness.preferencesRepository, harness.historyRepository, harness.shelfRepository,
            harness.subscriptionRepository, harness.dispatchers, SiteFeedViewModelDependencies(sessionStore = sessions),
        )
        compose.setContent { RavenTheme(uiSoundEffectsEnabled = false) { SiteFeedScreen(route, navigator, viewModel = vm) } }
        return vm
    }

    @Test
    fun siteFeedSeparatesGuestEmptyAndExpiredThenOpensOnlyTheSelectedVideo() {
        val vm = renderFeed()
        compose.onNodeWithText("登录 Hanime1 后", substring = true).assertIsDisplayed()
        assertTrue(requests.isEmpty())
        compose.runOnIdle { signIn() }
        compose.onNodeWithText("还没有保存").assertIsDisplayed()
        capture("account-empty")
        body = "<a href='/login'>login</a>"
        compose.onNodeWithText("重新加载").performClick()
        compose.onNodeWithText("重新登录", substring = true).assertIsDisplayed()
        compose.onNodeWithText("还没有保存").assertDoesNotExist()
        capture("account-expired")
        body = profile + card
        compose.runOnIdle { vm.refresh() }
        compose.onNodeWithText("星空之旅").performClick()
        val item = vm.uiState.value.items.single()
        assertEquals(item to sessions.authEpoch(plugin.id), opened)
        assertTrue(item.url.endsWith("/watch?v=123"))
        assertTrue(item.extra.isEmpty())
        val reads = requests.size
        compose.runOnIdle { vm.toggleWatchLater(item) }
        compose.runOnIdle {
            assertTrue(item.compositeKey in vm.uiState.value.watchLaterKeys)
            assertEquals(listOf(item), vm.uiState.value.items)
            assertEquals(reads, requests.size)
        }
    }

    private fun renderDiscovery(): ExploreViewModel {
        val vm = ExploreViewModel(
            registry, harness.preferencesRepository, harness.historyRepository, harness.shelfRepository,
            harness.dispatchers, ExploreViewModelDependencies(sessionStore = sessions),
        )
        val feed = ExploreFeedActions(vm::refresh, vm::loadNextPage, vm::saveBrowsePosition)
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                val ui by vm.uiState.collectAsState()
                val filters = vm.filterActions(ui)
                val overlays = rememberExploreOverlays(ui.activeSite?.id)
                Box(Modifier.fillMaxSize().background(LocalRavenColors.current.canvas)) {
                    ExploreDiscoveryPane(ui, ExploreDiscoveryActions(), filters, overlays, navigator, false, false, {}, {}) {
                        ExploreDiscoveryFeed(filters, feed, ui, navigator, null, {}, overlays, ui.activeSite, ui.exploreFilterLabels())
                    }
                    ExploreFilterSheetHost(filters, ui, navigator, overlays, ui.activeSite)
                }
            }
        }
        compose.onNodeWithTag("explore_channel_feed:my_saves").performScrollTo().performClick()
        return vm
    }

    @Test
    fun discoveryOpensSameSourceWithoutStoringPrivateFilter() {
        signIn()
        val vm = renderDiscovery()
        compose.onNodeWithText("还没有保存").assertIsDisplayed()
        body = profile + card
        compose.onNodeWithText("重新加载").performClick()
        compose.onNodeWithText("星空之旅").performClick()
        assertEquals(vm.uiState.value.items.single() to sessions.authEpoch(plugin.id), opened)
        assertNull(runBlocking { harness.preferencesRepository.currentSettings().exploreFilterFor(plugin.id).section })
        compose.runOnIdle { runBlocking { plugin.authProvider.logout() } }
        compose.onNodeWithTag("browse_auth_gate_card").assertIsDisplayed()
        assertNull(vm.uiState.value.watchLaterFeed)
    }

    @Test
    @Config(qualifiers = "w520dp-h680dp-night-xhdpi")
    fun guestAccountHidesLockedFiltersButCategoryAndUnlockedSheetsWork() {
        body = profile + card
        val vm = renderDiscovery()
        val category = compose.onNodeWithTag("explore_category_chip")
        val advanced = compose.onNodeWithTag("explore_advanced_chip")
        val date = compose.onNodeWithTag("explore_date_chip")
        val gate = compose.onNodeWithTag("browse_auth_gate_card")
        val advancedSheet = compose.onNodeWithTag("advanced_search_filter_sheet")
        val dateSheet = compose.onNodeWithTag("search_date_range_sheet")
        fun checkUnlocked() {
            gate.assertDoesNotExist()
            advancedSheet.assertDoesNotExist()
            dateSheet.assertDoesNotExist()
            advanced.assertIsDisplayed().performClick()
            advancedSheet.assertIsDisplayed()
            compose.onNodeWithTag("advanced_filter_apply_button").performScrollTo().performClick()
            date.assertIsDisplayed().performClick()
            dateSheet.assertIsDisplayed()
            compose.onNodeWithTag("date_range_reset_button").performClick()
        }
        gate.assertIsDisplayed()
        category.assertIsDisplayed()
        assertTrue(requests.isEmpty())
        capture("explore-guest")
        advanced.assertDoesNotExist()
        date.assertDoesNotExist()
        category.performClick()
        compose.onNodeWithText("本日排行").performScrollTo().performClick()
        compose.onNodeWithText("星空之旅").assertIsDisplayed()
        assertEquals("today", vm.uiState.value.filter.section)
        capture("explore-public")
        checkUnlocked()
        category.performClick()
        compose.onNodeWithText("原站账号 · 稍后再看").performScrollTo().performClick()
        gate.assertIsDisplayed()
        compose.runOnIdle { signIn() }
        checkUnlocked()
        advanced.performClick()
        advancedSheet.assertIsDisplayed()
        compose.runOnIdle { runBlocking { plugin.authProvider.logout() } }
        gate.assertIsDisplayed()
        advancedSheet.assertDoesNotExist()
        compose.runOnIdle { signIn() }
        checkUnlocked()
        compose.onNodeWithTag("explore_clear_filters_button").performClick()
        compose.onNodeWithTag("browse_explore_screen").assertIsDisplayed()
    }

    private fun renderList(): SiteFeedViewModel {
        signIn()
        body = profile + card
        val vm = renderFeed()
        compose.onNodeWithText("星空之旅").assertIsDisplayed()
        return vm
    }

    private fun longPressCard() = compose.onNodeWithText("星空之旅").performTouchInput { longClick() }

    @Test
    fun longPressAddsAndRemovesOnlyLocalWatchLater() {
        val vm = renderList()
        val item = vm.uiState.value.items.single()
        val reads = requests.size
        longPressCard()
        val add = compose.onNodeWithText("加入本地稍后看").assertIsDisplayed()
        capture("long-press", "raven_bottom_sheet")
        add.performClick()
        compose.runOnIdle { assertTrue(item.compositeKey in vm.uiState.value.watchLaterKeys) }
        longPressCard()
        compose.onNodeWithText("移出本地稍后看").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertTrue(vm.uiState.value.watchLaterKeys.isEmpty())
            assertEquals(listOf(item), vm.uiState.value.items)
            assertEquals(reads, requests.size)
        }
    }

    @Test
    fun longPressPickerLabelsOnlySystemShelfAndKeepsAccountCount() {
        runBlocking { harness.shelfRepository.createShelf(name = "自选稍后看") }
        val vm = renderList()
        val reads = requests.size
        longPressCard()
        compose.onNodeWithText("加入自定义片单").performClick()
        compose.onNodeWithText("自选稍后看").assertIsDisplayed()
        val local = compose.onNodeWithText("本地稍后看").assertIsDisplayed()
        capture("browse-picker", "raven_shelf_picker_sheet")
        local.performClick()
        compose.runOnIdle {
            val item = vm.uiState.value.items.single()
            assertTrue(item.compositeKey in vm.uiState.value.watchLaterKeys)
            assertTrue(Shelf.WATCH_LATER_ID in vm.inspectedShelfIds.value)
            val system = vm.shelfPickerShelves.value.single { it.shelf.id == Shelf.WATCH_LATER_ID }.shelf
            val otherSite = plugin.descriptor.copy(sections = emptyList(), featuredSectionIds = emptyList())
            assertEquals(system.name, system.pickerName(otherSite.hasAccountWatchLater))
            assertTrue(system.name != Shelf.LOCAL_WATCH_LATER_LABEL)
            assertEquals(reads, requests.size)
        }
    }

    @Test fun searchPickerSingleSiteUsesTheResultSite() = checkSearchPicker(crossSite = false)
    @Test fun searchPickerCrossSiteDoesNotReuseAnotherResultsLabel() = checkSearchPicker(crossSite = true)

    private fun checkSearchPicker(crossSite: Boolean) {
        runBlocking {
            harness.preferencesRepository.tutorials.markTutorialsSeen(FeatureTutorialIds.ALL)
            harness.shelfRepository.createShelf(name = "自选稍后看")
        }
        val hanime = sampleMediaItem(plugin.id, "123", title = "银河之旅").copy(coverUrl = "")
        val other = sampleMediaItem(SiteId.IWARA, "123", title = "海岸之旅").copy(coverUrl = "")
        val source = FakeSitePlugin(plugin.descriptor, searchHandler = { FeedPage(listOf(hanime)) })
        val ordinary = mediaSearchSite { FeedPage(listOf(other)) }
        val route = RavenRoute.Search(initialQuery = "之旅", sourceSiteId = plugin.id.value, crossSite = crossSite)
        val vm = harness.searchViewModel(listOf(source, ordinary), route)
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                SearchScreen(navigator, viewModel = vm)
            }
        }
        if (crossSite) compose.onNodeWithTag("cross_site_results_grid").assertIsDisplayed()
        val picker = "raven_shelf_picker_sheet"
        fun addFromResult(item: MediaItem, label: String, expected: Set<String>) {
            compose.onNodeWithText(item.title).assertIsDisplayed().performTouchInput { longClick() }
            compose.onNodeWithText("加入$label").assertIsDisplayed()
            compose.onNodeWithText("加入自定义片单").performClick()
            compose.onNodeWithText("自选稍后看").assertIsDisplayed()
            val system = compose.onNodeWithText(label).assertIsDisplayed()
            if (crossSite && item == hanime) capture("search-picker", picker)
            system.performClick()
            compose.runOnIdle { assertTrue(Shelf.WATCH_LATER_ID in vm.inspectedShelfIds.value) }
            val keys = runBlocking { harness.shelfRepository.observeShelfItemKeys(Shelf.WATCH_LATER_ID).first() }
            assertEquals(expected, keys)
        }
        addFromResult(hanime, "本地稍后看", setOf(hanime.compositeKey))
        if (crossSite) {
            compose.onNode(isRoot() and hasAnyDescendant(hasTestTag(picker))).performTouchInput { click(Offset(center.x, 12f)) }
            compose.onNodeWithTag(picker).assertDoesNotExist()
            addFromResult(other, "稍后看", setOf(hanime.compositeKey, other.compositeKey))
            compose.onNodeWithText("本地稍后看").assertDoesNotExist()
        }
        assertEquals(1, source.searchRequests.size)
        assertEquals(if (crossSite) 1 else 0, ordinary.searchRequests.size)
    }

    @Test
    fun cinemaHeroIdentifiesLocalActionBeforeAndAfterClick() {
        body = card
        val item = runBlocking { plugin.feedSource.loadFeed(com.raven.app.core.model.FeedRequest(plugin.id)).items.single() }
        val saved = androidx.compose.runtime.mutableStateOf(false)
        val actions = HomeFeedActions({}, {}, {}, {}, {}, {}, { _, _, _ -> }, {}, { saved.value = !saved.value })
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                val index = remember { mutableIntStateOf(0) }
                val ui = HomeUiState(activeSite = plugin.descriptor, heroItems = listOf(item),
                    watchLaterKeys = if (saved.value) setOf(item.compositeKey) else emptySet())
                LazyColumn { cinemaHero(actions, ui, navigator, index, false, Color.Transparent, true) }
            }
        }
        capture("hero")
        compose.onNodeWithText("本地稍后看").performClick()
        compose.onNodeWithText("已加入本地稍后看").assertIsDisplayed()
        capture("hero-saved")
        assertTrue(saved.value)
        assertEquals(1, requests.size)
    }

    private fun capture(name: String, sheetTag: String? = null) {
        compose.waitForIdle()
        val image = if (sheetTag == null) compose.onRoot().captureToImage().asAndroidBitmap() else {
            // PixelCopy can resolve the activity underneath a modal sheet on Robolectric.
            val sheet = compose.onNodeWithTag(sheetTag).assertIsDisplayed().fetchSemanticsNode()
            compose.runOnIdle {
                val window = (sheet.root as ViewRootForTest).view.drawToBitmap()
                val height = sheet.size.height
                Bitmap.createBitmap(window, 0, window.height - height, window.width, height)
            }
        }
        val output = File("build/outputs/hanime-origin/$name.png")
        requireNotNull(output.parentFile).mkdirs()
        output.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
