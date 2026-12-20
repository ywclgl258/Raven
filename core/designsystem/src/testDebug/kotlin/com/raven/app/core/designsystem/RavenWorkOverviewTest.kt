package com.raven.app.core.designsystem

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenDetailDescription
import com.raven.app.core.designsystem.component.RavenDetailTag
import com.raven.app.core.designsystem.component.RavenDetailTitle
import com.raven.app.core.designsystem.component.RavenMetadataPill
import com.raven.app.core.designsystem.component.RavenMetadataRow
import com.raven.app.core.designsystem.component.RavenWorkDetailScaffold
import com.raven.app.core.designsystem.component.RavenWorkErrorState
import com.raven.app.core.designsystem.component.RavenWorkLoading
import com.raven.app.core.designsystem.component.RavenWorkOverview
import com.raven.app.core.designsystem.component.ravenWorkSections
import com.raven.app.core.designsystem.component.tagMarker
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.model.WorkSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RavenWorkOverviewTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun loadingTitleRemainsReachableInAShortWindow() {
        val item = MediaItem(SiteId.LINOVELIB, "book", "", MediaKind.NOVEL, "春日旅行手记")
        compose.setContent {
            RavenTheme(reduceMotion = true) {
                RavenWorkDetailScaffold(item, onBack = {}, modifier = Modifier.height(260.dp)) { layout ->
                    RavenWorkLoading(layout, item)
                }
            }
        }
        compose.onNode(hasText(item.title) and hasAnyAncestor(hasScrollAction()))
            .performScrollTo().assertIsDisplayed()
    }

    @Test
    fun failedWorkRetainsItsTitleAndBothRecoveryActions() {
        val item = MediaItem(SiteId.NHENTAI, "book", "", MediaKind.COMIC, "旅行手记")
        var retries = 0
        var challenges = 0
        compose.setContent {
            RavenTheme(reduceMotion = true) {
                RavenWorkErrorState(
                    item = item, title = "需安全验证", message = "验证后可继续浏览",
                    onRetry = { retries++ }, secondaryActionLabel = "打开安全验证",
                    onSecondaryActionClick = { challenges++ },
                )
            }
        }
        compose.onNodeWithText(item.title).assertIsDisplayed()
        compose.onNodeWithTag("raven_error_retry").performScrollTo().performClick()
        compose.onNodeWithText("打开安全验证").performScrollTo().performClick()
        assertEquals(1, retries)
        assertEquals(1, challenges)
    }

    @Test
    fun compactOverviewKeepsCoverAndTitleSideBySide() = checkOverview(320, stacked = false)

    @Test
    fun narrowOverviewStacksCoverAndTitleWithoutPushingReadActionOffscreen() = checkOverview(272, stacked = true)

    private fun checkOverview(width: Int, stacked: Boolean) {
        compose.setContent {
            RavenTheme {
                RavenWorkOverview(
                    title = "作品", description = "", modifier = Modifier.width(width.dp).testTag("overview"),
                    cover = { Box(Modifier.fillMaxSize().testTag("poster")) },
                    metadata = {}, primaryAction = { Text("开始阅读") }, actions = {},
                )
            }
        }
        val poster = compose.onNodeWithTag("poster").fetchSemanticsNode().boundsInRoot
        val overview = compose.onNodeWithTag("overview").fetchSemanticsNode().boundsInRoot
        val title = compose.onNodeWithText("作品").fetchSemanticsNode().boundsInRoot
        val action = compose.onNodeWithText("开始阅读").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(poster.width > 0 && poster.width < overview.width * 0.6f)
        assertTrue(action.top >= maxOf(poster.bottom, title.bottom))
        if (stacked) {
            assertTrue(poster.bottom <= title.top)
        } else {
            assertTrue(poster.right <= title.left && poster.bottom > title.top)
        }
    }

    @Test
    fun detailTagsKeepTheirColorAndActionsWhenTranslated() {
        val colors = RavenExtendedColors()
        val tag = TagRef("adventure", "冒险")
        assertEquals(colors.tagMarker(tag), colors.tagMarker(tag.copy(label = "Adventure")))
        assertTrue(colors.tagMarker(tag.copy(namespace = "character")) != colors.tagMarker(tag.copy(namespace = "category")))
        var clicks = 0
        var holds = 0
        compose.setContent {
            RavenTheme {
                Column {
                    RavenDetailTag(tag, selected = true, onLongClick = { holds++ }) { clicks++ }
                    RavenDetailTag(TagRef("文集"))
                }
            }
        }
        val action = compose.onNodeWithText("冒险").assertIsSelected().assertHeightIsAtLeast(48.dp)
        action.performClick().performTouchInput { longClick() }
        compose.onNodeWithText("文集").assertHasNoClickAction()
        assertEquals(1, clicks)
        assertEquals(1, holds)
    }

    @Test
    fun declaredSectionsReorderVisibleContentAndRetainRequiredControls() {
        val layout = WorkLayout(detail = listOf(WorkSection.DESCRIPTION, WorkSection.TAGS, WorkSection.RELATED))
        compose.setContent {
            RavenTheme {
                LazyColumn {
                    item {
                        RavenWorkOverview(
                            title = "作品", description = "简介正文", layout = layout, cover = {}, hasCover = false,
                            metadata = {}, primaryAction = { Text("开始阅读") }, actions = {}, tags = { Text("作品标签") },
                        )
                    }
                    ravenWorkSections(
                        layout,
                        WorkSection.COMMENTS to { item { Text("评论内容") } },
                        WorkSection.CHAPTERS to { item { Text("选章") } },
                        WorkSection.RELATED to { item { Text("推荐作品") } },
                    )
                }
            }
        }
        fun top(label: String) = compose.onNodeWithText(label).fetchSemanticsNode().boundsInRoot.top
        compose.onNodeWithText("开始阅读").assertIsDisplayed()
        compose.onNodeWithText("评论内容").assertDoesNotExist()
        assertTrue(top("简介正文") < top("作品标签"))
        assertTrue(top("选章") < top("推荐作品"))
    }

    @Test
    fun narrowMetadataFallsBackToTextWithoutDroppingLaterFacts() {
        val labels = listOf("站点", "正在下载 125/500 页", "500 页", "评分 4.9")
        compose.setContent {
            RavenTheme {
                RavenMetadataRow(
                    pills = labels.map { RavenMetadataPill(it) },
                    details = listOf("中文"),
                    modifier = Modifier.width(100.dp),
                )
            }
        }
        compose.onNodeWithText("站点").assertIsDisplayed()
        compose.onNodeWithText("中文 · 正在下载 125/500 页 · 500 页 · 评分 4.9").assertIsDisplayed()
    }

    @Test
    fun longTitleCanExpandWithoutTurningShortDescriptionIntoAButton() {
        val heading = "第一行\n第二行\n第三行\n第四行"
        compose.setContent {
            RavenTheme(reduceMotion = true) {
                Column {
                    RavenDetailTitle(heading)
                    RavenDetailDescription(AnnotatedString("短简介"))
                }
            }
        }
        val title = compose.onNodeWithText(heading).assertHasClickAction()
        val collapsed = title.fetchSemanticsNode().size.height
        title.performClick()
        assertTrue(title.fetchSemanticsNode().size.height > collapsed)
        title.performClick()
        assertEquals(collapsed, title.fetchSemanticsNode().size.height)
        compose.onNodeWithText("短简介").assertHasNoClickAction()
    }
}
