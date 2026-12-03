package com.raven.app.feature.browse

import com.raven.app.core.common.parseSearchTagExclusions
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SingleSiteSearchCancellationTest {
    @Test
    fun `switching sites during an in-flight search cannot restore old results`() = runTest {
        val harness = BrowseTestHarness(StandardTestDispatcher(testScheduler))
        val searchStarted = CompletableDeferred<Unit>()
        val finishSearch = CompletableDeferred<Unit>()
        val plugin = FakeSitePlugin(
            descriptor = SiteDescriptor(SiteId.R34V, "R34V", primaryKind = MediaKind.VIDEO, defaultHost = "rule34video.com"),
            searchHandler = {
                searchStarted.complete(Unit)
                finishSearch.await()
                FeedPage(items = listOf(sampleMediaItem(SiteId.R34V, "old")), hasMore = false)
            },
        )
        var generation = 1L
        val runner = SingleSiteSearchRunner(
            scope = this,
            dispatchers = harness.dispatchers,
            siteRegistry = SiteRegistry(listOf(plugin)),
            currentGeneration = { generation },
        )
        runner.start(SiteId.R34V, parseSearchTagExclusions("old"), SearchInputState(query = "old"), ComicLanguage.ALL, generation)
        searchStarted.await()
        generation++
        runner.reset(SiteId.NHENTAI)
        finishSearch.complete(Unit)
        runCurrent()

        assertEquals(SiteId.NHENTAI, runner.current().siteId)
        assertFalse(runner.current().hasSearched)
        assertTrue(runner.current().rawItems.isEmpty())
    }
}
