package com.raven.app.feature.browse

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import java.io.File
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.raven.app.core.designsystem.component.LocalRavenImageRequestDecorator
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.sites.video.HanimeSitePlugin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w860dp-h1350dp-mdpi")
class HanimeChannelAccessTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun onlyPrivateFeedCoversDisableBothCoilCaches() {
        val requests = mutableMapOf<Long?, ImageRequest>()
        compose.setContent {
            for (epoch in listOf(null, 1L)) {
                SiteFeedSessionScope(epoch) {
                    val builder = ImageRequest.Builder(LocalContext.current).data("https://cdn.example.test/cover.jpg")
                    requests[epoch] = LocalRavenImageRequestDecorator.current(builder, null).build()
                }
            }
        }
        compose.runOnIdle {
            assertEquals(CachePolicy.DISABLED, requests.getValue(1L).memoryCachePolicy)
            assertEquals(CachePolicy.DISABLED, requests.getValue(1L).diskCachePolicy)
            assertEquals(CachePolicy.ENABLED, requests.getValue(null).memoryCachePolicy)
            assertEquals(CachePolicy.ENABLED, requests.getValue(null).diskCachePolicy)
        }
    }

    @Test
    fun privateGridRestoresScrollOnlyForTheSameSession() {
        val visible = mutableStateOf(true)
        val epoch = mutableStateOf(1L)
        var start = 21
        var position = -1
        compose.setContent {
            val holder = rememberSaveableStateHolder()
            if (visible.value) holder.SaveableStateProvider("feed") {
                SiteFeedSessionScope(epoch.value) {
                    position = rememberLazyGridState(initialFirstVisibleItemIndex = start).firstVisibleItemIndex
                }
            }
        }
        compose.runOnIdle {
            assertEquals(21, position)
            visible.value = false
        }
        compose.runOnIdle {
            start = 0
            visible.value = true
        }
        compose.runOnIdle {
            assertEquals(21, position)
            epoch.value = 2L
        }
        compose.runOnIdle { assertEquals(0, position) }
    }

    @Test
    fun shortcutsMatchAllChannelsAcrossLoginAndLogout() {
        val harness = BrowseTestHarness(UnconfinedTestDispatcher())
        val sessions = InMemorySiteSessionStore()
        val hanime = HanimeSitePlugin(object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest) = error("Unexpected network request")
        }, sessions)
        val plugin = object : SitePlugin by hanime {
            override val feedSource = FakeSitePlugin(hanime.descriptor, homeHandler = { HomeFeed(siteId = hanime.id) }).feedSource
        }
        val registry = SiteRegistry(listOf(plugin))
        val home = HomeViewModel(
            registry, harness.preferencesRepository, harness.historyRepository, harness.favoriteRepository,
            harness.shelfRepository, harness.browsePositionRepository, harness.dispatchers,
            HomeViewModelDependencies(sessionStore = sessions),
        )
        val channels = SiteFunctionsViewModel(
            RavenRoute.SiteFunctions(hanime.id.value), registry, harness.preferencesRepository,
            harness.favoriteRepository, harness.downloadStateRepository, harness.subscriptionRepository, harness.dispatchers,
        )
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                Column(Modifier.background(LocalRavenColors.current.canvas)) {
                    val state by home.uiState.collectAsState()
                    HomeAccountShortcuts(hanime.id, state, ScreenshotBrowseNavigator)
                    HomeChannelShortcuts(hanime.id, state, ScreenshotBrowseNavigator)
                    SiteFunctionsScreen(channels.route, ScreenshotBrowseNavigator, viewModel = channels)
                }
            }
        }
        val privateIds = setOf("my_likes", "my_saves", "my_subscriptions")
        fun checkChannels(signedIn: Boolean) {
            compose.runOnIdle { channels.refreshAuthState() }
            compose.waitForIdle()
            val state = home.uiState.value
            assertEquals(signedIn, channels.uiState.value.authState.isAuthenticated)
            assertEquals(signedIn, state.channelAccess.isAuthenticated)
            assertEquals(listOf("recent", "today"), state.featuredSections.map { it.id })
            assertEquals(privateIds, state.accountSections.map { it.id }.toSet())
            val needsLogin = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "需登录")
            val signInLabel = hasText("需登录")
            compose.onNodeWithText("原站账号").assertIsDisplayed()
            for (section in state.featuredSections + state.accountSections) {
                val locked = !signedIn && section.id in privateIds
                if (section.id in privateIds) {
                    compose.onNodeWithTag("home_channel_${section.id}").assert(hasText(section.title))
                }
                compose.onNodeWithTag("home_channel_${section.id}").assertIsDisplayed()
                    .assert(if (locked) needsLogin else !needsLogin)
                compose.onNodeWithTag("site_channel_${section.channelKey}").assertIsDisplayed()
                    .assert(if (locked) signInLabel else !signInLabel)
            }
        }
        checkChannels(signedIn = false)
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        val file = File("build/outputs/hanime-origin/account-channels.png")
        requireNotNull(file.parentFile).mkdirs()
        file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        runBlocking {
            hanime.authProvider.importCookiesFromVerifiedPage(
                mapOf("hanime1_session" to "fixture"), hanime.descriptor.baseUrl,
                """<a id="user-modal-trigger" href="/user/4242">me</a>""",
            )
        }
        checkChannels(signedIn = true)
        runBlocking { hanime.authProvider.logout() }
        checkChannels(signedIn = false)
    }
}
