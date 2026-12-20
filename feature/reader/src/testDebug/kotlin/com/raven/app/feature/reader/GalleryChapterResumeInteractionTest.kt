package com.raven.app.feature.reader

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.viewModelScope
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h780dp-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryChapterResumeInteractionTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun primaryOpensAUsablePicker() = selectChapter(cover = false)

    @Test
    @Config(qualifiers = "w1200dp-h800dp-land-night-mdpi")
    fun wideCoverOpensTheSamePicker() = selectChapter(cover = true)

    @Test
    @Config(qualifiers = "zh-rCN-w360dp-h420dp-night-xhdpi")
    fun longCatalogueUsesOriginalPositionsAcrossSortAndDuplicateTitles() {
        val item = sampleGalleryDetail(SiteId.HIPMH, "work", 20, MediaKind.SERIAL_COMIC).item
        val chapters = (1..102).map { item.copy(id = "h$it", title = if (it < 100) "第 $it 话" else "附录") }
        val history = ReadingProgress(item.siteId, "h101", item.url, "附录", kind = item.kind,
            currentPage = 2, totalPages = 20, updatedAt = 5L, seriesId = "work")
        val readState = ChapterPickerReadState(mapOf(history.mediaId to history), nextUnreadChapter = chapters[1])
        val opened = showCatalogue(readState) { chapters }
        compose.onRoot().savePicker("catalogue")
        val open = compose.onNodeWithTag("chapter_jump_open")
        val field = compose.onNodeWithTag("chapter_position")
        val jump = compose.onNodeWithTag("chapter_jump")
        field.assertDoesNotExist()
        open.assertIsDisplayed().performClick()
        field.assertIsFocused()
        compose.onRoot().savePicker("catalogue-empty")
        field.performTextReplacement("42")
        field.assertTextContains("第 42 话")
        compose.onRoot().savePicker("catalogue-input")
        compose.onNodeWithTag("chapter_jump_cancel").performClick()
        compose.onNodeWithTag("chapter_sort_chip").performClick()
        val filter = compose.onNodeWithTag("chapter_filter_read")
        filter.performClick()
        open.performClick()
        field.assertIsFocused()
        jump.assertIsDisplayed().assertIsNotEnabled()
        field.performTextReplacement("0")
        jump.assertIsNotEnabled()
        field.performTextReplacement("103")
        jump.assertIsNotEnabled()
        field.performImeAction()
        compose.onRoot().savePicker("catalogue-error")
        compose.onNodeWithTag("chapter_jump_cancel").performClick()
        filter.assertIsSelected()
        open.performClick()
        field.performTextReplacement("100")
        field.assertTextContains("附录")
        jump.assertIsEnabled().performClick()
        field.assertDoesNotExist()
        compose.onNodeWithTag("chapter_filter_all").performClick()
        open.performClick()
        field.performTextReplacement("101")
        field.performImeAction()
        compose.onNodeWithTag("chapter_last_read").performClick()
        compose.runOnIdle { assertEquals(listOf("h100", "h101", "h101"), opened) }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h420dp-night-xhdpi")
    fun jumpAppearsOnlyForLongCataloguesAndWorksWithoutHistory() {
        val item = sampleGalleryDetail(kind = MediaKind.SERIAL_COMIC).item
        val chapters = (1..25).map { item.copy(id = "c$it", title = "第 $it 话") }
        val visible = mutableStateOf(chapters.take(24))
        val opened = showCatalogue { visible.value }
        val open = compose.onNodeWithTag("chapter_jump_open")
        open.assertDoesNotExist()
        compose.runOnIdle { visible.value = chapters }
        compose.onNodeWithTag("chapter_last_read").assertDoesNotExist()
        open.assertIsDisplayed().performClick()
        val field = compose.onNodeWithTag("chapter_position")
        field.performTextReplacement("25")
        field.assertTextContains("第 25 话")
        compose.onRoot().savePicker("catalogue-narrow")
        field.performImeAction()
        compose.runOnIdle { assertEquals(listOf("c25"), opened) }
    }

    @Test
    fun scopedSlotIdentifiesOneChapterAcrossSortingAndEmptyFilters() {
        val work = sampleGalleryDetail(SiteId.BAOZIMH, "book", 10, MediaKind.SERIAL_COMIC).item.copy(
            extra = mapOf("comicId" to "book", "chapterSlot" to "0_2"),
        )
        val chapters = listOf("other:0_2", "book:0_1", "book:0_2").map { work.copy(id = it, title = it) }
        val target = work.chapterTarget()
        assertEquals(listOf("book:0_2"), chapters.filter(target::matches).map { it.id })
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                GalleryChapterPickerSection(chapters, false, null, target, {}, {}, fillAvailableHeight = true)
            }
        }
        val current = compose.onNodeWithText("book:0_2")
        current.assertIsSelected()
        compose.onNodeWithTag("chapter_sort_chip").performClick()
        current.assertIsSelected()
        compose.onNodeWithTag("chapter_filter_read").performClick()
        compose.onNodeWithText("显示全部章节").assertExists()
        compose.onNodeWithTag("chapter_locate_current").performClick()
        current.assertIsSelected().assertIsDisplayed()
    }

    private fun showCatalogue(
        readState: ChapterPickerReadState = ChapterPickerReadState(),
        chapters: () -> List<MediaItem>,
    ): List<String> {
        val opened = mutableListOf<String>()
        val select: (MediaItem) -> Unit = { opened += it.id }
        compose.setContent {
            RavenTheme {
                val items = chapters()
                GalleryChapterPickerSection(
                    items, false, null, ChapterPickerCurrentTarget(items.first().id, "", emptyList()),
                    onSelect = select, onRefresh = {}, readState = readState,
                    onOpenNextUnread = select.takeIf { readState.nextUnreadChapter != null },
                    modifier = Modifier.background(MaterialTheme.colorScheme.background),
                )
            }
        }
        return opened
    }

    private fun selectChapter(cover: Boolean) {
        val harness = ReaderTestHarness(UnconfinedTestDispatcher(), folder.newFolder())
        val sample = sampleGalleryDetail(SiteId.MANGACOPY, "work", 20, MediaKind.SERIAL_COMIC)
        val item = sample.item.copy(
            title = "山间小路", coverUrl = if (cover) sample.item.coverUrl else "", extra = mapOf("comicId" to "work"),
        )
        val detail = sample.copy(item = item, chaptersUrl = item.url + "#chapters")
        val chapters = (1..3).map { item.copy(id = "work:$it", title = "第 $it 话", url = "${item.url}/$it") }
        runBlocking {
            harness.historyRepository.saveReadingProgress(
                ReadingProgress(item.siteId, item.id, item.url, item.title, kind = item.kind, currentPage = 12,
                    totalPages = 20, updatedAt = harness.nowMs, seriesId = item.id),
            )
        }
        val loader = FakeReaderPageLoader(
            detailLoader = { _, _, _, _ -> OfflineGallerySnapshot(detail, emptyList(), emptyList(), "", false) },
        )
        val model = serialGalleryViewModel(harness, detail, loader, serialChapterFeed { FeedPage(items = chapters) })
        val navigator = RecordingGalleryNavigator()
        try {
            compose.setContent { RavenTheme { GalleryDetailScreen(model, navigator) } }
            val entry = if (cover) compose.onNodeWithContentDescription(item.title)
                else compose.onNodeWithTag(ReaderTestTags.GALLERY_DETAIL_PRIMARY_CTA)
            entry.assertIsDisplayed().performClick()
            val target = compose.onNode(hasAnyAncestor(isDialog()) and hasText(chapters[1].title))
            target.assertIsDisplayed()
            assertTrue(navigator.opens.isEmpty())
            compose.onNode(isDialog()).savePicker(if (cover) "wide" else "narrow")
            target.performClick()
            compose.runOnIdle {
                val open = navigator.opens.single()
                assertEquals(chapters[1].id, open.mediaId)
                assertTrue(open.startPage <= 1)
            }
        } finally {
            model.viewModelScope.cancel()
        }
    }

    private fun SemanticsNodeInteraction.savePicker(name: String) {
        val image = captureToImage().asAndroidBitmap()
        val file = File("build/outputs/serial-resume/$name.png")
        requireNotNull(file.parentFile).mkdirs()
        file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
