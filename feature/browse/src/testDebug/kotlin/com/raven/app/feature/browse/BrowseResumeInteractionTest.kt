package com.raven.app.feature.browse

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteAccountList
import com.raven.app.core.model.accountSection
import com.raven.app.core.sitespi.AccountFolders
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp")
class BrowseResumeInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun expiredFolderOffersNewSelectionInsteadOfRetryingTheStaleRoute() {
        val site = SiteDescriptor(SiteId.ASMR100, "音声", primaryKind = MediaKind.AUDIO, defaultHost = "audio.invalid")
        val state = SiteFeedUiState(site = site, isLoading = false, folderSelectionExpired = true)
        val opened = mutableListOf<SiteId>()
        val actions = mutableStateOf<MediaItem?>(null)
        val navigator = object : BrowseNavigator by ScreenshotBrowseNavigator {
            override fun openSiteAccountFolders(siteId: SiteId) { opened += siteId }
        }
        compose.setContent {
            RavenTheme(reduceMotion = true) {
                Column {
                    SiteFeedStream(state, null, navigator, { error("stale retry") }, {}, { _, _ -> }, actions)
                }
            }
        }
        compose.onNodeWithText("重新选择分组").assertIsDisplayed().performClick()
        assertEquals(listOf(site.id), opened)
    }

    @Test
    fun audioAccountOpensFavoritesAndFoldersWithoutPlaybackHistory() {
        val site = SiteDescriptor(SiteId.ASMR100, "音声", primaryKind = MediaKind.AUDIO, defaultHost = "audio.invalid")
        val state = HomeUiState(
            activeSite = site,
            accountSections = listOf(accountSection("favourites", "我的收藏", SiteAccountList.FAVORITES)),
            accountFolder = accountSection(AccountFolders.SECTION, "我的听单", SiteAccountList.PLAYLISTS),
            channelAccess = ChannelAccess(isAuthenticated = true),
        )
        var destination: RavenRoute.SiteFeed? = null
        var account: SiteId? = null
        var folders: SiteId? = null
        val navigator = object : BrowseNavigator by ScreenshotBrowseNavigator {
            override fun openSiteFeed(route: RavenRoute.SiteFeed) { destination = route }
            override fun openSiteAccount(siteId: SiteId) { account = siteId }
            override fun openSiteAccountFolders(siteId: SiteId) { folders = siteId }
        }
        val stage = mutableStateOf(HomeStreamStage.LOADING)
        compose.setContent {
            RavenTheme(reduceMotion = true) {
                HomeChannelStage(stage.value, state, site, navigator, {}, Modifier) { error("Unexpected feed content") }
            }
        }
        compose.onNodeWithText("站点账号").assertIsDisplayed().performClick()
        compose.runOnIdle { stage.value = HomeStreamStage.ERROR }
        compose.onNodeWithText("我的收藏").assertIsDisplayed().performClick()
        compose.runOnIdle { stage.value = HomeStreamStage.EMPTY }
        compose.onNodeWithText("我的听单").assertIsDisplayed().performClick()
        compose.runOnIdle { stage.value = HomeStreamStage.AUTH_GATE }
        compose.onNodeWithTag("home_site_account").assertIsDisplayed()
        assertEquals(site.id, account)
        assertEquals(site.id, folders)
        assertEquals("favourites", destination?.section)
        assertEquals(site.id.value, destination?.siteId)
    }

    @Test
    fun lastOpenedMarkerNeverSurvivesOrRecordsPrivateBrowsing() {
        val video = sampleMediaItem(SiteId.R34V, "episode")
        val publicState = SiteFeedUiState(items = listOf(video), isLoading = false)
        val state = mutableStateOf(publicState)
        val actions = mutableStateOf<MediaItem?>(null)
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                SiteFeedVideoGrid(state.value, null, ScreenshotBrowseNavigator, {}, { _, _ -> }, actions)
            }
        }
        compose.onNodeWithText(video.title, useUnmergedTree = true).performClick()
        compose.onNodeWithText("上次打开", useUnmergedTree = true).assertIsDisplayed()
        listOf(publicState.copy(isIncognito = true), publicState.copy(privateFeedEpoch = 3L)).forEach { privateState ->
            compose.runOnIdle { state.value = privateState }
            compose.onNodeWithText("上次打开", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithText(video.title, useUnmergedTree = true).performClick()
            compose.runOnIdle { state.value = publicState }
            compose.onNodeWithText("上次打开", useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test
    fun loadedMediaChoicesKeepOriginalCardsAndSuspendPagingUntilCleared() {
        val site = SiteDescriptor(SiteId.XXCOSPLAY, "相册", primaryKind = MediaKind.PHOTO, defaultHost = "photo.invalid",
            supportedKinds = setOf(MediaKind.PHOTO, MediaKind.VIDEO))
        val cards = listOf("图片", "视频", "含视频", "").mapIndexed { index, label ->
            val kind = if (label == "视频") MediaKind.VIDEO else MediaKind.PHOTO
            MediaItem(site.id, "album-$index", "item-$index", kind, label, extra = mapOf("badge" to label))
        }
        val state = SiteFeedUiState(site = site, items = cards, hasMore = true, currentPage = 2)
        var shown = state
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) { shown = loadedMediaFilter(state) }
        }
        cards.take(3).forEach { card ->
            compose.onNodeWithText(card.title).performClick()
            compose.runOnIdle { assertEquals(state.copy(items = listOf(card), hasMore = false), shown) }
        }
        compose.onNodeWithText("全部已加载").performClick()
        compose.runOnIdle { assertEquals(state, shown) }
    }

    @Test
    fun categoryChipClearsTheShownDimension() {
        val current = SiteSectionSpec("city_1", "日本", category = "city_1", groupTitle = "地区")
        val state = SiteFeedUiState(refinements = listOf(current), selectedSection = current.id)
        var clicked: String? = null
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                SiteFeedFilters(state, {}, {}, { clicked = it })
            }
        }
        compose.onNodeWithTag("feed_refine_city_1").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(current.id, clicked) }
    }
}
