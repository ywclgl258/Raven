package com.raven.app.core.database

import com.raven.app.core.database.dao.MediaLikeDao
import com.raven.app.core.database.entity.MediaLikeEntity
import com.raven.app.core.database.repository.LikeRepository
import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LikeRepositoryIncognitoTest {
    private val dao = RecordingMediaLikeDao()
    private val runner = object : DatabaseTransactionRunner {
        override suspend fun <R> invoke(block: suspend () -> R): R = block()
    }

    private fun repository(incognitoSites: Set<SiteId>) = LikeRepository(
        mediaLikeDao = dao,
        transactionRunner = runner,
        isIncognito = { siteId -> siteId != null && siteId in incognitoSites },
    )

    @Test
    fun `a like on an incognito site is dropped`() = runTest {
        val repository = repository(incognitoSites = setOf(SiteId.R34V))

        assertFalse(repository.toggle(liked(SiteId.R34V, "hidden")))
        assertFalse(repository.like(liked(SiteId.R34V, "hidden-direct")))

        assertEquals(emptyList<String>(), dao.rows.map { it.mediaId })
    }

    @Test
    fun `a like on a normal site is stored`() = runTest {
        val repository = repository(incognitoSites = setOf(SiteId.R34V))

        assertTrue(repository.toggle(liked(SiteId.NHENTAI, "public")))
        assertTrue(repository.like(liked(SiteId.NHENTAI, "public-direct")))

        assertEquals(listOf("public", "public-direct"), dao.rows.map { it.mediaId })
    }

    @Test
    fun `only the incognito site is dropped in a mixed session`() = runTest {
        val repository = repository(incognitoSites = setOf(SiteId.R34V))

        repository.toggle(liked(SiteId.R34V, "hidden"))
        repository.toggle(liked(SiteId.NHENTAI, "public"))

        assertEquals(listOf("public"), dao.rows.map { it.mediaId })
    }

    @Test
    fun `removing a like stays allowed while the site is incognito`() = runTest {
        val open = repository(incognitoSites = emptySet())
        open.toggle(liked(SiteId.R34V, "existing"))
        assertEquals(listOf("existing"), dao.rows.map { it.mediaId })

        val hidden = repository(incognitoSites = setOf(SiteId.R34V))
        assertFalse(hidden.toggle(liked(SiteId.R34V, "existing")))

        assertEquals(emptyList<String>(), dao.rows.map { it.mediaId })
    }

    @Test
    fun `clearing the likes of a site stays allowed while the site is incognito`() = runTest {
        val open = repository(incognitoSites = emptySet())
        open.toggle(liked(SiteId.R34V, "existing"))

        val hidden = repository(incognitoSites = setOf(SiteId.R34V))
        hidden.clearBySite(SiteId.R34V)

        assertEquals(emptyList<String>(), dao.rows.map { it.mediaId })
    }

    private fun liked(siteId: SiteId, mediaId: String) = LikedMedia(
        siteId = siteId,
        mediaId = mediaId,
        kind = MediaKind.VIDEO,
        title = mediaId,
        url = "https://example.com/$mediaId",
        likedAt = 100L,
    )

    /** In-memory [MediaLikeDao] recording every stored row. */
    private class RecordingMediaLikeDao : MediaLikeDao {
        val rows = mutableListOf<MediaLikeEntity>()

        override fun observeAll(): Flow<List<MediaLikeEntity>> = rows.toFlow()

        override fun observeBySite(siteId: String): Flow<List<MediaLikeEntity>> =
            rows.toFlow().map { list -> list.filter { it.siteId == siteId } }

        override fun observeExists(siteId: String, mediaId: String): Flow<Boolean> =
            rows.toFlow().map { list -> list.any { it.siteId == siteId && it.mediaId == mediaId } }

        override suspend fun exists(siteId: String, mediaId: String): Boolean =
            rows.any { it.siteId == siteId && it.mediaId == mediaId }

        override suspend fun getAll(): List<MediaLikeEntity> = rows.toList()

        override suspend fun upsert(entity: MediaLikeEntity) {
            rows.removeAll { it.siteId == entity.siteId && it.mediaId == entity.mediaId }
            rows += entity
        }

        override suspend fun upsertAll(entities: List<MediaLikeEntity>) {
            entities.forEach { upsert(it) }
        }

        override suspend fun delete(siteId: String, mediaId: String) {
            rows.removeAll { it.siteId == siteId && it.mediaId == mediaId }
        }

        override suspend fun deleteBySite(siteId: String) {
            rows.removeAll { it.siteId == siteId }
        }

        override suspend fun deleteAll() {
            rows.clear()
        }

        private fun List<MediaLikeEntity>.toFlow(): Flow<List<MediaLikeEntity>> =
            MutableStateFlow(this)
    }
}