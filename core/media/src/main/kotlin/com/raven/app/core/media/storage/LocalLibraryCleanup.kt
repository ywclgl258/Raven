package com.raven.app.core.media.storage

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
) {
    suspend fun deleteCompletely(bookId: String) {
        deleteLocalBookCompletely(
            bookId = bookId,
            localLibraryImporter = localLibraryImporter,
            shelfRepository = shelfRepository,
            historyRepository = historyRepository,
            favoriteRepository = favoriteRepository,
            bookmarkRepository = bookmarkRepository,
        )
    }
}

/**
 * Removes one imported local book together with every dangling reference to it:
 * disk files/metadata, shelf memberships, watch/reading progress, media favorites,
 * single-page image favorites, and page/time bookmarks.
 *
 * Keeps the 4-parameter signature backward-compatible by resolving [favoriteRepository] and
 * [bookmarkRepository] from Koin when available if not explicitly supplied.
 */
suspend fun deleteLocalBookCompletely(
    bookId: String,
    localLibraryImporter: LocalLibraryImporter,
    shelfRepository: ShelfRepository,
    historyRepository: HistoryRepository,
    favoriteRepository: FavoriteRepository? = GlobalContext.getOrNull()?.getOrNull(),
    bookmarkRepository: BookmarkRepository? = GlobalContext.getOrNull()?.getOrNull(),
) {
    localLibraryImporter.removeBook(bookId)
    shelfRepository.observeContainingShelfIds(SiteId.LOCAL, bookId).first().forEach { shelfId ->
        shelfRepository.removeItem(shelfId, SiteId.LOCAL, bookId)
    }
    historyRepository.removeWatchProgress(SiteId.LOCAL, bookId)
    historyRepository.removeReadingProgress(SiteId.LOCAL, bookId)
    favoriteRepository?.let { favorites ->
        FavoriteKind.entries
            .filter { it.isMediaWork }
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
