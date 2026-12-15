package com.raven.app.feature.library

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.UpdateInboxItem
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** S1: the follow card must show 接着读 / 有新章 / 本次目录不完整 without borrowing a bookshelf. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w360dp-h800dp-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SeriesFollowWorkbenchStatesTest {

    @get:Rule
    val compose = createComposeRule()

    private val site = SiteId.MANGACOPY

    private fun follow() = SeriesFollow(
        siteId = site,
        seriesId = "series",
        title = "追更作品",
        url = "https://mangacopy.example/comic/series",
        lastCheckedAt = 1_700_000_000_000L,
    )

    private fun unreadItem(id: String = "series:chapter-7") = UpdateInboxItem(
        id = "SERIES_FOLLOW:mangacopy:series:$id",
        sourceKind = InboxSourceKind.SERIES_FOLLOW,
        sourceId = "mangacopy:series",
        sourceLabel = "追更作品",
        item = MediaItem(
            siteId = site,
            id = id,
            url = "https://mangacopy.example/comic/series/chapter-7",
            kind = MediaKind.SERIAL_COMIC,
            title = "第 7 话",
        ),
        discoveredAt = 5L,
    )

    private class RecordingActions {
        val marked = mutableListOf<String>()
        val cached = mutableListOf<String>()
        val actions = SeriesFollowActions(
            cacheUnread = { cached += it.key },
            setAutoDownload = { _, _ -> },
            markRead = { marked += it },
            unfollow = { },
            clearMessage = { },
        )
    }

    private fun show(row: SeriesFollowRow, navigator: RecordingLibraryNavigator, actions: RecordingActions) {
        compose.setContent {
            RavenTheme(reduceTransparency = true, uiSoundEffectsEnabled = false) {
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, 1f),
                    LocalMotionReduced provides true,
                ) {
                    LazyColumn {
                        seriesFollowWorkbench(listOf(row), message = null, navigator = navigator, actions = actions.actions)
                    }
                }
            }
        }
    }

    @Test
    fun `an unread chapter shows 有新章 and 接着读 and opens the reader`() {
        val navigator = RecordingLibraryNavigator()
        val actions = RecordingActions()
        show(SeriesFollowRow(follow(), listOf(unreadItem())), navigator, actions)

        compose.onNodeWithText("有新章").assertIsDisplayed()
        compose.onNodeWithText("接着读").assertIsDisplayed().performClick()

        compose.runOnIdle {
            assertEquals(listOf(unreadItem().id), actions.marked)
            assertEquals(listOf(unreadItem().item.id), navigator.readerOpens.map { it.mediaId })
        }
    }

    @Test
    fun `an incomplete catalogue is stated and still offers the original directory`() {
        val navigator = RecordingLibraryNavigator()
        val actions = RecordingActions()
        show(SeriesFollowRow(follow(), emptyList(), catalogIncomplete = true), navigator, actions)

        compose.onNodeWithText("本次目录不完整").assertIsDisplayed()
        compose.onNodeWithText("接着读").assertDoesNotExist()
        compose.onNodeWithText("有新章").assertDoesNotExist()
        compose.onNodeWithText("查看连载目录").assertIsDisplayed().performClick()

        compose.runOnIdle {
            assertEquals(listOf("series"), navigator.galleryOpens.map { it.mediaId })
        }
    }

    @Test
    fun `a quiet follow shows no new chapters and no resume row`() {
        val navigator = RecordingLibraryNavigator()
        val actions = RecordingActions()
        show(SeriesFollowRow(follow(), emptyList()), navigator, actions)

        compose.onNodeWithText("暂无未读新话").assertIsDisplayed()
        compose.onNodeWithText("有新章").assertDoesNotExist()
        compose.onNodeWithText("本次目录不完整").assertDoesNotExist()
        compose.onNodeWithText("接着读").assertDoesNotExist()
    }
}
