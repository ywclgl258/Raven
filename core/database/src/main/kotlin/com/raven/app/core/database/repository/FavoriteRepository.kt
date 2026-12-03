package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.FavoriteDao
import com.raven.app.core.database.entity.FavoriteEntity
import com.raven.app.core.database.filterLibraryMedia
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Manages cross-site and per-site favorites (videos, comics, photos, tags, authors, characters).
 */
class FavoriteRepository(
    private val favoriteDao: FavoriteDao,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long = System::currentTimeMillis,
    private val privateLibrary: PrivateLibraryAccess? = null,
) {
    fun observeAll(): Flow<List<FavoriteItem>> = favoriteDao.observeAll().visible()

    /** Observes only media work favorites (VIDEO / COMIC / PHOTO), excluding legacy tag favorites. */
    fun observeMediaFavorites(): Flow<List<FavoriteItem>> = favoriteDao.observeMediaFavorites().visible()

    fun observeBySite(siteId: SiteId): Flow<List<FavoriteItem>> = favoriteDao.observeBySite(siteId.value).visible()

    fun observeByKind(kind: FavoriteKind): Flow<List<FavoriteItem>> = favoriteDao.observeByKind(kind).visible()

    fun observeBySiteAndKind(siteId: SiteId, kind: FavoriteKind): Flow<List<FavoriteItem>> =
        favoriteDao.observeBySiteAndKind(siteId.value, kind).visible()

    fun observeIsFavorite(siteId: SiteId, kind: FavoriteKind, targetId: String): Flow<Boolean> =
        favoriteDao.observeExists(siteId.value, kind, targetId).withLibraryVisibility(privateLibrary) { exists, policy ->
            exists && policy?.allowsMedia(siteId, targetId) != false
        }

    suspend fun isFavorite(siteId: SiteId, kind: FavoriteKind, targetId: String): Boolean =
        privateLibrary?.current()?.allowsMedia(siteId, targetId) != false &&
            favoriteDao.exists(siteId.value, kind, targetId)

    suspend fun add(item: FavoriteItem) {
        require(item.targetId.isNotBlank()) { "FavoriteItem.targetId must not be blank" }
        val stamped = if (item.addedAt > 0L) item else item.copy(addedAt = clock())
        favoriteDao.upsert(stamped.toEntity())
    }

    suspend fun remove(siteId: SiteId, kind: FavoriteKind, targetId: String) {
        favoriteDao.delete(siteId.value, kind, targetId)
    }

    /**
     * Atomically toggles a favorite item. Returns `true` if now favorited, `false` if removed.
     */
    suspend fun toggle(item: FavoriteItem): Boolean {
        require(item.targetId.isNotBlank()) { "FavoriteItem.targetId must not be blank" }
        return transactionRunner {
            val exists = favoriteDao.exists(item.siteId.value, item.kind, item.targetId)
            if (exists) {
                favoriteDao.delete(item.siteId.value, item.kind, item.targetId)
                false
            } else {
                val stamped = if (item.addedAt > 0L) item else item.copy(addedAt = clock())
                favoriteDao.upsert(stamped.toEntity())
                true
            }
        }
    }

    suspend fun clearBySite(siteId: SiteId): Unit = transactionRunner {
        val policy = privateLibrary?.policyForBulkMutation()
        if (policy?.allowsSite(siteId) == false) return@transactionRunner
        if (policy == null || policy.revealPrivate || !policy.hasPrivateData) {
            favoriteDao.deleteBySite(siteId.value)
        } else {
            favoriteDao.getAll().filter { it.siteId == siteId.value && policy.allowsMedia(siteId, it.targetId) }
                .forEach { favoriteDao.delete(it.siteId, it.kind, it.targetId) }
        }
    }

    private fun Flow<List<FavoriteEntity>>.visible(): Flow<List<FavoriteItem>> =
        map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, FavoriteItem::siteId, FavoriteItem::targetId)
}
