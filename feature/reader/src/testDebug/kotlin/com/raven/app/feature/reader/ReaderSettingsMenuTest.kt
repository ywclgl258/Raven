package com.raven.app.feature.reader

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.viewModelScope
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.NovelReaderTheme
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.NovelContentBlock
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderMenuLayout
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.model.ReaderTopAction
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.WorkCommentPage
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.WorkFeatures
import com.raven.app.feature.reader.novel.NovelChapterControls
import com.raven.app.feature.reader.novel.NovelContentBlockView
import com.raven.app.feature.reader.novel.NovelReaderDisplay
import com.raven.app.feature.reader.novel.novelSettingsPages
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h780dp-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderSettingsMenuTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()
    private fun label(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun tappingNovelTextReachesTheMenuWhileLongPressOnlySelectsText() {
        var taps = 0
        var selections = 0
        val text = "午后的书店"
        compose.setContent {
            RavenTheme {
                Box(Modifier.clickable { taps++ }) {
                    NovelContentBlockView(
                        block = NovelContentBlock.Paragraph(text),
                        textOverride = null,
                        typography = NovelTypographySettings(),
                        palette = NovelReaderTheme.entries.first().resolvePalette(LocalRavenColors.current),
                        isTtsActive = false,
                        siteId = SiteId.COPYNOVEL,
                        onOpenImage = {},
                        onLongPressParagraph = { selections++ },
                    )
                }
            }
        }
        val paragraph = compose.onNodeWithText(text, substring = true)
        paragraph.performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, taps) }
        paragraph.performTouchInput { longClick() }
        compose.runOnIdle {
            assertEquals(1, selections)
            assertEquals(1, taps)
        }
    }

    @Test
    fun comicMenuNavigatesWithoutOpeningAnotherSheetOrMakingOfflineRequests() {
        val harness = ReaderTestHarness(UnconfinedTestDispatcher(), folder.newFolder())
        val detail = sampleGalleryDetail(SiteId.MANGACOPY)
        val item = detail.item
        val requests = mutableListOf<String>()
        val plugin = object : SitePlugin by FakeGallerySitePlugin(sampleSiteDescriptor(item.siteId, displayName = "拷贝漫画"), detailHandler = { detail }) {
            override suspend fun workFeatures() = WorkFeatures(
                comments = WorkCommentSource { _, _ -> error("Unexpected work request") },
                chapterComments = WorkCommentSource { url, _ -> requests.add(url); WorkCommentPage(emptyList()) },
            )
        }
        val loader = FakeReaderPageLoader(detailLoader = { _, _, _, _ ->
            OfflineGallerySnapshot(detail, emptyList(), emptyList(), "", false)
        })
        val model = ReaderViewModel(
            RavenRoute.Reader(item.siteId.value, item.id, item.url, startPage = 1),
            ReaderViewModelDependencies(
                siteRegistry = SiteRegistry(listOf(plugin)),
                pageLoader = loader,
                exportGateway = harness.exportGateway,
                historyRepository = harness.historyRepository,
                bookmarkRepository = harness.bookmarkRepository,
                preferencesRepository = harness.preferencesRepository,
                shelfRepository = harness.shelfRepository,
                playbackQueueStore = harness.playbackQueueStore,
                dispatchers = harness.dispatchers,
            ),
        )
        try {
            val offline = plugin.readerWork(model.viewModelScope, item.url, harness.dispatchers, offlineOnly = true).value
            assertNull(offline.loadComments)
            assertTrue(!offline.hasReaderComments)
            val actions = readerScreenActions(model)
            compose.setContent {
                RavenTheme {
                    val state = model.uiState.collectAsState().value
                    ReaderBoundControls(state, actions)
                    ReaderScreenSheets(state, actions) {}
                }
            }
            compose.onNodeWithText(label(R.string.reader_thumbnails)).assertDoesNotExist()
            compose.onNodeWithText("亮度/翻页").assertDoesNotExist()
            compose.onNodeWithText("书签").assertDoesNotExist()
            assertTrue(requests.isEmpty())
            compose.onNodeWithText(label(R.string.reader_chapter_comments)).performClick()
            compose.onNodeWithText(label(R.string.reader_chapter_comments_empty)).assertIsDisplayed()
            assertEquals(listOf(item.url), requests)
            compose.onNodeWithText("关闭").performClick()
            compose.onNodeWithText("更多设置").performClick()
            compose.onNodeWithText("作品评论").assertDoesNotExist()
            compose.onNodeWithText(label(R.string.reader_thumbnails)).performClick()
            compose.onNodeWithTag(ReaderTestTags.READER_THUMBNAILS_SHEET).assertIsDisplayed()
            compose.onNodeWithContentDescription("返回阅读设置").performClick()
            compose.onNodeWithText(label(R.string.reader_bookmarks)).performClick()
            compose.onNodeWithText("暂无页码书签").assertIsDisplayed()
            compose.onNodeWithContentDescription("返回阅读设置").performClick()
            compose.onNodeWithText(label(R.string.reader_display)).performScrollTo().performClick()
            compose.onNodeWithText("亮度跟随系统").assertIsDisplayed()
            compose.onNodeWithContentDescription("返回阅读设置").performClick()
            compose.onNodeWithText("自动翻页").performScrollTo().performClick()
            compose.onNodeWithText("翻页间隔").performScrollTo().assertIsDisplayed()
            compose.onNodeWithContentDescription("返回阅读设置").performClick()
            compose.onNodeWithText("白边裁切").assertDoesNotExist()
            compose.onNodeWithText("排版与画面").performScrollTo().performClick()
            compose.onNodeWithText("白边裁切").performScrollTo().assertIsDisplayed()
            compose.onNodeWithContentDescription("返回阅读设置").performClick()
            compose.onNodeWithText("当前页与导出").performScrollTo().performClick()
            compose.onNodeWithText("导出 CBZ 压缩包").performScrollTo().assertIsDisplayed()
        } finally {
            model.viewModelScope.cancel()
        }
    }

    @Test
    fun novelSettingsReturnToCategoriesWithoutDuplicatingComments() {
        val offsets = mutableListOf<Int>()
        val load: LoadWorkComments = { offset ->
            offsets += offset
            WorkCommentPage(emptyList())
        }
        compose.setContent {
            RavenTheme {
                NovelChapterControls(
                    ReaderWork(loadComments = load), null, {}, {}, {}, {}, {},
                    pages = novelSettingsPages(NovelTypographySettings(), NovelReaderDisplay(), {}, {}, {}),
                    settingsVisible = true,
                )
            }
        }
        compose.onNodeWithText("排版").performClick()
        compose.onNodeWithText("正文字号").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回阅读设置").performClick()
        compose.onNodeWithText("主题").performClick()
        compose.onNodeWithText("阅读背景主题").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回阅读设置").performClick()
        assertEquals(emptyList<Int>(), offsets)
        compose.onNodeWithText("作品评论").assertDoesNotExist()
    }

    @Test
    fun novelToolbarLoadsCommentsOnlyOnDemand() {
        val offsets = mutableListOf<Int>()
        val work = ReaderWork(loadComments = { offsets.add(it); WorkCommentPage(emptyList()) })
        compose.setContent { RavenTheme { NovelChapterControls(work, null, {}, {}, {}, {}, {}) } }
        assertTrue(offsets.isEmpty())
        compose.onNodeWithText(label(R.string.reader_comments)).performClick()
        compose.onNodeWithText("作品评论").assertIsDisplayed()
        compose.onNodeWithText("暂无评论").assertIsDisplayed()
        assertEquals(listOf(0), offsets)
    }

    @Test
    fun continuousReadingResetsDiscussionAndPagingWhenTheVisibleChapterChanges() {
        val item = sampleGalleryDetail(SiteId.MANGACOPY)
        val first = item.item.copy(extra = mapOf("chapterUrl" to "first"))
        val second = SerialStripChapter("2", "第二话", "second", item, "", listOf(1))
        val state = mutableStateOf(ReaderUiState(
            first.siteId, first.id, first.url, false,
            detail = item.copy(item = first), appendedChapters = listOf(second),
        ))
        val requests = mutableListOf<Pair<String, Int>>()
        val work = ReaderWork(chapterComments = WorkCommentSource { url, offset ->
            requests += url to offset
            WorkCommentPage(listOf(CommentItem("1", "读者", "$url-$offset")), 20.takeIf { offset == 0 }, 21)
        })
        compose.setContent {
            RavenTheme { ReaderDiscussionSheet(work, state.value.discussionUrl, state.value.displayTitle) {} }
        }
        compose.onNodeWithText("first-0").assertIsDisplayed()
        compose.onNodeWithText("加载更多评论").performClick()
        compose.runOnIdle { state.value = state.value.copy(activeStripChapterId = "2", activeStripChapterTitle = "第二话") }
        compose.onNodeWithText("second-0").assertIsDisplayed()
        compose.onNodeWithText("第二话", substring = true).assertIsDisplayed()
        compose.onNodeWithText("first-0").assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(activeStripChapterId = null, activeStripChapterTitle = null) }
        compose.onNodeWithText("first-0").assertIsDisplayed()
        assertEquals(listOf("first" to 0, "first" to 20, "second" to 0, "first" to 0), requests)
    }

    @Test
    fun novelMenuUsesPluginOrderAndOmitsUnavailableActions() {
        val layout = WorkLayout(reader = listOf(
            ReaderSection.THEME, ReaderSection.COMMENTS, ReaderSection.TYPOGRAPHY, ReaderSection.EXPORT,
        ))
        compose.setContent {
            RavenTheme {
                NovelChapterControls(
                    ReaderWork(layout), null, {}, {}, {}, {}, {},
                    pages = novelSettingsPages(NovelTypographySettings(), NovelReaderDisplay(), {}, {}, {}),
                    settingsVisible = true,
                )
            }
        }
        compose.onNodeWithText("音源").assertDoesNotExist()
        compose.onNodeWithText("作品评论").assertDoesNotExist()
        val theme = compose.onNodeWithText("主题").fetchSemanticsNode().boundsInRoot
        val type = compose.onNodeWithText("排版").fetchSemanticsNode().boundsInRoot
        assertTrue(theme.top < type.top)
        compose.onNodeWithText("主题").performClick()
        compose.onNodeWithText("阅读背景主题").assertIsDisplayed()
    }

    @Test
    fun detailCommentsRetryAtSameOffsetAndMergeOverlappingPages() {
        val offsets = mutableListOf<Int>()
        val first = CommentItem("1", "小林", "初读时没发现这处伏笔。", "2026-11-20")
        val second = CommentItem("2", "雨声", "再看一次才注意到。", "2026-11-21")
        val load: LoadWorkComments = { offset ->
            offsets += offset
            when (offsets.size) {
                1 -> WorkCommentPage(listOf(first), 1)
                2 -> throw IOException("timeout")
                else -> WorkCommentPage(listOf(first, second))
            }
        }
        compose.setContent { RavenTheme { WorkCommentsAction(ReaderWork(loadComments = load)) } }
        compose.onNodeWithText(label(R.string.reader_comments)).performClick()
        compose.onNodeWithText("加载更多评论").performClick()
        compose.onNodeWithText(first.body).assertIsDisplayed()
        compose.onNodeWithText("重试").performClick()
        compose.onNodeWithText(first.body).assertIsDisplayed()
        compose.onNodeWithText(second.body).assertIsDisplayed()
        compose.onNodeWithText("加载更多评论").assertDoesNotExist()
        assertEquals(listOf(0, 1, 1), offsets)
    }

    @Test fun primarySettingsAndSecondaryCommentsShareTheSameActions() {
        val open = mutableStateOf(false)
        val config = ReaderMenuLayout(
            toolbar = listOf(ReaderSection.THEME, ReaderSection.SETTINGS),
            more = listOf(ReaderSection.COMMENTS, ReaderSection.CATALOG, ReaderSection.THEME),
        )
        val work = ReaderWork(WorkLayout(menu = config), loadComments = { WorkCommentPage(emptyList()) })
        compose.setContent {
            RavenTheme {
                NovelChapterControls(
                    work, null, {}, {}, {}, { open.value = true }, {},
                    pages = novelSettingsPages(NovelTypographySettings(), NovelReaderDisplay(), {}, {}, {}),
                    settingsVisible = open.value,
                    onDismiss = { open.value = false },
                )
            }
        }
        compose.onNodeWithText(label(R.string.reader_comments)).assertDoesNotExist()
        compose.onNodeWithText("主题").performClick()
        compose.onNodeWithText("阅读背景主题").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回阅读设置").performClick()
        compose.onNodeWithText(label(R.string.reader_comments)).performClick()
        compose.onNodeWithText("阅读设置").assertDoesNotExist()
        compose.onNodeWithText("作品评论").assertIsDisplayed()
        compose.onNodeWithText("发送").assertDoesNotExist()
    }

    @Test fun topMenuFiltersUnavailableActionsAndKeepsStopControls() {
        compose.setContent {
            Row {
                ReaderTopActions(
                    listOf(ReaderTopAction.FAVORITE, ReaderTopAction.SEARCH, ReaderTopAction.BOOKMARK),
                    ReaderTopAction.BOOKMARK to { Text("书签") },
                    ReaderTopAction.SEARCH to { Text("搜索") },
                    ReaderTopAction.LISTEN to { Text("停止") },
                    ReaderTopAction.DETAIL to { Text("详情") },
                    required = setOf(ReaderTopAction.LISTEN),
                )
            }
        }
        val search = compose.onNodeWithText("搜索").fetchSemanticsNode().boundsInRoot
        val bookmark = compose.onNodeWithText("书签").fetchSemanticsNode().boundsInRoot
        assertTrue(search.right <= bookmark.left)
        compose.onNodeWithText("停止").assertIsDisplayed()
        compose.onNodeWithText("详情").assertDoesNotExist()
    }
}
