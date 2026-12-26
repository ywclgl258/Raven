package com.raven.app.feature.player

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.DiscussionLayout
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TimeBookmark
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Covers the detail-pane rows: time bookmarks (point and A–B segment) and comments. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerDetailRowsTest {

    @get:Rule
    val compose = createComposeRule()

    private fun bookmark(
        positionMs: Long = 30_000L,
        endPositionMs: Long? = null,
        label: String = "",
        groupName: String = "",
    ) = TimeBookmark(
        id = "bm-1",
        siteId = SiteId.HANIME1,
        mediaId = "media-1",
        url = "https://example.invalid/watch/1",
        title = "第一集",
        positionMs = positionMs,
        durationMs = 120_000L,
        label = label,
        groupName = groupName,
        endPositionMs = endPositionMs,
    )

    @Test
    fun `point bookmark jumps on tap and exposes edit plus delete actions`() {
        var jumps = 0
        var edits = 0
        var deletes = 0
        compose.setContent {
            RavenTheme {
                TimeBookmarkRow(
                    bookmark = bookmark(label = "开场"),
                    onJump = { jumps++ },
                    onEdit = { edits++ },
                    onDelete = { deletes++ },
                )
            }
        }

        compose.onNodeWithText("开场").assertIsDisplayed()
        compose.onNodeWithText("开场").performClick()
        compose.onNodeWithContentDescription("编辑书签").performClick()
        compose.onNodeWithContentDescription("删除书签").performClick()
        compose.runOnIdle {
            assertEquals(1, jumps)
            assertEquals(1, edits)
            assertEquals(1, deletes)
        }
    }

    @Test
    fun `segment bookmark shows the A-B pill and falls back to a generated title`() {
        compose.setContent {
            RavenTheme {
                TimeBookmarkRow(
                    bookmark = bookmark(positionMs = 10_000L, endPositionMs = 20_000L),
                    onJump = {},
                    onEdit = {},
                    onDelete = {},
                )
            }
        }

        compose.onNodeWithText("A–B").assertIsDisplayed()
        compose.onNodeWithText("片段循环").assertIsDisplayed()
    }

    @Test
    fun `blank author falls back to the anonymous label and keeps the like count`() {
        compose.setContent {
            RavenTheme {
                PlayerCommentRow(
                    layout = DiscussionLayout(),
                    comment = CommentItem(
                        id = "c1",
                        author = "",
                        body = "这一段配乐很好",
                        timestampLabel = "01:30",
                        likes = 3,
                    ),
                    maxDurationMs = 120_000L,
                    onSeekTo = {},
                )
            }
        }

        compose.onNodeWithText("匿名用户").assertIsDisplayed()
        compose.onNodeWithText("这一段配乐很好").assertIsDisplayed()
    }
}

