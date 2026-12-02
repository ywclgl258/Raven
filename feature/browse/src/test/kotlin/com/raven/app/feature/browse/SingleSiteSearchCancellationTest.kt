package com.raven.app.feature.browse

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.dao.MediaTagCacheDao
import com.raven.app.core.database.entity.MediaTagCacheEntity
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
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
    fun `switching sites during a cached tag read cannot restore old search results`() = runTest {
        val harness = BrowseTestHarness(StandardTestDispatcher(testScheduler))
        val cacheStarted = CompletableDeferred<Unit>()
        val dao = object : MediaTagCacheDao by harness.mediaTagCacheDao {
            override suspend fun getBySite(siteId: String): List<MediaTagCacheEntity> {
                cacheStarted.complete(Unit)
                awaitCancellation()
            }
        }
        val plugin = FakeSitePlugin(
            descriptor = SiteDescriptor(SiteId.R34V, "R34V", primaryKind = MediaKind.VIDEO, defaultHost = "rule34video.com"),
            searchHandler = { FeedPage(items = listOf(sampleMediaItem(SiteId.R34V, "old")), hasMore = false) },
        )
        var generation = 1L
        val runner = SingleSiteSearchRunner(
            scope = this,
            dispatchers = harness.dispatchers,
            siteRegistry = SiteRegistry(listOf(plugin)),
            preferences = harness.preferencesRepository,
            blockedTerms = harness.blockedTermsRepository,
            tagDictionary = TagDictionary.default,
            inputState = { SearchInputState(query = "old") },
            currentGeneration = { generation },
            mediaTagCache = MediaTagCacheRepository(dao, harness.transactionRunner, clock = harness.clock),
        )
        runner.start(SiteId.R34V, "old", SearchInputState(query = "old"), ComicLanguage.ALL, generation)
        cacheStarted.await()
        generation++
        runner.reset(SiteId.NHENTAI)
        runCurrent()

        assertEquals(SiteId.NHENTAI, runner.current().siteId)
        assertFalse(runner.current().hasSearched)
        assertTrue(runner.current().rawItems.isEmpty())
    }
}
