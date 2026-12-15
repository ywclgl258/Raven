package com.raven.app.feature.library

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.raven.app.core.designsystem.theme.LocalRavenColors
import java.io.File
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SERIAL_RESUME_CHAPTER_PICK_NOTICE
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.UpdateInboxItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** S1: the follow card shows 接着读 / 有新章 / 本次目录不完整 without borrowing a bookshelf. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class, qualifiers = "w360dp-h780dp-night-mdpi")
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

    private fun chapterMedia(index: Int) = MediaItem(
        siteId = site,
        id = "series:chapter-$index",
        url = "https://mangacopy.example/comic/series/chapter-$index",
        kind = MediaKind.SERIAL_COMIC,
        title = "第 $index 话",
    )

    private fun unreadItem(index: Int) = UpdateInboxItem(
        id = "SERIES_FOLLOW:mangacopy:series:series:chapter-$index",
        sourceKind = InboxSourceKind.SERIES_FOLLOW,
        sourceId = "mangacopy:series",
        sourceLabel = "追更作品",
        item = chapterMedia(index),
        discoveredAt = index.toLong(),
    )

    private fun unfinished(index: Int, page: Int) = ReadingProgress(
        siteId = site,
        mediaId = "series:chapter-$index",
        url = "https://mangacopy.example/comic/series/chapter-$index",
        title = "第 $index 话",
        kind = MediaKind.SERIAL_COMIC,
        currentPage = page,
        totalPages = 40,
        updatedAt = 1_700_000_000_000L,
        completed = false,
    )


    /** The old build saved the page against the bare work id, so no chapter can be proven. */
    private fun unfinishedRoot(page: Int) = ReadingProgress(
        siteId = site,
        mediaId = "series",
        url = "https://mangacopy.example/comic/series",
        title = "追更作品",
        kind = MediaKind.SERIAL_COMIC,
        currentPage = page,
        totalPages = 40,
        updatedAt = 1_700_000_000_000L,
        completed = false,
        seriesId = "series",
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

    private fun show(row: SeriesFollowRow, navigator: LibraryNavigator, actions: SeriesFollowActions) {
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, 1f),
                    LocalMotionReduced provides true,
                ) {
                    Column(Modifier.fillMaxSize().background(LocalRavenColors.current.canvas)) {
                        LazyColumn(Modifier.fillMaxSize()) {
                            seriesFollowWorkbench(listOf(row), message = null, navigator = navigator, actions = actions)
                        }
                    }
                }
            }
        }
    }

    /** Saves the rendered card to build/outputs/series-follow so the actual pixels can be inspected. */
    private fun capture(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        val output = File("build/outputs/series-follow/$name.png")
        requireNotNull(output.parentFile).mkdirs()
        output.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test
    fun `an unfinished third chapter and new chapters offer both resume and next-unread`() {
        val navigator = RecordingLibraryNavigator()
        val actions = RecordingActions()
        val row = SeriesFollowRow(
            follow = follow(),
            unread = listOf(unreadItem(6)),
            unfinished = unfinished(3, 12),
        )
        show(row, navigator, actions.actions)

        compose.onNodeWithText("有新章").assertIsDisplayed()
        compose.onNodeWithText("接着读").assertIsDisplayed()
        compose.onNodeWithText("读到 12 页").assertIsDisplayed()
        compose.waitForIdle()
        capture("new-chapters")

        compose.onNodeWithText("接着读").performClick()
        compose.runOnIdle {
            // Continuing the unfinished chapter never marks the new chapter read.
            assertEquals(emptyList<String>(), actions.marked)
            assertEquals(listOf("series:chapter-3"), navigator.readerOpens.map { it.mediaId })
            assertEquals(12, navigator.readerOpens.single().startPage)
        }
    }

    @Test
    fun `opening the next unread chapter still marks that entry read`() {
        val navigator = RecordingLibraryNavigator()
        val actions = RecordingActions()
        val item = unreadItem(6)
        show(SeriesFollowRow(follow(), listOf(item)), navigator, actions.actions)

        compose.onNodeWithText("打开下一未读新章").assertIsDisplayed().performClick()

        compose.runOnIdle {
            assertEquals(listOf(item.id), actions.marked)
            assertEquals(listOf(item.item.id), navigator.readerOpens.map { it.mediaId })
        }
    }

    @Test
    fun `an incomplete catalogue keeps the unfinished chapter and the original directory`() {
        val navigator = RecordingLibraryNavigator()
        val actions = RecordingActions()
        val row = SeriesFollowRow(follow(), emptyList(), catalogIncomplete = true, unfinished = unfinished(3, 12))
        show(row, navigator, actions.actions)

        compose.onNodeWithText("本次目录不完整").assertIsDisplayed()
        compose.onNodeWithText("接着读").assertIsDisplayed()
        compose.onNodeWithText("有新章").assertDoesNotExist()
        compose.waitForIdle()
        capture("catalog-incomplete")
        compose.onNodeWithText("查看连载目录").assertIsDisplayed().performClick()

        compose.runOnIdle {
            assertEquals(listOf("series"), navigator.galleryOpens.map { it.mediaId })
            assertEquals(emptyList<String>(), actions.marked)
        }
    }

    @Test
    fun `a follow with an unfinished chapter but no new chapters still offers resume`() {
        val navigator = RecordingLibraryNavigator()
        val actions = RecordingActions()
        show(SeriesFollowRow(follow(), emptyList(), unfinished = unfinished(3, 12)), navigator, actions.actions)

        compose.onNodeWithText("暂无未读新话").assertIsDisplayed()
        compose.onNodeWithText("有新章").assertDoesNotExist()
        compose.onNodeWithText("本次目录不完整").assertDoesNotExist()
        compose.onNodeWithText("打开下一未读新章").assertDoesNotExist()
        compose.onNodeWithText("接着读").assertIsDisplayed().performClick()

        compose.runOnIdle {
            assertEquals(listOf("series:chapter-3"), navigator.readerOpens.map { it.mediaId })
            assertEquals(12, navigator.readerOpens.single().startPage)
            assertEquals(emptyList<String>(), actions.marked)
        }
    }

    @Test
    fun `a follow with nothing unfinished and nothing unread shows neither action`() {
        show(SeriesFollowRow(follow(), emptyList()), RecordingLibraryNavigator(), RecordingActions().actions)

        compose.onNodeWithText("暂无未读新话").assertIsDisplayed()
        compose.onNodeWithText("有新章").assertDoesNotExist()
        compose.onNodeWithText("本次目录不完整").assertDoesNotExist()
        compose.onNodeWithText("接着读").assertDoesNotExist()
        compose.onNodeWithText("打开下一未读新章").assertDoesNotExist()
        compose.waitForIdle()
        capture("up-to-date")
    }
    @Test
    fun `an unfinished record that cannot name its chapter offers the directory without a page count`() {
        val navigator = RecordingLibraryNavigator()
        val actions = RecordingActions()
        show(SeriesFollowRow(follow(), emptyList(), unfinished = unfinishedRoot(12)), navigator, actions.actions)

        compose.onNodeWithText("接着读").assertIsDisplayed()
        // 12 is the page of a chapter nobody can identify, so the card must not promise it.
        compose.onNodeWithText("读到 12 页").assertDoesNotExist()
        compose.onNodeWithText(SERIAL_RESUME_CHAPTER_PICK_NOTICE).assertIsDisplayed()
        compose.onNodeWithText("接着读").performClick()

        compose.runOnIdle {
            assertEquals(listOf("series"), navigator.galleryOpens.map { it.mediaId })
            assertTrue(navigator.readerOpens.isEmpty())
            assertEquals(emptyList<String>(), actions.marked)
        }
    }
}
