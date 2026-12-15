package com.raven.app.feature.library

import app.cash.turbine.test
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.NOVEL_RESUME_DIRECTORY_NOTICE
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ReadingResumeEntriesTest {
    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val site = SiteId.COPYNOVEL
    private val novelUrl = "https://example.test/book/overlord"
    private val chapterUrl = "$novelUrl/chapter/2"
    private val nav = RecordingLibraryNavigator()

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
    private val novelMissingChapter = ReadingProgress(
        siteId = site,
        mediaId = "overlord",
        url = novelUrl,
        title = "不死者之王",
        kind = MediaKind.NOVEL,
        currentPage = 2,
        totalPages = 5,
        updatedAt = 2_000L,
        seriesId = "overlord",
        seriesTitle = "不死者之王",
        seriesUrl = novelUrl,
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
    private val novelLegacyChapter = ReadingProgress(
        siteId = site,
        mediaId = "overlord:ch2",
        url = chapterUrl,
        title = "第二章 中段",
        kind = MediaKind.NOVEL,
        currentPage = 2,
        totalPages = 5,
        updatedAt = 800L,
    )
    private val newerFiller = ReadingProgress(
        siteId = SiteId.NHENTAI,
        mediaId = "filler",
        url = "https://nhentai.net/g/filler/",
        title = "Newer Filler",
        kind = MediaKind.COMIC,
        currentPage = 1,
        totalPages = 5,
        updatedAt = 9_000L,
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

    private fun harness(name: String) = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder(name))

    private val serialWorkId = "zhanhuoxiaoyanxiadehailaer"
    private val serialWorkUrl = "https://www.mangacopy.com/comic/$serialWorkId"
    private val serialChapterUrl = "$serialWorkUrl/chapter/9db4712d-e89f-11f1-b027-fa163e02432f"
    private val serialRoot = ReadingProgress(
        siteId = SiteId.MANGACOPY,
        mediaId = serialWorkId,
        url = serialWorkUrl,
        title = "战火硝烟下的海拉尔",
        kind = MediaKind.SERIAL_COMIC,
        currentPage = 12,
        totalPages = 40,
        updatedAt = 4_000L,
        seriesId = serialWorkId,
        seriesTitle = "战火硝烟下的海拉尔",
        seriesUrl = serialWorkUrl,
    )
    private val serialChapter = serialRoot.copy(
        mediaId = "$serialWorkId:9db4712d-e89f-11f1-b027-fa163e02432f",
        url = serialChapterUrl,
        title = "第 12 话",
        updatedAt = 4_100L,
    )

    private fun assertSerialDirectory() {
        val open = nav.galleryOpens.single()
        assertEquals(SiteId.MANGACOPY, open.siteId)
        assertEquals(serialWorkId, open.mediaId)
        assertEquals(serialWorkUrl, open.url)
        assertTrue(nav.readerOpens.isEmpty())
        assertTrue(nav.novelOpens.isEmpty())
        assertTrue(nav.novelReaderOpens.isEmpty())
    }

    private fun assertSerialChapter() {
        val open = nav.readerOpens.single()
        assertEquals(SiteId.MANGACOPY, open.siteId)
        assertEquals("$serialWorkId:9db4712d-e89f-11f1-b027-fa163e02432f", open.mediaId)
        assertEquals(serialChapterUrl, open.url)
        assertEquals(12, open.startPage)
        assertTrue(nav.galleryOpens.isEmpty())
    }

    private suspend fun TestScope.historyEntry(harness: LibraryTestHarness, progress: ReadingProgress): HistoryEntryUi {
        harness.historyRepository.saveReadingProgress(progress)
        val vm = HistoryViewModel(harness.historyRepository, harness.shelfRepository, harness.siteRegistry, harness.dispatchers)
        var entry: HistoryEntryUi? = null
        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            entry = expectMostRecentItem().entries.single()
            cancelAndIgnoreRemainingEvents()
        }
        return requireNotNull(entry)
    }

    private suspend fun TestScope.profileState(
        harness: LibraryTestHarness,
        progress: ReadingProgress,
        withNewerFiller: Boolean = false,
    ): ProfileUiState {
        if (withNewerFiller) harness.historyRepository.saveReadingProgress(newerFiller)
        harness.historyRepository.saveReadingProgress(progress)
        val vm = ProfileViewModel(
            historyRepository = harness.historyRepository,
            shelfRepository = harness.shelfRepository,
            subscriptionRepository = harness.subscriptionRepository,
            favoriteRepository = harness.favoriteRepository,
            bookmarkRepository = harness.bookmarkRepository,
            localLibraryImporter = harness.localLibraryImporter,
            preferencesRepository = harness.preferencesRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
        )
        var state: ProfileUiState? = null
        vm.uiState.test {
            awaitItem()
            advanceUntilIdle()
            state = expectMostRecentItem()
            cancelAndIgnoreRemainingEvents()
        }
        return requireNotNull(state)
    }

    private fun assertNovelReader() {
        assertEquals(
            RavenRoute.NovelReader(site.value, "overlord", novelUrl, "ch2", chapterUrl, "不死者之王", ""),
            nav.novelReaderOpens.single(),
        )
        assertTrue(nav.readerOpens.isEmpty())
        assertTrue(nav.novelOpens.isEmpty())
    }

    private fun assertDirectoryFallback() {
        val open = nav.novelOpens.single()
        assertEquals(site, open.siteId)
        assertEquals("overlord", open.mediaId)
        assertEquals(novelUrl, open.url)
        assertEquals(NOVEL_RESUME_DIRECTORY_NOTICE, open.notice)
        assertTrue(nav.readerOpens.isEmpty())
        assertTrue(nav.novelReaderOpens.isEmpty())
    }

    private fun assertLegacyChapterFallback() {
        val open = nav.novelOpens.single()
        assertEquals(site, open.siteId)
        assertEquals("overlord", open.mediaId)
        assertEquals(chapterUrl, open.url)
        assertEquals(NOVEL_RESUME_DIRECTORY_NOTICE, open.notice)
        assertTrue(nav.readerOpens.isEmpty())
        assertTrue(nav.novelReaderOpens.isEmpty())
    }

    private fun assertComic() {
        val open = nav.readerOpens.single()
        assertEquals(SiteId.NHENTAI, open.siteId)
        assertEquals("g1", open.mediaId)
        assertEquals("https://nhentai.net/g/1/", open.url)
        assertEquals(7, open.startPage)
        assertTrue(nav.novelOpens.isEmpty())
        assertTrue(nav.novelReaderOpens.isEmpty())
    }

    @Test
    fun `history row routes second chapter mid progress to novel reader`() = runTest {
        val entry = historyEntry(harness("hist-mid"), novelMid)
        nav.openHistoryEntry(entry)
        assertNovelReader()
    }

    @Test
    fun `history row returns missing chapter record to directory with notice`() = runTest {
        val entry = historyEntry(harness("hist-missing"), novelMissingChapter)
        nav.openHistoryEntry(entry)
        assertDirectoryFallback()
    }

    @Test
    fun `history row returns legacy record to directory with notice`() = runTest {
        val entry = historyEntry(harness("hist-legacy"), novelLegacy)
        nav.openHistoryEntry(entry)
        assertDirectoryFallback()
    }

    @Test
    fun `history row legacy chapter id falls back to the work directory with notice`() = runTest {
        val entry = historyEntry(harness("hist-legacy-chapter"), novelLegacyChapter)
        nav.openHistoryEntry(entry)
        assertLegacyChapterFallback()
    }

    @Test
    fun `history row keeps ordinary comic on image reader`() = runTest {
        val entry = historyEntry(harness("hist-comic"), comic)
        nav.openHistoryEntry(entry)
        assertComic()
    }

    @Test
    fun `profile hero routes second chapter mid progress to novel reader`() = runTest {
        val state = profileState(harness("hero-mid"), novelMid)
        nav.continueProfileHero(requireNotNull(state.heroItem))
        assertNovelReader()
    }

    @Test
    fun `profile hero returns missing chapter record to directory with notice`() = runTest {
        val state = profileState(harness("hero-missing"), novelMissingChapter)
        nav.continueProfileHero(requireNotNull(state.heroItem))
        assertDirectoryFallback()
    }

    @Test
    fun `profile hero returns legacy record to directory with notice`() = runTest {
        val state = profileState(harness("hero-legacy"), novelLegacy)
        nav.continueProfileHero(requireNotNull(state.heroItem))
        assertDirectoryFallback()
    }

    @Test
    fun `profile hero legacy chapter id falls back to the work directory with notice`() = runTest {
        val state = profileState(harness("hero-legacy-chapter"), novelLegacyChapter)
        nav.continueProfileHero(requireNotNull(state.heroItem))
        assertLegacyChapterFallback()
    }

    @Test
    fun `profile hero keeps ordinary comic on image reader`() = runTest {
        val state = profileState(harness("hero-comic"), comic)
        nav.continueProfileHero(requireNotNull(state.heroItem))
        assertComic()
    }

    @Test
    fun `profile activity shelf routes second chapter mid progress to novel reader`() = runTest {
        val state = profileState(harness("shelf-mid"), novelMid, withNewerFiller = true)
        nav.openProfileContinue(state.shelfContinueItems.single())
        assertNovelReader()
    }

    @Test
    fun `profile activity shelf returns missing chapter record to directory with notice`() = runTest {
        val state = profileState(harness("shelf-missing"), novelMissingChapter, withNewerFiller = true)
        nav.openProfileContinue(state.shelfContinueItems.single())
        assertDirectoryFallback()
    }

    @Test
    fun `profile activity shelf returns legacy record to directory with notice`() = runTest {
        val state = profileState(harness("shelf-legacy"), novelLegacy, withNewerFiller = true)
        nav.openProfileContinue(state.shelfContinueItems.single())
        assertDirectoryFallback()
    }

    @Test
    fun `profile activity shelf legacy chapter id falls back to the work directory with notice`() = runTest {
        val state = profileState(harness("shelf-legacy-chapter"), novelLegacyChapter, withNewerFiller = true)
        nav.openProfileContinue(state.shelfContinueItems.single())
        assertLegacyChapterFallback()
    }

    @Test
    fun `profile activity shelf keeps ordinary comic on image reader`() = runTest {
        val state = profileState(harness("shelf-comic"), comic, withNewerFiller = true)
        nav.openProfileContinue(state.shelfContinueItems.single())
        assertComic()
    }
    @Test
    fun `history row serial root record opens the work directory instead of a chapter page`() = runTest {
        val entry = historyEntry(harness("hist-serial-root"), serialRoot)
        nav.openHistoryEntry(entry)
        assertSerialDirectory()
    }

    @Test
    fun `history row serial chapter record keeps resuming its own chapter page`() = runTest {
        val entry = historyEntry(harness("hist-serial-chapter"), serialChapter)
        nav.openHistoryEntry(entry)
        assertSerialChapter()
    }

    @Test
    fun `profile hero serial root record opens the work directory instead of a chapter page`() = runTest {
        val state = profileState(harness("hero-serial-root"), serialRoot)
        nav.continueProfileHero(requireNotNull(state.heroItem))
        assertSerialDirectory()
    }

    @Test
    fun `profile hero serial chapter record keeps resuming its own chapter page`() = runTest {
        val state = profileState(harness("hero-serial-chapter"), serialChapter)
        nav.continueProfileHero(requireNotNull(state.heroItem))
        assertSerialChapter()
    }

    @Test
    fun `profile activity shelf serial root record opens the work directory instead of a chapter page`() = runTest {
        val state = profileState(harness("shelf-serial-root"), serialRoot, withNewerFiller = true)
        nav.openProfileContinue(state.shelfContinueItems.single())
        assertSerialDirectory()
    }

    @Test
    fun `profile activity shelf serial chapter record keeps resuming its own chapter page`() = runTest {
        val state = profileState(harness("shelf-serial-chapter"), serialChapter, withNewerFiller = true)
        nav.openProfileContinue(state.shelfContinueItems.single())
        assertSerialChapter()
    }
}
