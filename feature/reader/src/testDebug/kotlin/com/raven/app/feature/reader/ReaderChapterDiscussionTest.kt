package com.raven.app.feature.reader

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.WorkCommentSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "zh-rCN-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderChapterDiscussionTest {
    @get:Rule val compose = createComposeRule()

    private val detail = sampleGalleryDetail(SiteId.MANGACOPY, "first", kind = MediaKind.SERIAL_COMIC)
    private val state = ReaderUiState(
        detail.item.siteId, detail.item.id, detail.item.url, false,
        detail = detail, pageNumbers = (1..29).toList(), totalPages = 29, currentPage = 29,
    )

    @Test fun everyChapterEndsInItsOwnDiscussionWithoutCountingItAsAnImage() {
        val second = SerialStripChapter("second", "第二话", "second-url", detail, "", listOf(1, 2))
        val both = state.copy(appendedChapters = listOf(second), activeStripChapterId = second.mediaId)
        lateinit var entries: List<StripFeedEntry>
        lateinit var hidden: List<StripFeedEntry>
        compose.setContent {
            entries = rememberStripEntries(both, discussions = true)
            hidden = rememberStripEntries(both, discussions = false)
        }
        compose.runOnIdle {
            val discussions = entries.filterIsInstance<StripFeedEntry.Discussion>()
            assertEquals(listOf(detail.item.url, second.url), discussions.map { it.url })
            assertEquals(hidden, entries.filterNot { it is StripFeedEntry.Discussion })
            assertEquals(31, resolveStripIndex(entries, second.mediaId, 1))
            discussions.forEach { discussion ->
                val index = entries.indexOf(discussion)
                assertEquals(entries[index - 1], entries.pageAt(index, discussion.key))
            }
        }
    }

    @Test fun chapterButtonsFlankSliderAndOpenTheRightDiscussionWithoutReloadingItsPreview() {
        val requests = mutableListOf<Pair<String, Int>>()
        val source = WorkCommentSource { url, offset ->
            requests += url to offset
            val rows = (1..8).map { CommentItem(it.toString(), "读者 $it", "第 $it 条评论", "12-14") }
            WorkCommentPage(rows, total = rows.size)
        }
        val work = ReaderWork(chapterComments = source)
        val entry = StripFeedEntry.Discussion(StripFeedEntry.PrimaryPage("first", 29), "first-url", "第一话")
        val selected = mutableStateOf<ReaderSheet.Comments?>(null)
        val actions = mutableListOf<String>()
        val buttons = ReaderBottomChromeActions(
            onScrubPreview = {}, onScrubCommit = {}, onOpenComments = { actions.add("comments") },
            chapterComments = true, onToggleSpreadOffset = {}, onToggleModePanel = {}, onOpenSettings = {},
            onPreviousChapter = { actions.add("prev") }, onNextChapter = { actions.add("next") },
            onOpenChapters = { actions.add("chapters") },
        )
        compose.setContent {
            RavenTheme {
                Column {
                    ChapterDiscussionPreview(entry, source) { selected.value = it }
                    ReaderBottomControlBar(state, null, {}, buttons)
                }
                selected.value?.let { sheet ->
                    ReaderDiscussionSheet(work, requireNotNull(sheet.url), requireNotNull(sheet.title), sheet.preview) {
                        selected.value = null
                    }
                }
            }
        }
        val previous = compose.onNodeWithTag("reader_previous_chapter")
        val next = compose.onNodeWithTag("reader_next_chapter")
        val slider = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).fetchSemanticsNode().boundsInRoot
        val left = previous.fetchSemanticsNode().boundsInRoot
        val right = next.fetchSemanticsNode().boundsInRoot
        assertTrue(left.right <= slider.left && right.left >= slider.right && slider.width > 100)
        assertEquals(left.center.y, slider.center.y, 1f)
        assertEquals(right.center.y, slider.center.y, 1f)
        previous.performClick()
        next.performClick()
        compose.onNodeWithTag(ReaderTestTags.READER_CHAPTER_PICKER).performClick()
        assertEquals(listOf("prev", "next", "chapters"), actions)
        compose.onNodeWithText("读者 6").assertIsDisplayed()
        compose.onNodeWithText("读者 7").assertDoesNotExist()
        compose.onNodeWithText("收起").performClick()
        compose.onNodeWithText("读者 6").assertDoesNotExist()
        compose.onNodeWithText("展开").performClick()
        compose.onNodeWithText("查看更多评论").performClick()
        compose.onNodeWithText("第一话 · 共 8 条评论").assertIsDisplayed()
        assertEquals(listOf("first-url" to 0), requests)
    }
}
