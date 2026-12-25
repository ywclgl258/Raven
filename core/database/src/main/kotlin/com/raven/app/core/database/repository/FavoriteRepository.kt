package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.FavoriteIdentity
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.Select
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.dao.FavoriteDao
import com.raven.app.core.database.entity.FavoriteEntity
import com.raven.app.core.database.filterLibraryMedia
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.read
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.database.write
import com.raven.app.core.database.writeBatch
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Manages cross-site and per-site favorites (videos, comics, photos, tags, authors, characters).
 */
class FavoriteRepository(
    private val favoriteDao: FavoriteDao? = null,
    private val transactionRunner: DatabaseTransactionRunner,
    private val clock: () -> Long = System::currentTimeMillis,
    private val privateLibrary: PrivateLibraryAccess? = null,
) {
    fun observeAll(): Flow<List<FavoriteItem>> =
        transactionRunner.read(Select.Favorites, native = { favorites(it) }) {
            checkNotNull(favoriteDao).observeAll()
        }.visible()

    /** Observes only media work favorites (VIDEO / COMIC / PHOTO), excluding legacy tag favorites. */
    fun observeMediaFavorites(): Flow<List<FavoriteItem>> =
        transactionRunner.read(Select.MediaFavorites, native = { favorites(it) }) {
            checkNotNull(favoriteDao).observeMediaFavorites()
        }.visible()

    fun observeBySite(siteId: SiteId): Flow<List<FavoriteItem>> =
        transactionRunner.read(Select.FavoritesBySite, siteId.value, native = { favorites(it) }) {
            checkNotNull(favoriteDao).observeBySite(siteId.value)
        }.visible()

    fun observeByKind(kind: FavoriteKind): Flow<List<FavoriteItem>> =
        transactionRunner.read(Select.FavoritesByKind, kind.name, native = { favorites(it) }) {
            checkNotNull(favoriteDao).observeByKind(kind)
        }.visible()

    fun observeBySiteAndKind(siteId: SiteId, kind: FavoriteKind): Flow<List<FavoriteItem>> =
        transactionRunner.read(Select.FavoritesBySiteAndKind, siteId.value, kind.name, native = { favorites(it) }) {
            checkNotNull(favoriteDao).observeBySiteAndKind(siteId.value, kind)
        }.visible()

    fun observeIsFavorite(siteId: SiteId, kind: FavoriteKind, targetId: String): Flow<Boolean> =
        transactionRunner.read(Select.IsFavorite, siteId.value, kind.name, targetId, native = { isFavorite(it) }) {
            checkNotNull(favoriteDao).observeExists(siteId.value, kind, targetId)
        }.withLibraryVisibility(privateLibrary) { exists, policy ->
            exists && policy?.allowsMedia(siteId, targetId) != false
        }

    suspend fun isFavorite(siteId: SiteId, kind: FavoriteKind, targetId: String): Boolean =
        privateLibrary?.current()?.allowsMedia(siteId, targetId) != false &&
            transactionRunner.read(Select.IsFavorite, siteId.value, kind.name, targetId, native = { exists(it) }) {
                checkNotNull(favoriteDao).exists(siteId.value, kind, targetId)
            }

    suspend fun add(item: FavoriteItem) {
        require(item.targetId.isNotBlank()) { "FavoriteItem.targetId must not be blank" }
        val stamped = if (item.addedAt > 0L) item else item.copy(addedAt = clock())
        val row = stamped.toEntity()
        save(row, Change.SaveFavorite) ?: checkNotNull(favoriteDao).upsert(row)
    }

    suspend fun remove(siteId: SiteId, kind: FavoriteKind, targetId: String) {
        transactionRunner.write(Change.DeleteFavorite, siteId.value, kind.name, targetId)
            ?: checkNotNull(favoriteDao).delete(siteId.value, kind, targetId)
    }

    /**
     * Atomically toggles a favorite item. Returns `true` if now favorited, `false` if removed.
     */
    suspend fun toggle(item: FavoriteItem): Boolean {
        require(item.targetId.isNotBlank()) { "FavoriteItem.targetId must not be blank" }
        val stamped = if (item.addedAt > 0L) item else item.copy(addedAt = clock())
        val row = stamped.toEntity()
        save(row, Change.ToggleFavorite)?.let { return it != 0 }
        return transactionRunner {
            val exists = checkNotNull(favoriteDao).exists(item.siteId.value, item.kind, item.targetId)
            if (exists) {
                checkNotNull(favoriteDao).delete(item.siteId.value, item.kind, item.targetId)
                false
            } else {
                checkNotNull(favoriteDao).upsert(row)
                true
            }
        }
    }

    suspend fun clearBySite(siteId: SiteId): Unit = transactionRunner {
        val policy = privateLibrary?.policyForBulkMutation()
        if (policy?.allowsSite(siteId) == false) return@transactionRunner
        if (policy == null || policy.revealPrivate || !policy.hasPrivateData) {
            transactionRunner.write(Change.DeleteFavoriteSite, siteId.value) ?: checkNotNull(favoriteDao).deleteBySite(siteId.value)
        } else {
            val rows = transactionRunner.read(Select.VisibleFavoriteKeys, siteId.value, native = { favoriteIdentities(it) }) {
                checkNotNull(favoriteDao).getAll().map { FavoriteIdentity(it.siteId, it.kind, it.targetId) }
            }.filter { it.siteId == siteId.value && policy.allowsMedia(siteId, it.targetId) }
            transactionRunner.writeBatch(Change.DeleteFavorite, rows.map { arrayOf(it.siteId, it.kind.name, it.targetId) })
                ?: rows.forEach { checkNotNull(favoriteDao).delete(it.siteId, it.kind, it.targetId) }
        }
    }

    private suspend fun save(row: FavoriteEntity, change: Change): Int? = transactionRunner.write(
        change, row.siteId, row.kind.name, row.targetId, row.title, row.url, row.coverUrl,
        row.addedAt, RavenTypeConverters().fromStringMap(row.extra),
    )

    private fun Flow<List<FavoriteEntity>>.visible(): Flow<List<FavoriteItem>> =
        map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, FavoriteItem::siteId, FavoriteItem::targetId)
}
