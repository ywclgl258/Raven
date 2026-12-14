package com.raven.app.feature.browse

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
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
 * PixiBB（G12）：搜索结果 stage 在 SaveableStateProvider 下的滚动状态保存。
 * 本测试只覆盖 stage 级保存/恢复（同一 holder 内离开再进入）；
 * 真实 NavHost 往返（Search → VideoDetail → popBackStack）由 [SearchNavigationRestoreTest] 证明。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h840dp-mdpi")
class SearchResultsRestorePositionTest {
    private var stageShown by androidx.compose.runtime.mutableStateOf(true)
    @get:Rule val compose = createComposeRule()

    private val site = SiteDescriptor(SiteId.PIXIBB, "PixiBB", primaryKind = MediaKind.PHOTO, defaultHost = "hub.pixibb.com")

    private fun state() = SearchUiState(
        activeSite = site,
        query = "red tree",
        submittedQuery = "red tree",
        hasSearchedSingleSite = true,
        singleSiteItems = (1..40).map {
            MediaItem(site.id, "cosplay.pixibb.com:work-$it", "https://cosplay.pixibb.com/work-$it/", MediaKind.PHOTO, "Work $it")
        },
    )

    @Test
    fun resultScrollPositionSurvivesLeavingAndReturningToTheSearchStage() {
        compose.setContent {

            val stage = rememberSaveableStateHolder()
            RavenTheme(uiSoundEffectsEnabled = false) {
                Column(Modifier.fillMaxSize()) {
                    if (stageShown) {
                        stage.SaveableStateProvider("single_results") {
                            SingleSiteResultsBody(
                                uiState = state(),
                                activePlugin = null,
                                navigator = ScreenshotBrowseNavigator,
                                onRetry = {},
                                onLoadMore = {},
                                onItemLongClick = {},
                            )
                        }
                    }
                }
            }
        }
        compose.onNodeWithTag("browse_gallery_grid").performScrollToIndex(20)
        compose.waitForIdle()
        compose.onNodeWithText("Work 21").assertIsDisplayed()

        // 模拟跳转播放/外部页离开搜索界面，再返回：同一 SaveableStateHolder 下的 stage 离开并重回组合。
        compose.runOnIdle { stageShown = false }
        compose.waitForIdle()
        compose.onNodeWithTag("browse_gallery_grid").assertDoesNotExist()
        compose.runOnIdle { stageShown = true }
        compose.waitForIdle()
        compose.onNodeWithText("Work 21").assertIsDisplayed()
    }
}
