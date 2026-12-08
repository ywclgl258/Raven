package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query

/**
 * Single-purpose batch deletes for removing one imported local book and every dangling
 * library reference to it. All statements are called inside one
 * [com.raven.app.core.database.DatabaseTransactionRunner] transaction.
 */
@Dao
interface LocalLibraryCleanupDao {
    @Query(
        "DELETE FROM favorites " +
            "WHERE site_id = :siteId AND target_id = :targetId " +
            "AND kind IN ('VIDEO', 'COMIC', 'PHOTO', 'AUDIO', 'NOVEL')",
    )
    suspend fun deleteMediaFavorites(siteId: String, targetId: String): Int

    @Query("DELETE FROM image_favorites WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun deleteImageFavorites(siteId: String, mediaId: String): Int

    @Query("DELETE FROM page_bookmarks WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun deletePageBookmarks(siteId: String, mediaId: String): Int

    @Query("DELETE FROM time_bookmarks WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun deleteTimeBookmarks(siteId: String, mediaId: String): Int

    @Query("DELETE FROM watch_progress WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun deleteWatchProgress(siteId: String, mediaId: String): Int

    @Query("DELETE FROM reading_progress WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun deleteReadingProgress(siteId: String, mediaId: String): Int

    @Query("SELECT DISTINCT shelf_id FROM shelf_items WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun containingShelfIds(siteId: String, mediaId: String): List<String>

    @Query("DELETE FROM shelf_items WHERE site_id = :siteId AND media_id = :mediaId")
    suspend fun deleteShelfItems(siteId: String, mediaId: String): Int

    @Query("UPDATE shelves SET modified_at = :modifiedAt WHERE id = :shelfId")
    suspend fun touchShelfModifiedAt(shelfId: String, modifiedAt: Long)
}
