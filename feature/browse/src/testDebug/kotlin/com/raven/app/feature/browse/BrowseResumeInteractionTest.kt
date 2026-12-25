package com.raven.app.feature.browse

import android.app.Application
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.runtime.mutableStateOf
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
import com.raven.app.core.model.WatchProgress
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
    fun listeningShelfNeedsLocalHistoryAndOpensTheWorkWithoutStartingPlayback() {
        val site = SiteDescriptor(SiteId.ASMR100, "音声", primaryKind = MediaKind.AUDIO, defaultHost = "audio.invalid")
        val saved = WatchProgress(site.id, "work", "work-url", "作品名\n夜间 · 01", positionMs = 35000,
            durationMs = 90000, updatedAt = 1, quality = "track:2")
        val state = mutableStateOf(HomeUiState(activeSite = site))
        var destination: String? = null
        val navigator = object : BrowseNavigator by ScreenshotBrowseNavigator {
            override fun openMedia(item: com.raven.app.core.model.MediaItem) {
                destination = "${item.kind}/${item.id}/${item.title}"
            }
        }
        val actions = HomeFeedActions({}, {}, {}, {}, {}, {}, { _, _, _ -> }, {}, {})
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                LazyVerticalStaggeredGrid(columns = StaggeredGridCells.Fixed(2)) {
                    continueListeningShelf(actions, state.value, navigator)
                }
            }
        }
        compose.onNodeWithTag("home_continue_listening_shelf").assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(continueWatching = listOf(saved)) }
        compose.onNodeWithText("继续收听").assertIsDisplayed()
        compose.onNodeWithText(saved.listeningSubtitle(), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("作品名", useUnmergedTree = true).performClick()
        compose.runOnIdle { assertEquals("AUDIO/work/作品名", destination) }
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
