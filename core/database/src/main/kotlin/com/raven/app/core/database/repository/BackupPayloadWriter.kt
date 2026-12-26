package com.raven.app.core.database.repository

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.FavoriteIdentity
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.FavoriteDao
import com.raven.app.core.database.domain.BackupKeys
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.nativeRoom
import com.raven.app.core.database.read
import com.raven.app.core.database.write
import com.raven.app.core.database.writeBatch
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.TagTranslationSource

/** Replaces the local library with the merged payload inside one transaction. */
internal class BackupPayloadWriter(
    private val daos: BackupDaos,
    private val transactionRunner: DatabaseTransactionRunner,
) {
    suspend fun writePayloadToDatabase(payload: RavenBackupPayload, originalFavorites: List<FavoriteItem>) {
        daos.watchProgressDao.let { dao ->
            transactionRunner.write(Change.DeleteAllWatch) ?: checkNotNull(dao).deleteAll()
            restore(payload.watchProgress, Change.RestoreWatch, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        daos.readingProgressDao.let { dao ->
            transactionRunner.write(Change.DeleteAllReading) ?: checkNotNull(dao).deleteAll()
            restore(payload.readingProgress, Change.RestoreReading, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        daos.favoriteDao.restoreFavorites(payload.favorites, transactionRunner, originalFavorites)
        // Foreign keys require clearing the item table first and restoring the parents first.
        transactionRunner.write(Change.ClearItems) ?: checkNotNull(daos.shelfItemDao).deleteAll()
        daos.shelfDao.let { dao ->
            transactionRunner.write(Change.ClearShelves) ?: checkNotNull(dao).deleteAll()
            restore(payload.shelves, Change.RestoreShelf, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        daos.shelfItemDao.let { dao ->
            restore(payload.shelfItems, Change.RestoreItem, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        daos.smartShelfDao.let { dao ->
            transactionRunner.write(Change.ClearSmart) ?: checkNotNull(dao).deleteAll()
            restore(payload.smartShelves, Change.RestoreSmart, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        daos.pageBookmarkDao.let { dao ->
            transactionRunner.write(Change.ClearPages) ?: checkNotNull(dao).deleteAll()
            restore(payload.pageBookmarks, Change.RestorePage, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        daos.timeBookmarkDao.let { dao ->
            transactionRunner.write(Change.ClearTimes) ?: checkNotNull(dao).deleteAll()
            restore(payload.timeBookmarks, Change.RestoreTime, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        daos.imageFavoriteDao.let { dao ->
            transactionRunner.write(Change.DeleteAllImages) ?: checkNotNull(dao).deleteAll()
            restore(payload.imageFavorites, Change.RestoreImage, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        daos.tagSubscriptionDao.let { dao ->
            transactionRunner.write(Change.ClearSubscriptions) ?: checkNotNull(dao).deleteAll()
            restore(payload.tagSubscriptions, Change.RestoreSubscription, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        withOptionalDao(daos.seriesFollowDao) { dao ->
            transactionRunner.write(Change.ClearSeries) ?: checkNotNull(dao).deleteAll()
            restore(payload.seriesFollows, Change.RestoreFollow, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        daos.savedSearchDao.let { dao ->
            transactionRunner.write(Change.ClearSaved) ?: checkNotNull(dao).deleteAll()
            restore(payload.savedSearches, Change.RestoreSavedSearch, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        daos.updateInboxDao.let { dao ->
            transactionRunner.write(Change.ClearInbox) ?: checkNotNull(dao).deleteAll()
            restore(payload.updateInbox, Change.RestoreInbox, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        daos.blockedTermDao.let { dao ->
            transactionRunner.write(Change.ClearTerms) ?: checkNotNull(dao).deleteAll()
            restore(payload.blockedTerms, Change.RestoreTerm, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        daos.searchHistoryDao.let { dao ->
            transactionRunner.write(Change.DeleteAllSearches) ?: checkNotNull(dao).deleteAll()
            restore(payload.searchHistory, Change.RestoreSearch, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        daos.playbackPreferencesDao.let { dao ->
            transactionRunner.write(Change.ClearPlayback) ?: checkNotNull(dao).deleteAll()
            restore(payload.playbackPreferences, Change.RestorePlayback, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        daos.readerPreferencesDao.let { dao ->
            transactionRunner.write(Change.ClearReaders) ?: checkNotNull(dao).deleteAll()
            restore(payload.readerPreferences, Change.RestoreReader, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        withOptionalDao(daos.tagTranslationDao) { dao ->
            val source = TagTranslationSource.USER_CUSTOM
            transactionRunner.write(Change.RemoveTranslations, source.name) ?: checkNotNull(dao).deleteBySource(source)
            restore(payload.customTagTranslations, Change.RestoreTranslation, { checkNotNull(dao).upsertAll(it) }, { it.copy(source = source).toEntity() }) { it.arguments() }
        }
        withOptionalDao(daos.novelAnnotationDao) { dao ->
            transactionRunner.write(Change.ClearAnnotations) ?: checkNotNull(dao).deleteAll()
            restore(payload.novelAnnotations, Change.SaveAnnotation, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
        withOptionalDao(daos.readingSessionDao) { dao ->
            transactionRunner.write(Change.ClearSessions) ?: checkNotNull(dao).deleteAll()
            restore(payload.readingSessions, Change.SaveSession, { checkNotNull(dao).upsertAll(it) }, { it.toEntity() }) { it.arguments() }
        }
    }

    // A missing DAO means an unwired feature only on the compatibility path.
    private inline fun <D> withOptionalDao(dao: D?, block: (D?) -> Unit) {
        if (transactionRunner is RustConnectionTransactionRunner || dao != null) block(dao)
    }

    // Keep the temporary JSON bindings and row arrays bounded even for a very large backup.
    private suspend fun <T, R> restore(
        rows: List<T>,
        change: Change,
        roomWrite: suspend (List<R>) -> Unit,
        convert: (T) -> R,
        arguments: (R) -> Array<Any?>,
    ) {
        for (chunk in rows.asSequence().chunked(150)) {
            val entities = chunk.map(convert)
            transactionRunner.nativeRoom?.writeBatch(change, entities.map(arguments)) ?: roomWrite(entities)
        }
    }
}

// Removing a favorite cascades to its device-local folder memberships, even inside a transaction.
internal suspend fun FavoriteDao?.restoreFavorites(
    merged: List<FavoriteItem>,
    transactionRunner: DatabaseTransactionRunner? = null,
    original: List<FavoriteItem>? = null,
) {
    // The normal restore already has the exact snapshot on this Room transaction.
    // Standalone callers can still use the lightweight identity projection.
    val delta = original?.let { nativeFavoriteDelta(it, merged) }
    val removed = delta?.removed ?: run {
        val existing = original?.map { it.identity() } ?: transactionRunner.read(
            Select.FavoriteIdentities,
            native = { favoriteIdentities(it) },
        ) { checkNotNull(this).getAll().map { FavoriteIdentity(it.siteId, it.kind, it.targetId) } }
        nativeRemovedFavorites(merged, existing) ?: run {
            val retained = merged.mapTo(hashSetOf()) { it.identity() }
            existing.filterNot(retained::contains)
        }
    }
    for (chunk in removed.asSequence().chunked(150)) {
        transactionRunner.nativeRoom?.writeBatch(Change.DeleteFavorite, chunk.map { arrayOf(it.siteId, it.kind.name, it.targetId) })
            ?: chunk.forEach { row -> checkNotNull(this).delete(row.siteId, row.kind, row.targetId) }
    }
    suspend fun save(change: Change, items: List<FavoriteItem>) {
        for (chunk in items.asSequence().chunked(150)) {
            val rows = chunk.map { it.toEntity() }
            transactionRunner.nativeRoom?.writeBatch(change, rows.map { it.arguments() }) ?: checkNotNull(this).upsertAll(rows)
        }
    }
    save(Change.SaveFavorite, delta?.edited ?: merged)
    if (delta != null) save(Change.RestoreFavorite, delta.added)
}

private fun FavoriteItem.identity() = FavoriteIdentity(siteId.value, kind, targetId)

internal data class FavoriteDelta(
    val removed: List<FavoriteIdentity>,
    val edited: List<FavoriteItem>,
    val added: List<FavoriteItem>,
)

internal fun nativeFavoriteDelta(original: List<FavoriteItem>, merged: List<FavoriteItem>): FavoriteDelta? {
    if (original.isEmpty() && merged.isEmpty()) return FavoriteDelta(emptyList(), emptyList(), emptyList())
    return RustParsers.request(509, {
        val keys = BackupKeys<FavoriteIdentity>()
        val values = BackupKeys<FavoriteItem>()
        fun encode(rows: List<FavoriteItem>) {
            int(rows.size)
            rows.forEach {
                int(keys[it.identity()])
                int(values[it])
            }
        }
        encode(original)
        encode(merged)
    }) {
        fun ordered(size: Int) = indices(size).also { rows ->
            require((1 until rows.size).all { rows[it - 1] < rows[it] })
        }
        val removed = ordered(original.size)
        val edited = ordered(merged.size)
        val added = ordered(merged.size)
        require(added.size <= merged.size - edited.size)
        FavoriteDelta(removed.map { original[it].identity() }, edited.map(merged::get), added.map(merged::get))
    }
}

// No titles, URLs, metadata or folder contents are needed to compare primary keys.
internal fun nativeRemovedFavorites(
    merged: List<FavoriteItem>,
    existing: List<FavoriteIdentity>,
): List<FavoriteIdentity>? = RustParsers.request(506, {
    int(merged.size)
    merged.forEach { item ->
        text(item.siteId.value)
        text(item.kind.name)
        text(item.targetId)
    }
    int(existing.size)
    existing.forEach { row ->
        text(row.siteId)
        text(row.kind.name)
        text(row.targetId)
    }
}) {
    val removed = indices(existing.size)
    require((1 until removed.size).all { removed[it - 1] < removed[it] })
    removed.map(existing::get)
}
