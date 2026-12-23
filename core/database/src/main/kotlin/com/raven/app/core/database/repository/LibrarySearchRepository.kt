package com.raven.app.core.database.repository

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.dao.LibraryFtsDao
import com.raven.app.core.database.dao.LibrarySearchRow
import com.raven.app.core.database.dao.RoomLibraryFtsDao
import com.raven.app.core.database.dao.nativeLibrarySearch
import com.raven.app.core.database.dao.nativeSearch
import com.raven.app.core.database.domain.LibrarySearchHit
import com.raven.app.core.database.domain.LibrarySearchSource
import com.raven.app.core.database.nativeRoom
import com.raven.app.core.database.normalizeSqlArgs
import com.raven.app.core.database.toLibrarySearchCandidate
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
        val native = when (val runner = transactionRunner) {
            is RustConnectionTransactionRunner -> runner.readLocked { connection ->
                kotlinx.coroutines.runBlocking {
                    nativeLibrarySearch(query, limit, hidden, policy.revealPrivate) { sqlQuery ->
                        val rawArgs = arrayOfNulls<Any?>(sqlQuery.argCount)
                        val collector = ArgCollectingProgram(rawArgs)
                        sqlQuery.bindTo(collector)
                        connection.query(sqlQuery.sql, normalizeSqlArgs(rawArgs))
                            .map { it.toLibrarySearchCandidate() }
                    }
                }
            }
            else -> {
                val roomRunner = runner.nativeRoom
                if (roomRunner != null && libraryFtsDao is RoomLibraryFtsDao) {
                    roomRunner { libraryFtsDao.nativeSearch(query, limit, hidden, policy.revealPrivate) }
                } else null
            }
        }
        return (native ?: libraryFtsDao.search(query, limit, hidden, policy.revealPrivate))
            .map(LibrarySearchRow::toSearchHit)
    }
}

private class ArgCollectingProgram(private val args: Array<Any?>) : androidx.sqlite.db.SupportSQLiteProgram {
    override fun bindNull(index: Int) { args[index - 1] = null }
    override fun bindLong(index: Int, value: Long) { args[index - 1] = value }
    override fun bindDouble(index: Int, value: Double) { args[index - 1] = value }
    override fun bindString(index: Int, value: String) { args[index - 1] = value }
    override fun bindBlob(index: Int, value: ByteArray) { args[index - 1] = value }
    override fun clearBindings() { args.fill(null) }
    override fun close() = Unit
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
