package com.raven.app.feature.browse

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.sites.video.IwaraSitePlugin
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h840dp-night-mdpi")
@OptIn(ExperimentalCoroutinesApi::class)
class IwaraHomeInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val harness = BrowseTestHarness(UnconfinedTestDispatcher())
    private val store = InMemorySiteSessionStore()
    private val requests = mutableListOf<String>()
    private val plugin = IwaraSitePlugin(object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            val url = request.url
            requests += url
            val page = if ("page=1" in url) 1 else 0
            val label = when {
                "sort=trending" in url -> "Quiet Harbor"
                "sort=likes" in url -> "First Light"
                "/images?" in url -> "Coast"
                else -> "Blue Hour"
            }
            val items = (1..20).joinToString(",") {
                val number = page * 20 + it
                val id = label.replace(" ", "") + number
                """{"id":"$id","title":"$label $number","file":{"duration":182},"numImages":12,"thumbnail":{"width":600,"height":800}}"""
            }
            val data = """{"page":$page,"limit":20,"count":40,"results":[$items]}"""
            return SiteHttpResponse(code = 200, finalUrl = url, body = data.toByteArray())
        }
    }, store)
    private val channels = mutableListOf<RavenRoute.SiteFeed>()
    private lateinit var home: HomeViewModel
    private var search by mutableStateOf<SearchViewModel?>(null)
    private val navigator = object : BrowseNavigator by ScreenshotBrowseNavigator {
        override fun openSiteFeed(route: RavenRoute.SiteFeed) { channels += route }
        override fun openHomeSearch(sourceSiteId: SiteId?, mediaKind: MediaKind?, initialQuery: String?) {
            val route = RavenRoute.Search(initialQuery, sourceSiteId = sourceSiteId?.value, initialMediaKind = mediaKind?.name)
            search = harness.searchViewModel(listOf(plugin), route, requireNotNull(home.homeSearchContext(route)))
        }
    }

    private fun render() {
        runBlocking {
            harness.preferencesRepository.tutorials.setSiteSwitchTutorialSeen(true)
            harness.preferencesRepository.tutorials.markTutorialsSeen(FeatureTutorialIds.ALL)
        }
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                val holder = rememberSaveableStateHolder()
                val current = search
                if (current == null) {
                    holder.SaveableStateProvider("home") {
                        if (!::home.isInitialized) home = harness.homeViewModel(SiteRegistry(listOf(plugin)), store)
                        HomeScreen(navigator, viewModel = home)
                    }
                } else {
                    SearchScreen(navigator, viewModel = current, onNavigateBack = { search = null })
                }
            }
        }
    }

    @Test fun galleryChannelsAndPageTwoSurviveVideoSearch() {
        render()
        compose.onNodeWithText("视频").assertIsSelected()
        compose.onNodeWithTag("cinema_home_list").assertIsDisplayed()
        capture("video")
        compose.onNodeWithTag("home_channel_subscriptions").assertIsDisplayed().performClick()
        assertEquals("subscriptions", channels.last().section)
        assertEquals(2, requests.size)
        compose.onNodeWithText("图库").performClick().assertIsSelected()
        val grid = compose.onNodeWithTag("gallery_masonry_grid").assertIsDisplayed()
        capture("gallery")
        compose.onNodeWithTag("home_channel_subscriptions").assertDoesNotExist()
        compose.onNodeWithTag("home_channel_subscriptions-images").assertIsDisplayed().performClick()
        assertEquals("subscriptions-images", channels.last().section)
        compose.onNodeWithTag("home_channel_image-likes").assertIsDisplayed().performClick()
        val ranked = channels.last()
        assertEquals("image-likes", ranked.section)
        assertEquals("LIKES", ranked.sort)
        assertEquals("PHOTO", ranked.mediaKind)
        compose.onNodeWithText("查看全部").assertIsDisplayed().performClick()
        assertEquals(4, channels.size)
        assertEquals(ranked, channels.last())
        grid.performScrollToIndex(20)
        compose.waitForIdle()
        assertEquals(2, home.uiState.value.currentPage)
        grid.performScrollToIndex(27)
        val anchor = compose.onNodeWithText("Coast 28").assertIsDisplayed()
        val bounds = anchor.fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText("视频").performClick()
        compose.onNodeWithTag("home_search_button").performClick()
        compose.onNodeWithText("视频").assertIsSelected()
        compose.onNode(hasSetTextAction()).performTextInput("river")
        compose.onNodeWithTag("search_submit_button").performClick()
        compose.runOnIdle {
            assertTrue(requests.any { "type=videos&query=river" in it })
            search = null
        }
        compose.onNodeWithText("图库").performClick()
        assertEquals(bounds, anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        assertEquals(2, home.uiState.value.currentPage)
        assertEquals(1, requests.count { "/images?page=1" in it })
        compose.onNodeWithTag("home_search_button").performClick()
        compose.onNodeWithText("图库").assertIsSelected()
        compose.runOnIdle {
            assertEquals("", search?.uiState?.value?.query)
            search = null
        }
        compose.onNodeWithText("视频").performClick()
        compose.onNodeWithTag("home_search_button").performClick()
        compose.onNode(hasSetTextAction()).assertIsDisplayed()
        compose.runOnIdle { assertEquals("river", search?.uiState?.value?.query) }
    }

    @Test @Config(qualifiers = "w860dp-h1100dp-night-mdpi")
    fun wideHomeShowsBothNativeLayouts() {
        render()
        compose.onNodeWithTag("cinema_home_list").assertIsDisplayed()
        capture("video-wide")
        compose.onNodeWithText("图库").performClick()
        compose.onNodeWithTag("home_channel_image-likes").assertIsDisplayed()
        capture("gallery-wide")
    }

    private fun capture(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        val output = File("build/outputs/iwara-home/$name.png")
        requireNotNull(output.parentFile).mkdirs()
        output.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
