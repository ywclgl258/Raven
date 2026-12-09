package com.raven.app.feature.library

import app.cash.turbine.test
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.LibraryFtsDao
import com.raven.app.core.database.dao.LibrarySearchRow
import com.raven.app.core.database.dao.PrivateLibraryIdentity
import com.raven.app.core.database.domain.LibrarySearchHit
import com.raven.app.core.database.domain.LibrarySearchSource
import com.raven.app.core.database.entity.SmartShelfEntity
import com.raven.app.core.database.repository.LibrarySearchRepository
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class LibrarySearchViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val audioSiteId = SiteId.of("audio-fixture")

    private class FakeLibraryFtsDao(
        private val rows: List<LibrarySearchRow>,
        private val failing: Boolean,
    ) : LibraryFtsDao() {
        override suspend fun loadSmartShelvesByIds(ids: List<String>): List<SmartShelfEntity> = emptyList()

        override suspend fun searchPrefix(
            matchQuery: String,
            maxRowId: Long,
            limit: Int,
            hiddenSites: List<String>,
            revealPrivate: Boolean,
        ): List<LibrarySearchRow> {
            if (failing) throw IllegalStateException("fts offline")
            return rows.take(limit)
        }

        override suspend fun searchInfix(
            fragment: String,
            excluded: List<Long>,
            maxRowId: Long,
            limit: Int,
            hiddenSites: List<String>,
            revealPrivate: Boolean,
        ): List<LibrarySearchRow> = emptyList()
    }

    private class Fixture(
        val harness: LibraryTestHarness,
        val access: PrivateLibraryAccess,
        val viewModel: LibrarySearchViewModel,
        val bookId: String,
    )

    private suspend fun fixture(
        scope: CoroutineScope,
        name: String,
        rows: List<LibrarySearchRow>,
        failing: Boolean = false,
        plugins: List<SitePlugin> = defaultTestPlugins(),
        hidden: List<PrivateLibraryIdentity> = emptyList(),
    ): Fixture {
        val root = tempFolder.newFolder(name)
        val bookId = "a".repeat(64)
        seedLocalBook(root, bookId, "Local Book")
        val harness = LibraryTestHarness(mainRule.dispatcher, root, plugins = plugins)
        harness.localLibraryImporter.refreshBooksSnapshot()
        val access = PrivateLibraryAccess(harness.settingsDataStore, InMemoryPrivateLibraryDao(hidden), scope)
        access.current()
        val viewModel = LibrarySearchViewModel(
            searchRepository = LibrarySearchRepository(FakeLibraryFtsDao(rows, failing), access),
            localLibrary = harness.localLibraryImporter,
            downloads = harness.downloadStateRepository,
            dispatchers = harness.dispatchers,
            privateLibrary = access,
            siteRegistry = harness.siteRegistry,
        )
        return Fixture(harness, access, viewModel, bookId)
    }

    private fun audioPlugin() = FakeLibrarySitePlugin(
        descriptor = SiteDescriptor(
            id = audioSiteId,
            displayName = "Audio Site",
            shortName = "Audio",
            primaryKind = MediaKind.AUDIO,
            defaultHost = "audio.example",
        ),
    )

    private fun row(
        rowId: Long,
        source: String,
        siteId: String,
        mediaId: String,
        kind: String = MediaKind.VIDEO.name,
        title: String = "",
        subtitle: String = "",
    ) = LibrarySearchRow(
        rowId = rowId,
        source = source,
        siteId = siteId,
        targetId = mediaId,
        mediaId = mediaId,
        kind = kind,
        title = title,
        subtitle = subtitle,
        url = "https://example.test/$mediaId",
    )

    @Test
    fun `blank query keeps the search idle`() = runTest {
        val fixture = fixture(backgroundScope, "search_idle", emptyList())

        fixture.viewModel.state.test {
            assertFalse(awaitItem().pending)
            fixture.viewModel.search("   ")
            advanceUntilIdle()
            assertEquals(LibrarySearchState(), fixture.viewModel.state.value)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `hits rewrite watch kinds and blank local titles before publishing`() = runTest {
        val fixture = fixture(
            backgroundScope,
            "search_mapping",
            listOf(
                row(1, "watch_progress", audioSiteId.value, "a1", kind = MediaKind.VIDEO.name, title = "Audio Episode"),
                row(2, "watch_progress", SiteId.R34V.value, "v1", kind = MediaKind.VIDEO.name, title = "Video Episode"),
                row(3, "local_media_metadata", SiteId.LOCAL.value, "a".repeat(64), kind = MediaKind.COMIC.name),
                row(4, "local_media_metadata", SiteId.LOCAL.value, "missing", kind = MediaKind.COMIC.name, subtitle = "副标题"),
                row(5, "local_media_metadata", SiteId.LOCAL.value, "missing2", kind = MediaKind.COMIC.name),
            ),
            plugins = defaultTestPlugins() + audioPlugin(),
        )

        fixture.viewModel.state.test {
            awaitItem()
            fixture.viewModel.search("book")
            advanceUntilIdle()
            val state = expectMostRecentItem()

            assertFalse(state.pending)
            assertFalse(state.failed)
            assertEquals(listOf(MediaKind.AUDIO.name, MediaKind.VIDEO.name), state.indexed.take(2).map { it.kind })
            assertEquals(listOf("Local Book", "副标题", "本地作品"), state.indexed.drop(2).map { it.title })
            assertEquals(listOf("Local Book"), state.imported.map { it.title })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `repository failure flags the error but keeps imported matches`() = runTest {
        val fixture = fixture(backgroundScope, "search_failure", emptyList(), failing = true)

        fixture.viewModel.state.test {
            awaitItem()
            fixture.viewModel.search("book")
            advanceUntilIdle()
            val state = expectMostRecentItem()

            assertTrue(state.failed)
            assertTrue(state.indexed.isEmpty())
            assertEquals(listOf("Local Book"), state.imported.map { it.title })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `openResult routes downloads local books and paged hits`() = runTest {
        val fixture = fixture(backgroundScope, "search_open", emptyList())
        fixture.harness.downloadStateRepository.upsertAll(
            listOf(
                sampleDownload(id = "d-completed", status = DownloadStatus.COMPLETED),
                sampleDownload(id = "d-queued", status = DownloadStatus.QUEUED),
            ),
        )
        val navigator = RecordingLibraryNavigator()
        val viewModel = fixture.viewModel

        viewModel.openResult(navigator, downloadHit("d-completed"))
        assertTrue(navigator.readerOpens.single().offlineOnly)

        viewModel.openResult(navigator, downloadHit("d-queued"))
        assertEquals(listOf(SiteId.NHENTAI), navigator.downloadsOpens)

        viewModel.openResult(navigator, localHit(fixture.bookId))
        assertEquals(SiteId.LOCAL, navigator.readerOpens.last().siteId)

        viewModel.openResult(navigator, localHit("missing"))
        assertEquals(1, navigator.localLibraryOpens)

        viewModel.openResult(
            navigator,
            LibrarySearchHit(
                source = LibrarySearchSource.FAVORITE,
                siteId = SiteId.NHENTAI,
                targetId = "c9",
                mediaId = "c9",
                kind = MediaKind.COMIC.name,
                title = "Paged Comic",
                subtitle = "",
                url = "https://nhentai.net/g/c9/",
                pageNumber = 3,
            ),
        )
        assertEquals(3, navigator.readerOpens.last().startPage)
    }

    @Test
    fun `hidden shelves block their search hits`() = runTest {
        val fixture = fixture(
            backgroundScope,
            "search_hidden",
            emptyList(),
            hidden = listOf(PrivateLibraryIdentity(siteId = null, targetId = "shelf-secret")),
        )
        val navigator = RecordingLibraryNavigator()

        fixture.viewModel.openResult(
            navigator,
            LibrarySearchHit(
                source = LibrarySearchSource.SHELF,
                siteId = null,
                targetId = "shelf-secret",
                mediaId = "",
                kind = MediaKind.COMIC.name,
                title = "Secret",
                subtitle = "",
            ),
        )

        assertTrue(navigator.readerOpens.isEmpty())
        assertTrue(navigator.galleryOpens.isEmpty())
        assertEquals(0, navigator.localLibraryOpens)
        assertTrue(navigator.downloadsOpens.isEmpty())
    }

    @Test
    fun `openImportedResult honours the hidden media policy`() = runTest {
        val fixture = fixture(backgroundScope, "search_imported", emptyList())
        val book = fixture.harness.localLibraryImporter.listBooks().single()
        val item = fixture.harness.localLibraryImporter.toMediaItem(book)
        val allowed = RecordingLibraryNavigator()

        fixture.viewModel.openImportedResult(allowed, item)
        assertEquals(SiteId.LOCAL, allowed.readerOpens.single().siteId)

        val blockedFixture = fixture(
            backgroundScope,
            "search_imported_hidden",
            emptyList(),
            hidden = listOf(PrivateLibraryIdentity(siteId = SiteId.LOCAL.value, targetId = book.id)),
        )
        val blockedBook = blockedFixture.harness.localLibraryImporter.listBooks().single()
        val blocked = RecordingLibraryNavigator()
        blockedFixture.viewModel.openImportedResult(
            blocked,
            blockedFixture.harness.localLibraryImporter.toMediaItem(blockedBook),
        )
        assertTrue(blocked.readerOpens.isEmpty())
    }

    private fun downloadHit(id: String) = LibrarySearchHit(
        source = LibrarySearchSource.DOWNLOAD,
        siteId = SiteId.NHENTAI,
        targetId = id,
        mediaId = id,
        kind = MediaKind.COMIC.name,
        title = "Download $id",
        subtitle = "",
        url = "https://nhentai.net/g/$id/",
    )

    private fun localHit(mediaId: String) = LibrarySearchHit(
        source = LibrarySearchSource.LOCAL_METADATA,
        siteId = SiteId.LOCAL,
        targetId = mediaId,
        mediaId = mediaId,
        kind = MediaKind.COMIC.name,
        title = "Local",
        subtitle = "",
        url = "https://local.test/$mediaId",
    )
}
