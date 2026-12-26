package com.raven.app.feature.player

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.DiscussionLayout
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.WorkCommentSource
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerDiscussionTest {
    @get:Rule val compose = createComposeRule()
    private val preview = CommentItem("1", "A", "预览")
    private val calls = mutableListOf<Int>()
    private val source = WorkCommentSource { _, offset ->
        calls.add(offset)
        if (offset == 0) WorkCommentPage(listOf(preview.copy(body = "首条评论")), 1, 2)
        else WorkCommentPage(listOf(CommentItem("2", "B", "第二条")), total = 2)
    }
    private val state = mutableStateOf(PlayerUiState(
        siteId = SiteId.IWARA, mediaId = "vid123", url = "https://www.iwara.tv/video/vid123",
        comments = listOf(preview, preview.copy(id = "2", body = "另一条预览")),
        local = PlayerLocalUiState(
            workLayout = WorkLayout(discussion = DiscussionLayout(previewCount = 1)),
            commentSource = source,
        ),
    ))

    private fun show() {
        compose.setContent {
            RavenTheme {
                val feed = rememberPlayerDiscussion(state.value)
                LazyColumn { playerDetailComments(feed, {}, null) }
            }
        }
    }

    @Test fun onlyExpandingLoadsPagesAndChangingSiteResetsTheSameMediaId() {
        show()
        compose.onNodeWithText("预览").assertIsDisplayed()
        compose.onNodeWithText("另一条预览").assertDoesNotExist()
        compose.runOnIdle { assertEquals(emptyList<Int>(), calls) }
        compose.onNodeWithText("展开").performClick()
        compose.onNodeWithText("首条评论").assertIsDisplayed()
        compose.onNodeWithText("加载更多评论").performScrollTo().performClick()
        compose.onNodeWithText("第二条").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("加载更多评论").assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(siteId = SiteId.HANIME1) }
        compose.onNodeWithText("展开").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("第二条").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(0, 1), calls) }
    }

    @Test fun offlineVideoOnlyExpandsCachedComments() {
        state.value = state.value.copy(isOffline = true)
        show()
        compose.onNodeWithText("展开").performClick()
        compose.onNodeWithText("另一条预览").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { assertEquals(emptyList<Int>(), calls) }
    }
}
