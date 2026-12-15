package com.raven.app.feature.library

import com.raven.app.core.database.repository.followSeries
import com.raven.app.core.database.repository.observeSeriesFollows
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.NetworkMonitor
import com.raven.app.core.network.SystemProxySelector
import com.raven.app.core.sitespi.SeriesSource
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestDispatcher
import okhttp3.ConnectionPool

/**
 * One shared fixture for S1 follow tests: a real runner and workbench over an in-memory
 * repository, with a mutable catalogue the series source yields on every check.
 */
internal class SeriesFollowTestHarness(
    dispatcher: TestDispatcher,
    folder: File,
    val site: SiteId = SiteId.MANGACOPY,
    val seriesId: String = "series",
) {
    var chapters: List<MediaItem> = emptyList()

    /**
     * Per-check script: check N runs step N and the last step repeats afterwards, so one test can
     * hold the first request open while a later generation answers. Empty means [chapters].
     */
    var script: List<suspend () -> List<MediaItem>> = emptyList()
    private var checks = 0

    private suspend fun catalogue(): List<MediaItem> {
        val step = script.getOrNull(checks) ?: script.lastOrNull()
        checks += 1
        return step?.invoke() ?: chapters
    }
    val harness = LibraryTestHarness(
        dispatcher,
        folder,
        plugins = listOf(
            FakeLibrarySitePlugin(
                descriptor = SiteDescriptor(
                    id = site,
                    displayName = "MangaCopy",
                    shortName = "MangaCopy",
                    primaryKind = MediaKind.SERIAL_COMIC,
                    defaultHost = "mangacopy.example",
                ),
                seriesSource = object : SeriesSource {
                    override suspend fun loadChapters(seriesId: String): List<MediaItem> = catalogue()
                },
            ),
        ),
    )
    val repository get() = harness.subscriptionRepository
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
        history = harness.historyRepository,
        catalogStatus = status,
    )
    val rows = workbench.observeRows(repository.observeInbox())

    fun chapter(index: Int, title: String = "第 $index 话", at: SiteId = site, series: String = seriesId) = MediaItem(
        siteId = at,
        id = "$series:chapter-$index",
        url = "https://${at.value}.example/comic/$series/chapter-$index",
        kind = MediaKind.SERIAL_COMIC,
        title = title,
    )

    suspend fun follow(vararg known: Int) = repository.followSeries(
        SeriesFollow(siteId = site, seriesId = seriesId, title = "Series", url = "https://mangacopy.example/comic/$seriesId"),
        known.map { chapter(it) },
    )

    suspend fun current() = repository.observeSeriesFollows().first().single()
    suspend fun unread() = repository.observeUnreadInbox().first().filter { it.sourceKind == InboxSourceKind.SERIES_FOLLOW }
    suspend fun sync() = runner.syncFollow(current(), forceRefresh = true)

    suspend fun saveProgress(
        chapterIndex: Int,
        page: Int,
        completed: Boolean = false,
        at: SiteId = site,
        series: String = seriesId,
        updatedAt: Long = harness.nowMs,
    ) = harness.historyRepository.saveReadingProgress(
        ReadingProgress(
            siteId = at,
            mediaId = "$series:chapter-$chapterIndex",
            url = "https://${at.value}.example/comic/$series/chapter-$chapterIndex",
            title = "第 $chapterIndex 话",
            kind = MediaKind.SERIAL_COMIC,
            currentPage = if (completed) 40 else page,
            totalPages = 40,
            updatedAt = updatedAt,
            completed = completed,
        ),
    )
}
