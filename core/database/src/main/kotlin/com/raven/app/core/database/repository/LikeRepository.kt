package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.filterLibraryMedia
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.database.dao.MediaLikeDao
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.LikedMedia
import com.raven.app.core.model.LikedTagWeight
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Local-only like repository that stores liked works alongside their tags and derives
 * weighted tag preference profiles for Smart Recommendations and Similar Recommendations.
 *
 * Likes are a write of user preference, so the incognito guard drops them like the other
 * personal-data repositories. Removing a like stays allowed: withdrawing a preference must never
 * be blocked, otherwise the row could never be cleaned up.
 */
class LikeRepository(
    private val mediaLikeDao: MediaLikeDao,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long = System::currentTimeMillis,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val isIncognito: suspend (SiteId?) -> Boolean = { false },
) {
    fun observeAll(): Flow<List<LikedMedia>> =
        mediaLikeDao.observeAll().map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, LikedMedia::siteId, LikedMedia::mediaId)

    fun observeBySite(siteId: SiteId): Flow<List<LikedMedia>> =
        mediaLikeDao.observeBySite(siteId.value).map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, LikedMedia::siteId, LikedMedia::mediaId)

    fun observeIsLiked(siteId: SiteId, mediaId: String): Flow<Boolean> =
        mediaLikeDao.observeExists(siteId.value, mediaId).withLibraryVisibility(privateLibrary) { exists, policy ->
            exists && policy?.allowsMedia(siteId, mediaId) != false
        }

    fun observeTagWeights(limit: Int = 40): Flow<List<LikedTagWeight>> =
        observeAll().map { likes ->
            LikeRecommendationEngine.computeTagWeights(
                likes = likes,
                nowMs = clock(),
                limit = limit,
            )
        }

    suspend fun isLiked(siteId: SiteId, mediaId: String): Boolean =
        privateLibrary?.current()?.allowsMedia(siteId, mediaId) != false && mediaLikeDao.exists(siteId.value, mediaId)

    suspend fun getAll(): List<LikedMedia> =
        privateLibrary?.current().let { policy ->
            mediaLikeDao.getAll().map { it.toDomain() }.filter { policy?.allowsMedia(it.siteId, it.mediaId) != false }
        }

    /**
     * Atomically toggles like state for [item]. Returns `true` if now liked, `false` if unliked.
     *
     * A like is dropped while the site is incognito; the removal half always runs so an existing
     * row can still be withdrawn.
     */
    suspend fun toggle(item: LikedMedia): Boolean {
        require(item.mediaId.isNotBlank()) { "LikedMedia.mediaId must not be blank" }
        val blocked = isIncognito(item.siteId)
        return transactionRunner {
            val exists = mediaLikeDao.exists(item.siteId.value, item.mediaId)
            if (exists) {
                mediaLikeDao.delete(item.siteId.value, item.mediaId)
                false
            } else {
                if (blocked) return@transactionRunner false
                val stamped = if (item.likedAt > 0L) item else item.copy(likedAt = clock())
                mediaLikeDao.upsert(stamped.toEntity())
                true
            }
        }
    }

    /** Stores a like unless the site is incognito. */
    suspend fun like(item: LikedMedia): Boolean {
        require(item.mediaId.isNotBlank()) { "LikedMedia.mediaId must not be blank" }
        if (isIncognito(item.siteId)) return false
        val stamped = if (item.likedAt > 0L) item else item.copy(likedAt = clock())
        mediaLikeDao.upsert(stamped.toEntity())
        return true
    }

    suspend fun unlike(siteId: SiteId, mediaId: String) {
        mediaLikeDao.delete(siteId.value, mediaId)
    }

    suspend fun clearBySite(siteId: SiteId) {
        mediaLikeDao.deleteBySite(siteId.value)
    }
}
