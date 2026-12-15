package com.raven.app.feature.library

import com.raven.app.core.database.repository.followSeries
import com.raven.app.core.database.repository.observeSeriesFollows
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.NetworkMonitor
import com.raven.app.core.network.SystemProxySelector
import com.raven.app.core.sitespi.SeriesSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.ConnectionPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * S1 wiring: the runner must mark one shared [SeriesCatalogStatus] that the workbench rows read,
 * so an incomplete catalogue reaches the card as [SeriesFollowCardState.CATALOG_INCOMPLETE].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesCatalogStatusWiringTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val site = SiteId.MANGACOPY

    private fun chapter(index: Int) = MediaItem(
        siteId = site,
        id = "series:chapter-$index",
        url = "https://mangacopy.example/comic/series/chapter-$index",
        kind = MediaKind.SERIAL_COMIC,
        title = "第 $index 话",
    )

    @Test
    fun `an incomplete catalogue marked by the runner reaches the workbench row`() = runTest {
        var chapters = (1..4).map(::chapter)
        val plugin = FakeLibrarySitePlugin(
            descriptor = SiteDescriptor(
                id = site,
                displayName = "MangaCopy",
                shortName = "MangaCopy",
                primaryKind = MediaKind.SERIAL_COMIC,
                defaultHost = "mangacopy.example",
            ),
            seriesSource = object : SeriesSource {
                override suspend fun loadChapters(seriesId: String): List<MediaItem> = chapters
            },
        )
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder(), plugins = listOf(plugin))
        val repository = harness.subscriptionRepository
        repository.followSeries(
            SeriesFollow(siteId = site, seriesId = "series", title = "Series", url = "https://mangacopy.example/comic/series"),
            (1..4).map(::chapter),
        )

        // One shared status instance is what production DI hands to both collaborators.
        val status = SeriesCatalogStatus()
        val runner = SeriesFollowSyncRunner(
            subscriptionRepository = repository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            clockMs = harness.clock,
            catalogStatus = status,
        )
        val workbench = SeriesFollowWorkbenchViewModel(
            subscriptions = repository,
            preferences = harness.preferencesRepository,
            downloads = harness.downloadGateway,
            network = NetworkMonitor(context = null, SystemProxySelector(), ConnectionPool()),
            dispatchers = harness.dispatchers,
            catalogStatus = status,
        )
        val rows = workbench.observeRows(repository.observeInbox())

        chapters = emptyList()
        assertTrue(runner.syncFollow(repository.observeSeriesFollows().first().single(), forceRefresh = true).incompleteCatalog)

        val incompleteRow = rows.first().single()
        assertTrue(incompleteRow.catalogIncomplete)
        assertEquals(SeriesFollowCardState.CATALOG_INCOMPLETE, incompleteRow.state)

        // A successful check clears the shared flag and the row falls back to a real state.
        chapters = (1..5).map(::chapter)
        runner.syncFollow(repository.observeSeriesFollows().first().single(), forceRefresh = true)

        val recoveredRow = rows.first().single()
        assertEquals(false, recoveredRow.catalogIncomplete)
        assertEquals(SeriesFollowCardState.NEW_CHAPTERS, recoveredRow.state)
        assertEquals(listOf("series:chapter-5"), recoveredRow.unread.map { it.item.id })
        assertTrue(recoveredRow.unread.all { it.sourceKind == InboxSourceKind.SERIES_FOLLOW })
    }
}
