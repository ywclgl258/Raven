package com.raven.app.feature.browse

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PixiBB（G12）混合网格回归：图集卡保留阅读进度、真实类型角标与比例缓存入口，
 * 视频卡保留观看进度；纯图集翻页混入视频时切换到混合网格不崩溃、不丢数据。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w860dp-h1350dp-mdpi")
class SearchMixedKindGridTest {
    @get:Rule val compose = createComposeRule()

    private val site = SiteDescriptor(
        SiteId.PIXIBB, "PixiBB", primaryKind = MediaKind.PHOTO,
        supportedKinds = setOf(MediaKind.PHOTO, MediaKind.VIDEO), defaultHost = "hub.pixibb.com",
    )

    private var state by mutableStateOf(SearchUiState())

    private fun photo(index: Int) = MediaItem(
        site.id, "photo-$index", "https://cosplay.pixibb.com/p$index/", MediaKind.PHOTO, "Album $index",
        pageCount = 12, language = "JP",
    )

    private fun clip(index: Int) = MediaItem(
        site.id, "video-$index", "https://cosplay.pixibb.com/v$index/videos/", MediaKind.VIDEO, "Clip $index",
        durationSeconds = 120, extra = mapOf("badge" to "新"),
    )

    @Test
    fun mixedCardsKeepPerKindProgressAndRealTypeBadges() {
        state = SearchUiState(
            activeSite = site,
            query = "red tree",
            submittedQuery = "red tree",
            hasSearchedSingleSite = true,
            singleSiteItems = listOf(photo(1), clip(2)),
            watchProgressMap = mapOf("pixibb:video-2" to 0.6f),
            readingProgressMap = mapOf("pixibb:photo-1" to 0.4f),
        )
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                SingleSiteResultsBody(state, null, ScreenshotBrowseNavigator, {}, {}, {})
            }
        }
        compose.onNodeWithTag("browse_mixed_grid").assertIsDisplayed()
        // 进度语义挂在卡片海报内的进度条上（未合并树），按祖先卡片定位断言。
        assertCardProgress("raven_gallery_card_photo-1", 0.4f)
        assertCardProgress("raven_video_card_video-2", 0.6f)
        compose.onNodeWithText("JP").assertIsDisplayed()
        compose.onNodeWithText("新").assertIsDisplayed()
    }

    private fun assertCardProgress(cardTag: String, fraction: Float) {
        compose.onNode(
            hasAnyAncestor(hasTestTag(cardTag)) and
                SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(fraction, 0f..1f)),
            useUnmergedTree = true,
        ).assertExists()
    }

    @Test
    fun laterPageThatAddsVideosSwitchesToMixedGridWithoutCrashOrDataLoss() {
        state = SearchUiState(
            activeSite = site,
            query = "red tree",
            submittedQuery = "red tree",
            hasSearchedSingleSite = true,
            singleSiteItems = (1..6).map(::photo),
        )
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                SingleSiteResultsBody(state, null, ScreenshotBrowseNavigator, {}, {}, {})
            }
        }
        compose.onNodeWithTag("browse_gallery_grid").assertIsDisplayed()
        compose.onNodeWithText("Album 1").assertIsDisplayed()

        // 下一页混入视频：hasMixedKinds 由 false 翻为 true，允许一次性回顶，但不得崩溃或丢条目。
        compose.runOnIdle {
            state = state.copy(singleSiteItems = (1..6).map(::photo) + listOf(clip(7)))
        }
        compose.waitForIdle()
        compose.onNodeWithTag("browse_mixed_grid").assertIsDisplayed()
        compose.onNodeWithTag("raven_video_card_video-7").assertIsDisplayed()
        compose.onNodeWithText("Album 1").assertIsDisplayed()
        compose.onNodeWithText("Clip 7").assertIsDisplayed()
    }
}
