package com.raven.app.feature.browse

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SearchSource
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.sites.comic.EhentaiSitePlugin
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
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h840dp-night-xhdpi")
class EhSearchInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val harness = BrowseTestHarness(UnconfinedTestDispatcher())
    private val sessions = InMemorySiteSessionStore()
    private val urls = mutableListOf<String>()
    private val searches = mutableListOf<FeedRequest>()
    private var downloads = 0
    private var body = """<table class="itg"><tr><td><a href="/g/711/abc123/">山间小路</a></td></tr></table>"""
    private val eh = EhentaiSitePlugin(object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            urls += request.url
            return SiteHttpResponse(200, request.url, body = body.toByteArray())
        }
    }, sessions)
    private val plugin = object : SitePlugin by eh {
        override val searchSource = object : SearchSource by eh.searchSource {
            override suspend fun search(request: FeedRequest): FeedPage {
                searches += request
                return eh.searchSource.search(request)
            }
        }
    }
    private val registry = SiteRegistry(listOf(plugin))

    @Test
    fun guestSavesExplicitLanguageAlone() = verifyGuestSearch(withExclusions = false)

    @Test
    fun guestReplaysLanguageAndExclusionsAndCanFavoriteLocally() = verifyGuestSearch(withExclusions = true)

    private fun verifyGuestSearch(withExclusions: Boolean) {
        runBlocking { harness.preferencesRepository.tutorials.markTutorialsSeen(FeatureTutorialIds.ALL) }
        val vm = SearchViewModel(dependencies = SearchViewModelDependencies(
            siteRegistry = registry, preferencesRepository = harness.preferencesRepository,
            searchHistoryRepository = harness.searchHistoryRepository, subscriptionRepository = harness.subscriptionRepository,
            historyRepository = harness.historyRepository, shelfRepository = harness.shelfRepository,
            dispatchers = harness.dispatchers, sessionStore = sessions, favoriteRepository = harness.favoriteRepository,
            downloadStateRepository = harness.downloadStateRepository, downloadEnqueuer = { downloads++ },
        ))
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) { SearchScreen(ScreenshotBrowseNavigator, viewModel = vm) }
        }
        compose.onNodeWithTag("search_save_button").assertDoesNotExist()
        val query = if (withExclusions) "-artist:cloud -landscape" else ""
        if (withExclusions) compose.onNode(hasSetTextAction()).performTextInput(query)
        openAdvancedFilters()
        if (withExclusions) compose.onNodeWithContentDescription("输入要排除的标签").performTextInput("landscape")
        compose.onNodeWithText("日文").performScrollTo().performClick()
        compose.onNodeWithTag("advanced_filter_apply_button").performScrollTo().performClick()
        compose.onNodeWithText("山间小路").assertIsDisplayed()
        val original = searches.single()
        assertNull(original.section)
        assertNull(original.query)
        assertEquals(ComicLanguage.JAPANESE, original.language)
        val expectedTags = if (withExclusions) listOf("landscape", "artist:cloud") else emptyList()
        assertEquals(expectedTags, original.advancedFilters.excludeTags)
        val url = urls.last()
        val exclusions = if (withExclusions) " -landscape$ -artist:cloud$" else ""
        assertEquals("/", Uri.parse(url).path)
        assertEquals("on", Uri.parse(url).getQueryParameter("f_sfl"))
        assertEquals("language:japanese$" + exclusions, Uri.parse(url).getQueryParameter("f_search"))
        val beforeSave = urls.size
        if (!withExclusions) capture("language")
        compose.onNodeWithTag("search_save_button").assertIsDisplayed().performClick()
        compose.onNodeWithTag("save_search_confirm_button").performClick()
        compose.runOnIdle { assertEquals(beforeSave, urls.size) }
        openAdvancedFilters()
        compose.onNodeWithTag("advanced_filter_reset_button").performClick()
        compose.onNodeWithText("取消").performScrollTo().performClick()
        if (query.isBlank()) compose.onNode(hasSetTextAction()).performTextInput("mountain")
        compose.onNodeWithContentDescription("清除搜索内容").performClick()
        val saved = compose.runOnIdle { vm.uiState.value.savedSearches.single() }
        assertEquals(listOf(eh.id), saved.siteIds)
        assertEquals(query, saved.query)
        assertEquals(ComicLanguage.JAPANESE, saved.language)
        assertEquals(if (withExclusions) listOf("landscape") else emptyList(), saved.filters.excludeTags)
        val shortcut = compose.onNodeWithTag("saved_search_chip_${saved.id}").assertIsDisplayed()
        if (withExclusions) capture("shortcut")
        runBlocking {
            harness.preferencesRepository.sites.setSiteLanguage(eh.id, ComicLanguage.CHINESE)
            harness.preferencesRepository.privacy.setIncognitoMode(true)
            harness.searchHistoryRepository.clearSite(eh.id)
        }
        shortcut.performClick()
        val result = compose.onNodeWithText("山间小路").assertIsDisplayed()
        assertEquals(listOf(original, original), searches)
        assertTrue(compose.runOnIdle { vm.uiState.value.searchHistory.isEmpty() })
        assertEquals(url, urls.last())
        assertTrue(urls.none { "/watched" in it || "/mytags" in it })
        if (!withExclusions) return
        val beforeFavorite = urls.size
        result.performTouchInput { longClick() }
        compose.onNodeWithText("收藏作品").performClick()
        compose.runOnIdle {
            assertEquals(setOf(vm.uiState.value.singleSiteItems.single().compositeKey), vm.favoriteKeys.value)
            assertEquals(beforeFavorite, urls.size)
            assertEquals(0, downloads)
        }
    }

    @Test
    fun watchedIsGatedAndExplicitEmptyHasNoLoginPrompt() {
        val route = RavenRoute.SiteFeed(eh.id.value, section = "watched", title = "我的关注")
        val vm = SiteFeedViewModel(
            route, registry, harness.preferencesRepository, harness.historyRepository, harness.shelfRepository,
            harness.subscriptionRepository, harness.dispatchers, SiteFeedViewModelDependencies(sessionStore = sessions),
        )
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                SiteFeedScreen(route, ScreenshotBrowseNavigator, viewModel = vm)
            }
        }
        compose.onNodeWithTag("browse_auth_gate_card").assertIsDisplayed()
        assertTrue(urls.isEmpty())
        body = "<p>No hits found</p>"
        compose.runOnIdle {
            sessions.saveCookies(eh.id, mapOf("ipb_member_id" to "42", "ipb_pass_hash" to "fixture_cookie_value"))
        }
        compose.onNodeWithText("暂无列表内容").assertIsDisplayed()
        compose.onNodeWithTag("browse_auth_gate_card").assertDoesNotExist()
        capture("watched-empty")
        body = "<form action='?act=Login'><input type='password'></form><p>No hits found</p>"
        compose.onNodeWithText("重新加载").performClick()
        compose.onNodeWithTag("browse_auth_gate_card").assertIsDisplayed()
        compose.onNodeWithText("暂无列表内容").assertDoesNotExist()
        assertTrue(urls.all { Uri.parse(it).path == "/watched" })
        assertTrue(searches.isEmpty())
    }

    private fun openAdvancedFilters() {
        compose.onNodeWithTag("search_filters_button").performClick()
        compose.onNodeWithTag("search_advanced_filter_button").performClick()
    }

    private fun capture(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        val output = File("build/outputs/eh-search/$name.png")
        requireNotNull(output.parentFile).mkdirs()
        output.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
