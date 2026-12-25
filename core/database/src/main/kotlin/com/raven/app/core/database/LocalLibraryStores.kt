package com.raven.app.core.database

import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.dao.LocalLibraryCleanupDao
import com.raven.app.core.database.dao.LocalMediaMetadataDao
import com.raven.app.core.database.entity.LocalMediaMetadataEntity
import kotlinx.coroutines.flow.Flow

/** Local imports use these DAO contracts directly, including during catalog hydration. */
internal class LocalMetadataStore(
    private val tx: DatabaseTransactionRunner,
    private val dao: LocalMediaMetadataDao? = null,
) : LocalMediaMetadataDao {
    private val converters = RavenTypeConverters()

    override fun observeById(localId: String): Flow<LocalMediaMetadataEntity?> =
        tx.read(Select.LocalMetadata, localId, native = { observeLocal(it) }) { checkNotNull(dao).observeById(localId) }

    override suspend fun getById(localId: String): LocalMediaMetadataEntity? =
        tx.read(Select.LocalMetadata, localId, native = { local(it) }) { checkNotNull(dao).getById(localId) }

    override suspend fun getAll(): List<LocalMediaMetadataEntity> =
        tx.read(Select.AllLocalMetadata, native = { locals(it) }) { checkNotNull(dao).getAll() }

    override suspend fun upsert(entity: LocalMediaMetadataEntity) {
        tx.nativeRoom?.write(
            Change.SaveLocalMetadata, entity.localId, entity.title, entity.author, entity.series, entity.language,
            entity.tags?.let(converters::fromStringList), entity.customCoverPage, entity.updatedAt,
        ) ?: checkNotNull(dao).upsert(entity)
    }

    override suspend fun deleteById(localId: String) {
        tx.write(Change.DeleteLocalMetadata, localId) ?: checkNotNull(dao).deleteById(localId)
    }
}

/** The importer owns the outer transaction and removes files only after the commit. */
internal class LocalCleanupStore(
    private val tx: DatabaseTransactionRunner,
    private val dao: LocalLibraryCleanupDao? = null,
) : LocalLibraryCleanupDao {
    override suspend fun deleteMediaFavorites(siteId: String, targetId: String): Int =
        tx.write(Change.DeleteMediaFavorites, siteId, targetId) ?: checkNotNull(dao).deleteMediaFavorites(siteId, targetId)

    override suspend fun deleteImageFavorites(siteId: String, mediaId: String): Int =
        tx.write(Change.DeleteMediaImages, siteId, mediaId) ?: checkNotNull(dao).deleteImageFavorites(siteId, mediaId)

    override suspend fun deletePageBookmarks(siteId: String, mediaId: String): Int =
        tx.write(Change.DeleteMediaPages, siteId, mediaId) ?: checkNotNull(dao).deletePageBookmarks(siteId, mediaId)

    override suspend fun deleteTimeBookmarks(siteId: String, mediaId: String): Int =
        tx.write(Change.DeleteMediaTimes, siteId, mediaId) ?: checkNotNull(dao).deleteTimeBookmarks(siteId, mediaId)

    override suspend fun deleteWatchProgress(siteId: String, mediaId: String): Int =
        tx.write(Change.DeleteWatch, siteId, mediaId) ?: checkNotNull(dao).deleteWatchProgress(siteId, mediaId)

    override suspend fun deleteReadingProgress(siteId: String, mediaId: String): Int =
        tx.write(Change.DeleteReading, siteId, mediaId) ?: checkNotNull(dao).deleteReadingProgress(siteId, mediaId)

    override suspend fun containingShelfIds(siteId: String, mediaId: String): List<String> =
        tx.read(Select.LocalBookShelves, siteId, mediaId, native = { localBookShelves(it) }) {
            checkNotNull(dao).containingShelfIds(siteId, mediaId)
        }

    override suspend fun deleteShelfItems(siteId: String, mediaId: String): Int =
        tx.write(Change.DeleteMediaShelves, siteId, mediaId) ?: checkNotNull(dao).deleteShelfItems(siteId, mediaId)

    override suspend fun touchShelfModifiedAt(shelfId: String, modifiedAt: Long) {
        tx.write(Change.TouchShelf, shelfId, modifiedAt) ?: checkNotNull(dao).touchShelfModifiedAt(shelfId, modifiedAt)
    }
}
