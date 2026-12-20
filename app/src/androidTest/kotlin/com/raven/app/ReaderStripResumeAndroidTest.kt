package com.raven.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SiteId
import com.raven.app.feature.reader.R as ReaderR
import com.raven.app.feature.reader.ReaderTestTags
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class ReaderStripResumeAndroidTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun selectedShortLastPageIsCurrentBookmarkedAndResumed() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val importer: LocalLibraryImporter = GlobalContext.get().get()
        val history: HistoryRepository = GlobalContext.get().get()
        val bookmarks: BookmarkRepository = GlobalContext.get().get()
        val preferences: PreferencesRepository = GlobalContext.get().get()
        val settings: SettingsDataStore = GlobalContext.get().get()
        val initial = runBlocking { preferences.currentSettings() }
        val tutorials = setOf(FeatureTutorialIds.READER_SERIAL, FeatureTutorialIds.DETAIL_ACTIONS)
        val site = SiteId.LOCAL
        val book = runBlocking { importer.importArchiveStream("Strip last page", threeShortPages().inputStream()) }
        try {
            runBlocking {
                preferences.tutorials.markTutorialsSeen(tutorials)
                settings.tutorials.setSiteSwitchTutorialSeen(true)
                preferences.reader.saveReaderPreferences(ReaderPreferences(siteId = site, mediaId = book.id, mode = ReaderMode.STRIP))
            }
            val item = importer.toMediaItem(book)
            val route = RavenRoute.GalleryDetail(site.value, item.id, item.url, offlineOnly = true)
            val intent = MainActivityIntentContract.createNavigateIntent(context, route)
            ActivityScenario.launch<MainActivity>(intent).use {
                val read = hasTestTag(ReaderTestTags.GALLERY_DETAIL_PRIMARY_CTA)
                awaitDisplayed(read).performClick()
                awaitCurrentPage(1)

                val bottomBar = inReader(ReaderTestTags.READER_BOTTOM_BAR)
                val thirdPage = hasContentDescription("第 3 页")
                val settings = inReader(ReaderTestTags.READER_SETTINGS_SHEET)
                awaitFullLabelButton(context.getString(ReaderR.string.reader_thumbnails), bottomBar).performClick()
                awaitDisplayed(
                    hasClickAction() and hasAnyDescendant(thirdPage) and inReader(ReaderTestTags.READER_THUMBNAILS_SHEET),
                ).performClick()
                awaitDisplayed(thirdPage and inReader(ReaderTestTags.READER_SCREEN))
                awaitCurrentPage(3)
                val expectedPage = InstrumentationRegistry.getInstrumentation().targetContext
                    .getString(ReaderR.string.reader_page_slider_position, 3, 3)
                awaitDisplayed(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress) and bottomBar)
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expectedPage))
                awaitFullLabelButton("更多设置", bottomBar).performClick()
                awaitFullLabelButton(context.getString(ReaderR.string.reader_display), settings).performClick()
                awaitDisplayed(hasText("亮度跟随系统") and settings)
                awaitDisplayed(hasContentDescription("关闭阅读设置")).performClick()

                awaitDisplayed(hasContentDescription("添加书签") and inReader(ReaderTestTags.READER_TOP_BAR)).performClick()
                val bookmark = runBlocking {
                    withTimeout(8_000L) { bookmarks.observePageBookmarks(site, book.id).first { it.isNotEmpty() }.single() }
                }
                assertEquals(3, bookmark.page)
                assertEquals(0, bookmark.scrollOffsetPx)

                val back = hasContentDescription("返回") and inReader(ReaderTestTags.READER_TOP_BAR)
                awaitDisplayed(back).performClick()
                // The animated CTA crossfades two label layers, so allow more than one text node.
                val reread = hasText("重新阅读") and hasAnyAncestor(read)
                compose.waitUntil(10_000) {
                    compose.onAllNodes(reread, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onAllNodes(reread, useUnmergedTree = true).onFirst().assertIsDisplayed()
                val saved = requireNotNull(runBlocking { history.getReadingProgress(site, book.id) })
                assertEquals(3, saved.currentPage)
                assertEquals(0, saved.scrollOffsetPx)
                assertTrue(saved.completed)
                val savedPosition = InstrumentationRegistry.getInstrumentation().targetContext
                    .getString(ReaderR.string.gallery_last_read_position, 3)
                val lastPosition = hasText(savedPosition)
                awaitFullLabelButton(savedPosition, inReader(ReaderTestTags.GALLERY_DETAIL_SCREEN)).performClick()
                awaitDisplayed(thirdPage and inReader(ReaderTestTags.READER_SCREEN))
                awaitCurrentPage(3)
                awaitDisplayed(hasContentDescription("取消书签") and inReader(ReaderTestTags.READER_TOP_BAR))

                awaitDisplayed(back).performClick()
                awaitDisplayed(lastPosition and inReader(ReaderTestTags.GALLERY_DETAIL_SCREEN))
                awaitDisplayed(read).performClick()
                awaitCurrentPage(1)
                awaitDisplayed(back).performClick()
                awaitDisplayed(hasTestTag("gallery_open_position")).performClick()
                awaitDisplayed(hasTestTag("reader_page_jump_input")).performTextReplacement("2")
                awaitDisplayed(hasTestTag("reader_page_jump_confirm")).performClick()
                awaitCurrentPage(2)
            }
        } finally {
            runBlocking {
                if (!initial.seenTutorials.containsAll(tutorials)) {
                    preferences.tutorials.resetAllTutorials()
                    preferences.tutorials.markTutorialsSeen(initial.seenTutorials)
                }
                settings.tutorials.setSiteSwitchTutorialSeen(initial.siteSwitchTutorialSeen)
                preferences.reader.resetBookReaderPreferences(site, book.id)
                bookmarks.deletePageBookmarksForMedia(site, book.id)
                history.removeReadingProgress(site, book.id)
                importer.removeBook(book.id)
            }
        }
    }

    private fun awaitFullLabelButton(label: String, scope: SemanticsMatcher) =
        awaitDisplayed(hasClickAction() and hasAnyDescendant(hasText(label)) and scope).also { button ->
            button.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            val layouts = mutableListOf<TextLayoutResult>()
            awaitDisplayed(hasText(label) and scope).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get ->
                assertTrue(get(layouts))
            }
            val layout = layouts.single()
            // Overflow can be reported for subpixel metrics; the user-visible promise is that no
            // character is dropped (ellipsis) inside the two allowed lines.
            assertEquals(label.length, layout.getLineEnd(layout.lineCount - 1))
        }

    private fun awaitCurrentPage(page: Int) = awaitDisplayed(
        hasText("$page / 3", substring = true) and inReader(ReaderTestTags.READER_TOP_BAR),
    )

    private fun awaitDisplayed(matcher: SemanticsMatcher) = compose.onNode(matcher, useUnmergedTree = true).also {
        compose.waitUntil(10_000L) { it.isDisplayed() }
        it.assertIsDisplayed()
    }

    private fun inReader(tag: String) = hasAnyAncestor(hasTestTag(tag))

    private fun threeShortPages(): ByteArray {
        val bytes = ByteArrayOutputStream()
        val unique = UUID.randomUUID().toString()
        ZipOutputStream(bytes).use { zip ->
            repeat(3) { index ->
                // At 360dp wide, the 540dp last page cannot fill the 800dp viewport.
                val bitmap = Bitmap.createBitmap(96, 144, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(Color.rgb(40 + index * 55, 70, 105))
                    unique.forEachIndexed { x, digit -> bitmap.setPixel(x, 0, Color.rgb(digit.code, 80, 105)) }
                    zip.putNextEntry(ZipEntry("page-${index + 1}.png"))
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, zip))
                    zip.closeEntry()
                } finally {
                    bitmap.recycle()
                }
            }
        }
        return bytes.toByteArray()
    }
}
