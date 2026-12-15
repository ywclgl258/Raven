package com.raven.app.feature.browse

import android.app.Application
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NOVEL_RESUME_DIRECTORY_NOTICE
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w800dp-h1600dp")
class GalleryReadingShelvesResumeTest {
    @get:Rule
    val compose = createComposeRule()

    private val navigator = RecordingBrowseNavigator()
    private val site = SiteId.COPYNOVEL
    private val novelUrl = "https://example.test/book/overlord"
    private val chapterUrl = "$novelUrl/chapter/2"

    private val actions = HomeFeedActions(
        onOpenSiteSwitcher = {},
        onRefresh = {},
        onLoadNextPage = {},
        onDismissTutorial = {},
        onDismissRestoredPosition = {},
        onItemLongClick = {},
        onSaveBrowsePosition = { _, _, _ -> },
        onSelectLanguage = {},
        onToggleWatchLater = {},
    )

    private val novelMid = ReadingProgress(
        siteId = site,
        mediaId = "overlord:ch2",
        url = chapterUrl,
        title = "第二章 中段",
        kind = MediaKind.NOVEL,
        currentPage = 2,
        totalPages = 5,
        updatedAt = 3_000L,
        seriesId = "overlord",
        seriesTitle = "不死者之王",
        seriesUrl = novelUrl,
    )
    private val novelMissingChapter = novelMid.copy(
        mediaId = "overlord",
        url = novelUrl,
        updatedAt = 2_000L,
    )
    private val novelLegacy = ReadingProgress(
        siteId = site,
        mediaId = "overlord",
        url = novelUrl,
        title = "不死者之王",
        kind = MediaKind.NOVEL,
        currentPage = 2,
        totalPages = 5,
        updatedAt = 1_000L,
    )
    private val serialRoot = ReadingProgress(
        siteId = SiteId.MANGACOPY,
        mediaId = "parent-comic",
        url = "https://mangacopy.example/comic/parent",
        title = "Parent Comic",
        kind = MediaKind.SERIAL_COMIC,
        currentPage = 12,
        totalPages = 40,
        updatedAt = 4_000L,
        seriesId = "parent-comic",
        seriesTitle = "Parent Comic",
        seriesUrl = "https://mangacopy.example/comic/parent",
    )
    private val serialChapter = serialRoot.copy(
        mediaId = "parent-comic:uuid-a",
        url = "https://mangacopy.example/comic/parent/chapter/uuid-a",
        updatedAt = 5_000L,
    )
    private val comic = ReadingProgress(
        siteId = SiteId.NHENTAI,
        mediaId = "g1",
        url = "https://nhentai.net/g/1/",
        title = "Ordinary Comic",
        kind = MediaKind.COMIC,
        currentPage = 7,
        totalPages = 20,
        updatedAt = 500L,
    )

    private fun render(progress: ReadingProgress, multi: Boolean) {
        val state = if (multi) {
            HomeUiState(
                isLoading = false,
                continueReading = listOf(progress, comic.copy(mediaId = "filler")),
                resumeReading = progress,
            )
        } else {
            HomeUiState(
                isLoading = false,
                continueReading = listOf(progress),
                resumeReading = progress,
            )
        }
        compose.setContent {
            RavenTheme {
                LazyVerticalStaggeredGrid(columns = StaggeredGridCells.Fixed(2), modifier = Modifier) {
                    resumeReadingCard(state, navigator)
                    continueReadingShelf(actions, state, navigator)
                }
            }
        }
        compose.waitForIdle()
    }

    private fun clickResumeCard() {
        compose.onNodeWithTag("home_resume_reading_card").performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun clickShelfCard(progress: ReadingProgress) {
        compose.onNodeWithTag("raven_gallery_card_${progress.mediaId}").performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun assertNovelMid() {
        assertEquals(
            RavenRoute.NovelReader(
                site.value, "overlord", novelUrl, "ch2", chapterUrl, "不死者之王", "",
            ),
            navigator.novelReaderOpens.single(),
        )
        assertTrue(navigator.readerOpens.isEmpty())
    }

    private fun assertDirectoryFallback() {
        val open = navigator.novelOpens.single()
        assertEquals(site, open.siteId)
        assertEquals("overlord", open.mediaId)
        assertEquals(novelUrl, open.url)
        assertEquals(NOVEL_RESUME_DIRECTORY_NOTICE, open.notice)
        assertTrue(navigator.readerOpens.isEmpty())
        assertTrue(navigator.novelReaderOpens.isEmpty())
    }

    private fun assertComic() {
        assertEquals(
            RecordingBrowseNavigator.ReaderOpen(SiteId.NHENTAI, "g1", "https://nhentai.net/g/1/", 7),
            navigator.readerOpens.single(),
        )
        assertTrue(navigator.novelReaderOpens.isEmpty())
        assertTrue(navigator.novelOpens.isEmpty())
    }

    @Test
    fun `single resume card routes second chapter mid progress to novel reader`() {
        render(novelMid, multi = false)
        clickResumeCard()
        assertNovelMid()
    }

    @Test
    fun `single resume card returns missing chapter record to directory with notice`() {
        render(novelMissingChapter, multi = false)
        clickResumeCard()
        assertDirectoryFallback()
    }

    @Test
    fun `single resume card returns legacy record to directory with notice`() {
        render(novelLegacy, multi = false)
        clickResumeCard()
        assertDirectoryFallback()
    }

    @Test
    fun `single resume card keeps ordinary comic on image reader`() {
        render(comic, multi = false)
        clickResumeCard()
        assertComic()
    }

    @Test
    fun `continue reading shelf routes second chapter mid progress to novel reader`() {
        render(novelMid, multi = true)
        clickShelfCard(novelMid)
        assertNovelMid()
    }

    @Test
    fun `continue reading shelf returns missing chapter record to directory with notice`() {
        render(novelMissingChapter, multi = true)
        clickShelfCard(novelMissingChapter)
        assertDirectoryFallback()
    }

    @Test
    fun `continue reading shelf returns legacy record to directory with notice`() {
        render(novelLegacy, multi = true)
        clickShelfCard(novelLegacy)
        assertDirectoryFallback()
    }

    private fun assertSerialDirectory() {
        val open = navigator.galleryOpens.single()
        assertEquals(SiteId.MANGACOPY, open.siteId)
        assertEquals("parent-comic", open.mediaId)
        assertTrue(navigator.readerOpens.isEmpty())
    }

    private fun assertSerialChapter() {
        val open = navigator.readerOpens.single()
        assertEquals(SiteId.MANGACOPY, open.siteId)
        assertEquals("parent-comic:uuid-a", open.mediaId)
        assertEquals(12, open.startPage)
        assertTrue(navigator.galleryOpens.isEmpty())
    }

    @Test
    fun `single resume card sends a serial root page to the work directory`() {
        render(serialRoot, multi = false)
        clickResumeCard()
        assertSerialDirectory()
    }

    @Test
    fun `continue reading shelf sends a serial root page to the work directory`() {
        render(serialRoot, multi = true)
        clickShelfCard(serialRoot)
        assertSerialDirectory()
    }

    @Test
    fun `single resume card keeps a proven serial chapter on the reader`() {
        render(serialChapter, multi = false)
        clickResumeCard()
        assertSerialChapter()
    }

    @Test
    fun `continue reading shelf keeps a proven serial chapter on the reader`() {
        render(serialChapter, multi = true)
        clickShelfCard(serialChapter)
        assertSerialChapter()
    }

    @Test
    fun `continue reading shelf keeps ordinary comic on image reader`() {
        render(comic, multi = true)
        clickShelfCard(comic)
        assertComic()
    }
}
