package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.MediaLikeDao
import com.raven.app.core.database.domain.LikeRecommendationEngine
import com.raven.app.core.database.entity.MediaLikeEntity
import com.raven.app.core.database.filterLibraryMedia
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.read
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.database.write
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
    private val mediaLikeDao: MediaLikeDao? = null,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long = System::currentTimeMillis,
    private val privateLibrary: PrivateLibraryAccess? = null,
    private val isIncognito: suspend (SiteId?) -> Boolean = { false },
) {
    fun observeAll(): Flow<List<LikedMedia>> =
        transactionRunner.read(Select.Likes, native = { likes(it) }) {
            checkNotNull(mediaLikeDao).observeAll()
        }.map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, LikedMedia::siteId, LikedMedia::mediaId)

    fun observeBySite(siteId: SiteId): Flow<List<LikedMedia>> =
        transactionRunner.read(Select.LikesBySite, siteId.value, native = { likes(it) }) {
            checkNotNull(mediaLikeDao).observeBySite(siteId.value)
        }.map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, LikedMedia::siteId, LikedMedia::mediaId)

    fun observeIsLiked(siteId: SiteId, mediaId: String): Flow<Boolean> =
        transactionRunner.read(Select.IsLiked, siteId.value, mediaId, native = { isLiked(it) }) {
            checkNotNull(mediaLikeDao).observeExists(siteId.value, mediaId)
        }.withLibraryVisibility(privateLibrary) { exists, policy ->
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
        privateLibrary?.current()?.allowsMedia(siteId, mediaId) != false &&
            transactionRunner.read(Select.IsLiked, siteId.value, mediaId, native = { exists(it) }) {
                checkNotNull(mediaLikeDao).exists(siteId.value, mediaId)
            }

    suspend fun getAll(): List<LikedMedia> =
        privateLibrary?.current().let { policy ->
            transactionRunner.read(Select.Likes, native = { allLikes(it) }) {
                checkNotNull(mediaLikeDao).getAll()
            }.map { it.toDomain() }.filter { policy?.allowsMedia(it.siteId, it.mediaId) != false }
        }

    /**
     * Atomically toggles like state for [item]. Returns `true` if now liked, `false` if unliked.
     *
     * A like is dropped while the site is incognito; the removal half always runs so an existing
     * row can still be withdrawn.
     */
    suspend fun toggle(item: LikedMedia): Boolean {
        require(item.mediaId.isNotBlank()) { "LikedMedia.mediaId must not be blank" }
        if (isIncognito(item.siteId)) {
            unlike(item.siteId, item.mediaId)
            return false
        }
        val row = (if (item.likedAt > 0L) item else item.copy(likedAt = clock())).toEntity()
        save(row, Change.ToggleLike)?.let { return it != 0 }
        return transactionRunner {
            val exists = checkNotNull(mediaLikeDao).exists(item.siteId.value, item.mediaId)
            if (exists) {
                checkNotNull(mediaLikeDao).delete(item.siteId.value, item.mediaId)
                false
            } else {
                checkNotNull(mediaLikeDao).upsert(row)
                true
            }
        }
    }

    /** Stores a like unless the site is incognito. */
    suspend fun like(item: LikedMedia): Boolean {
        require(item.mediaId.isNotBlank()) { "LikedMedia.mediaId must not be blank" }
        if (isIncognito(item.siteId)) return false
        val stamped = if (item.likedAt > 0L) item else item.copy(likedAt = clock())
        val row = stamped.toEntity()
        save(row, Change.SaveLike) ?: checkNotNull(mediaLikeDao).upsert(row)
        return true
    }

    suspend fun unlike(siteId: SiteId, mediaId: String) {
        transactionRunner.write(Change.DeleteLike, siteId.value, mediaId) ?: checkNotNull(mediaLikeDao).delete(siteId.value, mediaId)
    }

    suspend fun clearBySite(siteId: SiteId) {
        transactionRunner.write(Change.DeleteLikeSite, siteId.value) ?: checkNotNull(mediaLikeDao).deleteBySite(siteId.value)
    }

    private suspend fun save(row: MediaLikeEntity, change: Change): Int? = transactionRunner.write(
        change, row.siteId, row.mediaId, row.kind.name, row.title, row.url, row.coverUrl, row.authorName,
        row.tagsJson, row.likedAt,
    )
}
