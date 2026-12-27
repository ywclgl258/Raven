package com.raven.app

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.model.NovelReadingDirection
import com.raven.app.core.database.model.NovelTypographySettings
import com.raven.app.core.database.repository.DownloadStateRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.NovelPreferencesRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.reader.commitDownload
import com.raven.app.core.media.reader.removeDownload
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SiteId
import com.raven.app.feature.reader.ReaderTestTags
import com.raven.app.feature.reader.novel.NovelChapterCache
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class ReaderViewportAndroidTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun selectedOfflinePreviewsSurviveRotationAndRemovalNeedsConfirmation() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val pages = GlobalContext.get().get<GalleryPageRepository>()
        val downloads = GlobalContext.get().get<DownloadStateRepository>()
        val id = UUID.randomUUID().toString()
        val site = SiteId.NHENTAI
        val item = MediaItem(
            site, id, "https://example.test/$id", MediaKind.COMIC, "长标题图集 · 只有第三十和第三十二页可供离线阅读",
            coverUrl = "android.resource://android/${android.R.drawable.ic_menu_gallery}",
        )
        val selected = setOf(30, 32)
        val detail = GalleryDetail(item, pageCount = 32, pages = (1..32).map { GalleryPage(it, "${item.url}/$it") })
        val layout = pages.downloadLayout()
        val folder = pages.bookFolder(site, id, layout)
        val row = DownloadItem(
            "${site.value}:$id", site, id, item.url, item.title, item.coverUrl, DownloadKind.COMIC,
            DownloadStatus.COMPLETED, selectedPages = selected.toList(), completedUnits = 2, totalUnits = 2,
            localPath = layout.root.absolutePath, updatedAt = System.currentTimeMillis(),
        )
        check(folder.mkdirs()) { "Could not create unique gallery fixture" }
        try {
            writeGalleryFixture(folder, detail, selected)
            runBlocking {
                pages.commitDownload(site, id, layout, selected)
                downloads.upsert(row)
            }
            val route = RavenRoute.GalleryDetail(site.value, id, item.url, offlineOnly = true)
            val intent = MainActivityIntentContract.createNavigateIntent(app, route)
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                await("offline gallery loaded", 15_000L) {
                    compose.onAllNodesWithText("已下载").fetchSemanticsNodes().isNotEmpty()
                }
                verifyPreviews()
                val landscape = app.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                scenario.onActivity {
                    it.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                }
                await("gallery rotated", 8_000L) {
                    val bounds = compose.onNodeWithTag(ReaderTestTags.GALLERY_DETAIL_SCREEN).fetchSemanticsNode().boundsInRoot
                    (app.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) != landscape &&
                        (bounds.width > bounds.height) != landscape
                }
                verifyPreviews()
                compose.onNode(hasScrollToNodeAction()).performScrollToIndex(0)
                compose.onNodeWithText("已下载").performScrollTo().performClick()
                compose.onNodeWithText("删除离线下载").performClick()
                compose.onNodeWithText("取消").performClick()
                assertTrue(folder.isDirectory)
                assertTrue(runBlocking { downloads.getById(row.id) } != null)
                compose.onNodeWithText("删除离线下载").performClick()
                compose.onNodeWithText("确认删除").performClick()
                await("offline gallery closed after removal", 15_000L) {
                    compose.onAllNodesWithTag(ReaderTestTags.GALLERY_DETAIL_SCREEN)
                        .fetchSemanticsNodes(atLeastOneRootRequired = false).isEmpty()
                }
                assertTrue("Gallery directory was not removed", !folder.exists())
                assertNull(runBlocking { downloads.getById(row.id) })
            }
        } finally {
            runBlocking {
                downloads.delete(row.id)
                if (folder.exists()) pages.removeDownload(site, id, layout.root.absolutePath)
            }
        }
    }

    private fun verifyPreviews() {
        val header = hasTestTag(ReaderTestTags.GALLERY_DETAIL_THUMBNAILS)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(header)
        compose.onNodeWithText("已下载 2 / 32 页").performScrollTo().assertIsDisplayed()
        for (page in listOf(30, 32)) {
            val description = "第 $page 页"
            compose.waitUntil(10_000L) {
                compose.onAllNodesWithContentDescription(description, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription(description, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithContentDescription("第 1 页", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun localPagesAndChromeSurviveRotation() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val importer: LocalLibraryImporter = GlobalContext.get().get()
        val history: HistoryRepository = GlobalContext.get().get()
        val preferences: PreferencesRepository = GlobalContext.get().get()
        val settingsStore: SettingsDataStore = GlobalContext.get().get()
        val initial = runBlocking { preferences.currentSettings() }
        val site = SiteId.LOCAL
        val book = runBlocking { importer.importArchiveStream("Viewport pages", threePageArchive().inputStream()) }
        try {
            runBlocking {
                preferences.tutorials.markTutorialSeen(FeatureTutorialIds.READER_SERIAL)
                settingsStore.tutorials.setSiteSwitchTutorialSeen(true)
                preferences.reader.saveReaderPreferences(
                    ReaderPreferences(siteId = site, mediaId = book.id, mode = ReaderMode.LTR),
                )
            }
            val item = importer.toMediaItem(book)
            val route = RavenRoute.Reader(site.value, item.id, item.url, offlineOnly = true)
            val intent = MainActivityIntentContract.createNavigateIntent(app, route)
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                awaitPage(1)
                awaitChrome(visible = true)
                verifyPageJump()

                tapCenter()
                awaitChrome(visible = false)
                tapCenter()
                awaitChrome(visible = true)

                scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
                await("Reader did not rotate to landscape", 8_000L) {
                    app.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                }
                awaitPage(2)
                awaitChrome(visible = true)
                selectPage(3)
            }
        } finally {
            runBlocking {
                if (!initial.hasSeenTutorial(FeatureTutorialIds.READER_SERIAL)) {
                    preferences.tutorials.resetAllTutorials()
                    preferences.tutorials.markTutorialsSeen(initial.seenTutorials)
                }
                settingsStore.tutorials.setSiteSwitchTutorialSeen(initial.siteSwitchTutorialSeen)
                preferences.reader.resetBookReaderPreferences(site, book.id)
                history.removeReadingProgress(site, book.id)
                importer.removeBook(book.id)
            }
        }
    }

    @Test
    fun localNovelJumpsToPrintedPageAndRespectsRightToLeftDirection() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val importer: LocalLibraryImporter = GlobalContext.get().get()
        val history: HistoryRepository = GlobalContext.get().get()
        val preferences: NovelPreferencesRepository = GlobalContext.get().get()
        val cache: NovelChapterCache = GlobalContext.get().get()
        val file = File.createTempFile("novel-pager", ".txt", app.cacheDir)
        val item = try {
            file.bufferedWriter().use { writer ->
                writer.appendLine("第一章 夜行列车")
                repeat(240) { writer.appendLine("窗外的灯光渐渐远去。列车驶过第 ${it + 1} 座小桥，海岸线从薄雾中显现。") }
            }
            runBlocking { importer.importTxt(Uri.fromFile(file), "分页测试 ${UUID.randomUUID()}") }
        } finally {
            file.delete()
        }
        try {
            val typography = NovelTypographySettings(readingDirection = NovelReadingDirection.PAGED_RTL)
            runBlocking { preferences.saveBook(item.siteId, item.id, typography) }
            val route = RavenRoute.NovelReader(
                item.siteId.value, item.id, item.url, "0", importer.novelStore().chapterUrl(item.id, 0), item.title,
            )
            val intent = MainActivityIntentContract.createNavigateIntent(app, route)
            ActivityScenario.launch<MainActivity>(intent).use {
                val viewport = compose.onNodeWithTag("novel_reader_viewport", useUnmergedTree = true)
                awaitNovelPosition("1/")
                viewport.performTouchInput { click() }
                val jump = compose.onNodeWithTag("reader_page_jump_field", useUnmergedTree = true)
                awaitNovelPosition("1 / ")
                jump.performTouchInput { click() }
                compose.onNodeWithTag("reader_page_jump_input").performTextReplacement("3")
                compose.onNodeWithTag("reader_page_jump_confirm").performClick()
                awaitNovelPosition("3 / ")
                viewport.performTouchInput { click() }
                awaitNovelPosition("3/")
                viewport.performTouchInput { click(percentOffset(0.9f, 0.5f)) }
                awaitNovelPosition("2/")
            }
        } finally {
            runBlocking {
                preferences.resetBook(item.siteId, item.id)
                history.removeReadingHistory(item.siteId, item.id)
                cache.clearProgress(item.siteId, item.id)
                cache.clearNovelCache(item.siteId, item.id)
                importer.removeBook(item.id)
            }
        }
    }

    private fun awaitNovelPosition(prefix: String) = compose.waitUntil(15_000) {
        compose.onAllNodesWithText(prefix, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun verifyPageJump() {
        val field = compose.onNodeWithTag("reader_page_jump_field")
        val input = compose.onNodeWithTag("reader_page_jump_input")
        val confirm = compose.onNodeWithTag("reader_page_jump_confirm")
        field.performClick()
        input.performTextReplacement("4")
        confirm.assertIsNotEnabled()
        input.performTextReplacement("3")
        compose.onNodeWithTag("reader_page_jump_cancel").performClick()
        awaitPage(1)
        field.performClick()
        input.performTextReplacement("2")
        confirm.performClick()
        awaitPage(2)
    }

    private fun selectPage(page: Int) {
        val slider = SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress) and
            hasAnyAncestor(hasTestTag(ReaderTestTags.READER_BOTTOM_BAR))
        compose.onNode(slider, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
                check(setProgress((page - 1).toFloat())) { "Reader rejected page $page" }
            }
        awaitPage(page)
    }

    private fun awaitPage(page: Int) = compose.waitUntil(15_000L) {
        compose.onAllNodesWithText("$page / 3", substring = true, useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty()
    }

    private fun awaitChrome(visible: Boolean) = compose.waitUntil(8_000L) {
        listOf(ReaderTestTags.READER_TOP_BAR, ReaderTestTags.READER_BOTTOM_BAR).all { tag ->
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() == visible
        }
    }

    private fun tapCenter() = compose.onNodeWithTag(ReaderTestTags.READER_SCREEN).performTouchInput { click() }

    private fun threePageArchive(): ByteArray {
        val archive = ByteArrayOutputStream()
        val unique = UUID.randomUUID()
        ZipOutputStream(archive).use { zip ->
            repeat(3) { page ->
                val bitmap = Bitmap.createBitmap(96, 128, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(android.graphics.Color.rgb(30 + page * 40, 60, 100))
                    // Encode a per-run marker so content deduplication cannot reuse an existing book.
                    for (index in 0 until 16) {
                        val bits = if (index < 8) unique.mostSignificantBits else unique.leastSignificantBits
                        bitmap.setPixel(index, 0, android.graphics.Color.rgb((bits ushr (8 * (index % 8))).toInt() and 255, 60, page))
                    }
                    zip.putNextEntry(ZipEntry("page-${page + 1}.png"))
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, zip))
                    zip.closeEntry()
                } finally {
                    bitmap.recycle()
                }
            }
        }
        return archive.toByteArray()
    }
}
