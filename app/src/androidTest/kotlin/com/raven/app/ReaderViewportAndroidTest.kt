package com.raven.app

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.FeatureTutorialIds
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReaderMode
import com.raven.app.core.model.ReaderPreferences
import com.raven.app.core.model.SiteId
import com.raven.app.feature.reader.ReaderTestTags
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class ReaderViewportAndroidTest {
    @get:Rule val compose = createEmptyComposeRule()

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
                selectPage(2)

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
