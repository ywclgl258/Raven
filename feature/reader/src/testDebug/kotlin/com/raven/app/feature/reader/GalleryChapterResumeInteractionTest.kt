package com.raven.app.feature.reader

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.viewModelScope
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.model.FeedPage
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
    fun longCatalogueUsesOriginalPositionsAcrossSortAndDuplicateTitles() {
        val item = sampleGalleryDetail(SiteId.HIPMH, "work", 20, MediaKind.SERIAL_COMIC).item
        val chapters = (1..102).map { item.copy(id = "h$it", title = if (it < 100) "第 $it 章" else "附录") }
        val history = ReadingProgress(item.siteId, "h101", item.url, "附录", kind = item.kind,
            currentPage = 2, totalPages = 20, updatedAt = 5L, seriesId = "work")
        val opened = mutableListOf<String>()
        compose.setContent {
            RavenTheme {
                GalleryChapterPickerSection(
                    chapters, false, null, ChapterPickerCurrentTarget("h1", "", emptyList()),
                    onSelect = { opened += it.id }, onRefresh = {},
                    readState = ChapterPickerReadState(mapOf(history.mediaId to history)),
                )
            }
        }
        compose.onNodeWithTag("chapter_sort_chip").performClick()
        val field = compose.onNodeWithTag("chapter_position")
        for (value in listOf("100", "101")) {
            field.performTextReplacement(value)
            compose.onNodeWithTag("chapter_jump").performClick()
        }
        compose.onNodeWithTag("chapter_last_read").performClick()
        compose.runOnIdle { assertEquals(listOf("h100", "h101", "h101"), opened) }
    }

    private fun selectChapter(cover: Boolean) {
        val harness = ReaderTestHarness(UnconfinedTestDispatcher(), folder.newFolder())
        val sample = sampleGalleryDetail(SiteId.MANGACOPY, "work", 20, MediaKind.SERIAL_COMIC)
        val item = sample.item.copy(title = "山间小路", coverUrl = "", extra = mapOf("comicId" to "work"))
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
            val image = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
            val file = File("build/outputs/serial-resume/${if (cover) "wide" else "narrow"}.png")
            requireNotNull(file.parentFile).mkdirs()
            file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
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
}
