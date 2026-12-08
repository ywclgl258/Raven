package com.raven.app.core.media.storage

import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.dao.LocalLibraryCleanupDao
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.FavoriteRepository
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.first
import org.koin.core.context.GlobalContext

/**
 * Koin-injectable coordinator for removing an imported local book and every dangling library reference.
 */
class LocalLibraryCleanup(
    private val localLibraryImporter: LocalLibraryImporter,
    private val shelfRepository: ShelfRepository,
    private val historyRepository: HistoryRepository,
    private val favoriteRepository: FavoriteRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val transactionRunner: DatabaseTransactionRunner? = GlobalContext.getOrNull()?.getOrNull(),
    private val cleanupDao: LocalLibraryCleanupDao? = GlobalContext.getOrNull()?.getOrNull(),
) {
    suspend fun deleteCompletely(bookId: String) {
        deleteLocalBookCompletely(
            bookId = bookId,
            localLibraryImporter = localLibraryImporter,
            shelfRepository = shelfRepository,
            historyRepository = historyRepository,
            favoriteRepository = favoriteRepository,
            bookmarkRepository = bookmarkRepository,
            transactionRunner = transactionRunner,
            cleanupDao = cleanupDao,
        )
    }
}

/**
 * Removes one imported local book together with every dangling reference to it:
 * shelf memberships, watch/reading progress, media favorites, single-page image favorites,
 * and page/time bookmarks. Database rows are deleted in one transaction through the batch
 * [LocalLibraryCleanupDao] before the disk folder is removed, so a failure never leaves
 * dangling library rows pointing at deleted files.
 *
 * Keeps the 4-parameter signature backward-compatible by resolving [favoriteRepository],
 * [bookmarkRepository], [transactionRunner] and [cleanupDao] from Koin when available.
 */
suspend fun deleteLocalBookCompletely(
    bookId: String,
    localLibraryImporter: LocalLibraryImporter,
    shelfRepository: ShelfRepository,
    historyRepository: HistoryRepository,
    favoriteRepository: FavoriteRepository? = GlobalContext.getOrNull()?.getOrNull(),
    bookmarkRepository: BookmarkRepository? = GlobalContext.getOrNull()?.getOrNull(),
    transactionRunner: DatabaseTransactionRunner? = GlobalContext.getOrNull()?.getOrNull(),
    cleanupDao: LocalLibraryCleanupDao? = GlobalContext.getOrNull()?.getOrNull(),
) {
    suspend fun deleteDatabaseRows() {
        if (cleanupDao != null) {
            cleanupDao.deleteMediaFavorites(SiteId.LOCAL.value, bookId)
            cleanupDao.deleteImageFavorites(SiteId.LOCAL.value, bookId)
            cleanupDao.deletePageBookmarks(SiteId.LOCAL.value, bookId)
            cleanupDao.deleteTimeBookmarks(SiteId.LOCAL.value, bookId)
            cleanupDao.deleteWatchProgress(SiteId.LOCAL.value, bookId)
            cleanupDao.deleteReadingProgress(SiteId.LOCAL.value, bookId)
            val shelfIds = cleanupDao.containingShelfIds(SiteId.LOCAL.value, bookId)
            if (cleanupDao.deleteShelfItems(SiteId.LOCAL.value, bookId) > 0) {
                val now = System.currentTimeMillis()
                shelfIds.forEach { cleanupDao.touchShelfModifiedAt(it, now) }
            }
            return
        }
        deleteWithRepositories(bookId, shelfRepository, historyRepository, favoriteRepository, bookmarkRepository)
    }

    if (transactionRunner != null) {
        transactionRunner { deleteDatabaseRows() }
    } else {
        deleteDatabaseRows()
    }
    localLibraryImporter.removeBook(bookId)
}

private suspend fun deleteWithRepositories(
    bookId: String,
    shelfRepository: ShelfRepository,
    historyRepository: HistoryRepository,
    favoriteRepository: FavoriteRepository?,
    bookmarkRepository: BookmarkRepository?,
) {
    shelfRepository.observeContainingShelfIds(SiteId.LOCAL, bookId).first().forEach { shelfId ->
        shelfRepository.removeItem(shelfId, SiteId.LOCAL, bookId)
    }
    historyRepository.removeWatchProgress(SiteId.LOCAL, bookId)
    historyRepository.removeReadingProgress(SiteId.LOCAL, bookId)
    favoriteRepository?.let { favorites ->
        FavoriteKind.entries.filter { it.isMediaWork }
            .forEach { kind -> favorites.remove(SiteId.LOCAL, kind, bookId) }
    }
    bookmarkRepository?.let { bookmarks ->
        bookmarks.deletePageBookmarksForMedia(SiteId.LOCAL, bookId)
        bookmarks.deleteTimeBookmarksForMedia(SiteId.LOCAL, bookId)
        bookmarks.observeImageFavoritesForMedia(SiteId.LOCAL, bookId).first().forEach { imageFav ->
            bookmarks.deleteImageFavorite(imageFav.id)
        }
    }
}
