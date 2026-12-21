package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.LibraryFtsDao
import com.raven.app.core.database.dao.LibrarySearchRow
import com.raven.app.core.database.dao.RoomLibraryFtsDao
import com.raven.app.core.database.dao.nativeSearch
import com.raven.app.core.database.domain.LibrarySearchHit
import com.raven.app.core.database.domain.LibrarySearchSource
import com.raven.app.core.database.nativeRoom
import com.raven.app.core.model.SiteId

/** Searches library records under the current private-library policy. */
class LibrarySearchRepository(
    private val libraryFtsDao: LibraryFtsDao,
    private val privateLibrary: PrivateLibraryAccess,
    private val transactionRunner: DatabaseTransactionRunner? = null,
) {
    suspend fun search(
        query: String,
        limit: Int = 50,
        includeUnlocked: Boolean = true,
    ): List<LibrarySearchHit> {
        val policy = privateLibrary.current(includeUnlocked)
        if (policy.restoring) return emptyList()
        val hidden = policy.hiddenSiteIds.map { it.value }
        val runner = transactionRunner.nativeRoom
        val native = if (runner != null && libraryFtsDao is RoomLibraryFtsDao) {
            runner { libraryFtsDao.nativeSearch(query, limit, hidden, policy.revealPrivate) }
        } else null
        return (native ?: libraryFtsDao.search(query, limit, hidden, policy.revealPrivate))
            .map(LibrarySearchRow::toSearchHit)
    }
}

private fun LibrarySearchRow.toSearchHit() = LibrarySearchHit(
    source = searchSources[source] ?: LibrarySearchSource.OTHER,
    siteId = siteId.takeIf(String::isNotBlank)?.let(SiteId::of),
    targetId = targetId,
    mediaId = mediaId,
    kind = kind,
    title = title,
    subtitle = subtitle,
    url = url,
    pageNumber = pageNumber,
    positionMs = positionMs,
)

private val searchSources = mapOf(
    "favorites" to LibrarySearchSource.FAVORITE,
    "media_likes" to LibrarySearchSource.LIKED_MEDIA,
    "smart_shelves" to LibrarySearchSource.SMART_SHELF,
    "shelves" to LibrarySearchSource.SHELF,
    "shelf_items" to LibrarySearchSource.SHELF_ITEM,
    "watch_progress" to LibrarySearchSource.WATCH_PROGRESS,
    "reading_progress" to LibrarySearchSource.READING_PROGRESS,
    "time_bookmarks" to LibrarySearchSource.TIME_BOOKMARK,
    "page_bookmarks" to LibrarySearchSource.PAGE_BOOKMARK,
    "image_favorites" to LibrarySearchSource.IMAGE_FAVORITE,
    "download_items" to LibrarySearchSource.DOWNLOAD,
    "series_follows" to LibrarySearchSource.SERIES_FOLLOW,
    "local_media_metadata" to LibrarySearchSource.LOCAL_METADATA,
    "tag_translations" to LibrarySearchSource.TAG_TRANSLATION,
)
