package com.raven.app.core.database.dao


/**
 * Single-purpose batch deletes for removing one imported local book and every dangling
 * library reference to it. All statements are called inside one
 * [com.raven.app.core.database.DatabaseTransactionRunner] transaction.
 */
interface LocalLibraryCleanupDao {
    suspend fun deleteMediaFavorites(siteId: String, targetId: String): Int

    suspend fun deleteImageFavorites(siteId: String, mediaId: String): Int

    suspend fun deletePageBookmarks(siteId: String, mediaId: String): Int

    suspend fun deleteTimeBookmarks(siteId: String, mediaId: String): Int

    suspend fun deleteWatchProgress(siteId: String, mediaId: String): Int

    suspend fun deleteReadingProgress(siteId: String, mediaId: String): Int

    suspend fun containingShelfIds(siteId: String, mediaId: String): List<String>

    suspend fun deleteShelfItems(siteId: String, mediaId: String): Int

    suspend fun touchShelfModifiedAt(shelfId: String, modifiedAt: Long)
}
