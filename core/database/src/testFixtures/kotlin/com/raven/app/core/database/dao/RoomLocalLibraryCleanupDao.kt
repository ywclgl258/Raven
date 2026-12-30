package com.raven.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query

@Dao
interface RoomLocalLibraryCleanupDao : LocalLibraryCleanupDao {
    @Query(
        "DELETE FROM favorites " +
            "WHERE site_id = :siteId AND target_id = :targetId " +
            "AND kind IN ('VIDEO', 'COMIC', 'PHOTO', 'AUDIO', 'NOVEL')",
    )
    override suspend fun deleteMediaFavorites(siteId: String, targetId: String): Int

    @Query("DELETE FROM image_favorites WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun deleteImageFavorites(siteId: String, mediaId: String): Int

    @Query("DELETE FROM page_bookmarks WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun deletePageBookmarks(siteId: String, mediaId: String): Int

    @Query("DELETE FROM time_bookmarks WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun deleteTimeBookmarks(siteId: String, mediaId: String): Int

    @Query("DELETE FROM watch_progress WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun deleteWatchProgress(siteId: String, mediaId: String): Int

    @Query("DELETE FROM reading_progress WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun deleteReadingProgress(siteId: String, mediaId: String): Int

    @Query("SELECT DISTINCT shelf_id FROM shelf_items WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun containingShelfIds(siteId: String, mediaId: String): List<String>

    @Query("DELETE FROM shelf_items WHERE site_id = :siteId AND media_id = :mediaId")
    override suspend fun deleteShelfItems(siteId: String, mediaId: String): Int

    @Query("UPDATE shelves SET modified_at = :modifiedAt WHERE id = :shelfId")
    override suspend fun touchShelfModifiedAt(shelfId: String, modifiedAt: Long)
}
