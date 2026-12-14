package com.raven.app.feature.browse

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.sites.video.HanimeSitePlugin
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

    @Test
    fun siteFeedSeparatesGuestEmptyAndExpiredThenOpensOnlyTheSelectedVideo() {
        val route = RavenRoute.SiteFeed(plugin.id.value, section = "my_saves", title = "稍后再看")
        val vm = SiteFeedViewModel(
            route, registry, harness.preferencesRepository, harness.historyRepository, harness.shelfRepository,
            harness.subscriptionRepository, harness.dispatchers, SiteFeedViewModelDependencies(sessionStore = sessions),
        )
        compose.setContent { RavenTheme(uiSoundEffectsEnabled = false) { SiteFeedScreen(route, navigator, viewModel = vm) } }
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

    @Test
    fun discoveryOpensSameSourceWithoutStoringPrivateFilter() {
        signIn()
        val vm = ExploreViewModel(
            registry, harness.preferencesRepository, harness.historyRepository, harness.shelfRepository,
            harness.dispatchers, ExploreViewModelDependencies(sessionStore = sessions),
        )
        val filters = ExploreFilterActions({ vm.selectSection(it) }, {}, {}, {}, { _, _ -> }, {}, { _, _ -> })
        val feed = ExploreFeedActions(vm::refresh, vm::loadNextPage, vm::saveBrowsePosition)
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                val ui by vm.uiState.collectAsState()
                val overlays = rememberExploreOverlays(ui.activeSite?.id)
                Box(Modifier.fillMaxSize().background(LocalRavenColors.current.canvas)) {
                    ExploreDiscoveryPane(ui, ExploreDiscoveryActions(), filters, overlays, navigator, false, false, {}, {}) {
                        ExploreDiscoveryFeed(filters, feed, ui, navigator, null, {}, overlays, ui.activeSite, ui.exploreFilterLabels())
                    }
                }
            }
        }
        compose.onNodeWithTag("explore_channel_feed:my_saves").performScrollTo().performClick()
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

    private fun capture(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        val output = File("build/outputs/hanime-origin/$name.png")
        requireNotNull(output.parentFile).mkdirs()
        output.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
