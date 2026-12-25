package com.raven.app.core.database.repository

import com.raven.app.core.database.FakeMediaTagCacheDao
import com.raven.app.core.database.FakeRavenDb
import com.raven.app.core.database.dao.MediaTagCacheDao
import com.raven.app.core.database.entity.MediaTagCacheEntity
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MediaTagCacheSharedStreamTest {
    @Test
    fun bothFlowsAndAllSubscribersShareOneQueryAndUpdateTogether() = runTest {
        val db = FakeRavenDb()
        val dao = CountingMediaTagCacheDao(db.mediaTagCache)
        val sharedScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        val repo = MediaTagCacheRepository(
            mediaTagCacheDao = dao,
            transactionRunner = db.transactionRunner,
            sharedScope = sharedScope,
        )
        val site = SiteId.NHENTAI
        repo.upsertTags(site, "1", listOf(TagRef("artist")))
        repo.upsertAuthors(site, "1", listOf(TagRef("writer")))

        val tagsSeen = mutableListOf<Map<String, List<TagRef>>>()
        val authorsSeen = mutableListOf<Map<String, List<TagRef>>>()
        val secondTagsSeen = mutableListOf<Map<String, List<TagRef>>>()
        val jobs = listOf(
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                repo.observeAllTags().collect { tagsSeen += it }
            },
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                repo.observeAllAuthors().collect { authorsSeen += it }
            },
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                repo.observeAllTags().collect { secondTagsSeen += it }
            },
        )
        advanceUntilIdle()

        assertEquals("shared upstream must be collected once", 1, dao.observeAllCollections)
        val key = "${site.value}:1"
        assertEquals(listOf(TagRef("artist")), tagsSeen.last()[key])
        assertEquals(listOf(TagRef("writer")), authorsSeen.last()[key])
        assertEquals(listOf(TagRef("artist")), secondTagsSeen.last()[key])

        repo.upsertTags(site, "2", listOf(TagRef("second")))
        repo.upsertAuthors(site, "2", listOf(TagRef("author2")))
        advanceUntilIdle()

        assertEquals("writes reuse the same shared query", 1, dao.observeAllCollections)
        val nextKey = "${site.value}:2"
        assertEquals(listOf(TagRef("second")), tagsSeen.last()[nextKey])
        assertEquals(listOf(TagRef("author2")), authorsSeen.last()[nextKey])
        assertEquals(listOf(TagRef("second")), secondTagsSeen.last()[nextKey])
        jobs.forEach { it.cancel() }
        sharedScope.cancel()
    }

    private class CountingMediaTagCacheDao(
        private val delegate: FakeMediaTagCacheDao,
    ) : MediaTagCacheDao {
        var observeAllCollections: Int = 0
            private set

        override fun observeAll(): Flow<List<MediaTagCacheEntity>> = flow {
            observeAllCollections++
            delegate.observeAll().collect { emit(it) }
        }

        override fun observeBySite(siteId: String): Flow<List<MediaTagCacheEntity>> =
            delegate.observeBySite(siteId)

        override suspend fun getOne(siteId: String, mediaId: String): MediaTagCacheEntity? =
            delegate.getOne(siteId, mediaId)

        override suspend fun getBySite(siteId: String): List<MediaTagCacheEntity> =
            delegate.getBySite(siteId)

        override suspend fun upsert(entity: MediaTagCacheEntity) = delegate.upsert(entity)

        override suspend fun upsertAll(entities: List<MediaTagCacheEntity>) = delegate.upsertAll(entities)

        override suspend fun deleteBySite(siteId: String) = delegate.deleteBySite(siteId)

        override suspend fun deleteAll() = delegate.deleteAll()

        override suspend fun prune(limit: Int) = delegate.prune(limit)
    }
}
