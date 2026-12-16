package com.raven.app.feature.reader

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.raven.app.core.designsystem.component.LikeSelection
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.CommentAvatar
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.DiscussionLayout
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReaderMenuLayout
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.sitespi.CommentAction
import com.raven.app.core.sitespi.CommentCommand
import com.raven.app.core.sitespi.CommentInteractions
import com.raven.app.core.sitespi.CommentOptions
import com.raven.app.core.sitespi.CommentTargets
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.WorkReplySource
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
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
                    ChapterDiscussionPreview(entry, work) { selected.value = it }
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

    @Test fun collapsedPreviewIsLazyAndUsesTheDeclaredLimitAndMetadata() {
        val requests = mutableListOf<String>()
        val entry = StripFeedEntry.Discussion(StripFeedEntry.PrimaryPage("first", 29), "chapter", "本话")
        val layout = DiscussionLayout(previewCount = 1, collapsed = true, avatar = CommentAvatar.HIDDEN, showTime = false)
        val work = ReaderWork(
            layout = WorkLayout(discussion = layout),
            chapterComments = WorkCommentSource { url, _ ->
                requests.add(url)
                WorkCommentPage(listOf(CommentItem("a", "甲", "第一条", "昨天", likes = 2), CommentItem("b", "乙", "第二条")))
            },
        )
        val hidden = work.copy(layout = WorkLayout(discussion = layout.copy(previewCount = 0)))
        assertTrue(!hidden.hasChapterPreview && hidden.hasReaderComments)
        compose.setContent { RavenTheme { ChapterDiscussionPreview(entry, work) {} } }
        compose.onNodeWithText("展开").assertIsDisplayed()
        assertTrue(requests.isEmpty())
        compose.onNodeWithText("展开").performClick()
        compose.onNodeWithText("第一条").assertIsDisplayed()
        compose.onNodeWithText("第二条").assertDoesNotExist()
        compose.onNodeWithText("昨天").assertDoesNotExist()
        compose.onNodeWithText("2 赞").assertIsDisplayed()
        compose.onNodeWithText("收起").performClick()
        compose.onNodeWithText("展开").performClick()
        assertEquals(listOf("chapter"), requests)
    }

    @Test fun postingLikingAndReplyingAreConfirmedAndScopedToTheSelectedChapter() {
        val commands = mutableListOf<CommentCommand>()
        val loads = mutableListOf<String>()
        val work = ReaderWork(
            workUrl = "book",
            chapterComments = WorkCommentSource { url, _ ->
                loads.add(url)
                WorkCommentPage(listOf(CommentItem("42", "甲", "正文")))
            },
            interactions = CommentInteractions(chapter = CommentAction.entries.toSet()) { commands += it },
        )
        compose.setContent { RavenTheme { ReaderDiscussionSheet(work, "chapter", "本话") {} } }
        compose.onNodeWithText("点赞").performClick()
        compose.onNodeWithText("已赞").assertIsNotEnabled()
        compose.onNodeWithText("回复").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("回应")
        compose.onNodeWithText("发送").performClick()
        compose.onNodeWithText("已发送").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("新评论")
        compose.onNodeWithText("发送").performClick()
        compose.runOnIdle {
            assertEquals(listOf(
                CommentCommand("chapter", true, CommentAction.LIKE, "42"),
                CommentCommand("chapter", true, CommentAction.REPLY, "42", "回应"),
                CommentCommand("chapter", true, CommentAction.POST, text = "新评论"),
            ), commands)
            assertEquals(List(3) { "chapter" }, loads)
        }
    }

    @Test fun repliesOpenInTheSameSheetAndTargetTheSelectedChild() {
        val sent = mutableListOf<CommentCommand>()
        val targets = CommentTargets("book-id", mapOf("12" to 1))
        val comments = WorkCommentPage(listOf(CommentItem("12", "甲", "原评论")), targets = targets)
        val replies = WorkReplySource { url, parent, offset ->
            check(url == "book" && parent == "12" && offset == 0)
            WorkCommentPage(
                listOf(CommentItem("13", "乙", "第一条回复")),
                targets = CommentTargets("book-id", mapOf("13" to 0)),
            )
        }
        val work = ReaderWork(
            workUrl = "book", loadComments = { comments },
            interactions = CommentInteractions(
                work = setOf(CommentAction.POST, CommentAction.REPLY),
                options = CommentOptions(3, 200), replies = replies,
            ) { sent += it },
        )
        compose.setContent { RavenTheme { ReaderDiscussionSheet(work, "volume", "本卷") {} } }
        compose.onNodeWithText("1 条回复").performClick()
        compose.onNodeWithText("第一条回复").assertIsDisplayed()
        compose.onNodeWithText("回复").performClick()
        compose.onNodeWithText("回复 乙").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("收到")
        compose.onNodeWithText("发送").performClick()
        compose.onNodeWithText("请输入 3–200 个字").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("了")
        compose.onNodeWithText("发送").performClick()
        compose.onNodeWithText("已发送").assertIsDisplayed()
        compose.onNodeWithText("返回评论").performClick()
        compose.onNodeWithText("2 条回复").assertIsDisplayed()
        assertEquals(listOf(CommentCommand("book", false, CommentAction.REPLY, "13", "收到了", "book-id")), sent)
    }

    @Test fun deviceLikesNeverTriggerRemoteLikeOrSend() {
        val comment = CommentItem("9", "读者", "好看")
        val composer = CommentComposer("book", false, CommentInteractions(
            work = setOf(CommentAction.LIKE), options = CommentOptions(localLikes = true),
        ) { error("must not submit") })
        val ids = mutableStateOf(emptySet<String>())
        compose.setContent {
            RavenTheme {
                val local = LikeSelection(ids.value) { ids.value = if (it in ids.value) ids.value - it else ids.value + it }
                CommentRowActions(composer, comment, false, 0, local) { error("no remote like") }
            }
        }
        compose.onNodeWithText("点赞").assertDoesNotExist()
        compose.onNodeWithText("本机喜欢").performClick()
        compose.onNodeWithText("本机已喜欢").performClick()
        compose.onNodeWithText("本机喜欢").assertIsDisplayed()
        assertTrue(ids.value.isEmpty())
    }

    @Test fun pluginCanSwapChapterSidesAndPlaceProgressBelowTheToolbar() {
        val layout = WorkLayout(menu = ReaderMenuLayout(
            toolbar = listOf(ReaderSection.COMMENTS, ReaderSection.CATALOG, ReaderSection.SETTINGS),
            left = ReaderSection.NEXT, right = ReaderSection.PREVIOUS, progressBelow = true,
        ))
        val buttons = ReaderBottomChromeActions(
            onScrubPreview = {}, onScrubCommit = {}, onOpenComments = null,
            chapterComments = false, onToggleSpreadOffset = {}, onToggleModePanel = {}, onOpenSettings = {},
            onPreviousChapter = {}, onNextChapter = {}, onOpenChapters = {}, layout = layout,
        )
        compose.setContent { RavenTheme { ReaderBottomControlBar(state, null, {}, buttons) } }
        val previous = compose.onNodeWithTag("reader_previous_chapter").fetchSemanticsNode().boundsInRoot
        val next = compose.onNodeWithTag("reader_next_chapter").fetchSemanticsNode().boundsInRoot
        val catalog = compose.onNodeWithTag(ReaderTestTags.READER_CHAPTER_PICKER).fetchSemanticsNode().boundsInRoot
        assertTrue(next.right < previous.left && catalog.bottom <= next.top)
        compose.onNodeWithText("评论").assertDoesNotExist()
    }

    @Test fun failedAndCancelledWritesRetainDraftAndNeverReplay() = runTest {
        val attempts = mutableListOf<CommentCommand>()
        val actions = CommentInteractions(work = setOf(CommentAction.POST)) {
            attempts += it
            if (attempts.size == 1) throw IOException("timeout")
            throw CancellationException("left the sheet")
        }
        val composer = CommentComposer("book", false, actions)
        composer.edit("保留草稿")
        composer.submit()
        assertEquals("保留草稿", composer.draft)
        assertTrue(composer.message != null && !composer.sending)
        assertEquals(1, attempts.size)
        assertTrue(runCatching { composer.submit() }.exceptionOrNull() is CancellationException)
        assertEquals("保留草稿", composer.draft)
        assertTrue(!composer.sending)
        assertEquals(2, attempts.size)
    }

    @Test fun toolbarOverflowDoesNotDuplicateOrLoseHostActions() {
        val ids = listOf(
            ReaderSection.THUMBNAILS, ReaderSection.BOOKMARKS, ReaderSection.AUTO_PAGE,
            ReaderSection.DISPLAY, ReaderSection.LAYOUT, ReaderSection.EXPORT,
        )
        val config = ReaderMenuLayout(toolbar = ids, more = listOf(ReaderSection.EXPORT, ReaderSection.DISPLAY))
        fun page(id: ReaderSection) = ReaderSettingsPage(id, id.name, "", RavenIcons.Outlined.Tune)
        val menu = ReaderMenu(WorkLayout(menu = config), ids.map(::page), listOf(page(ReaderSection.SETTINGS)))
        assertEquals(ids.take(4) + ReaderSection.SETTINGS, menu.toolbar.map { it.id })
        assertEquals(ids.drop(4), menu.groups.flatten().map { it.id })
    }
}
