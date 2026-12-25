package com.raven.app.core.database.repository

import com.raven.app.core.database.Change
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.ImageIdentity
import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.Select
import com.raven.app.core.database.dao.ImageFavoriteDao
import com.raven.app.core.database.dao.PageBookmarkDao
import com.raven.app.core.database.dao.TimeBookmarkDao
import com.raven.app.core.database.entity.PageBookmarkEntity
import com.raven.app.core.database.filterLibraryMedia
import com.raven.app.core.database.mapper.toDomain
import com.raven.app.core.database.mapper.toEntity
import com.raven.app.core.database.read
import com.raven.app.core.database.withLibraryVisibility
import com.raven.app.core.database.write
import com.raven.app.core.database.writeBatch
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.PageBookmark
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TimeBookmark
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class ImageFavoriteLimitReachedException(val limit: Int) :
    IllegalStateException("Image favorites limit reached ($limit)")

/**
 * Manages comic/photo page bookmarks, video time bookmarks, and single-page image favorites
 * (capped at 20,000 globally).
 */
class BookmarkRepository(
    private val pageBookmarkDao: PageBookmarkDao? = null,
    private val timeBookmarkDao: TimeBookmarkDao? = null,
    private val imageFavoriteDao: ImageFavoriteDao? = null,
    private val transactionRunner: DatabaseTransactionRunner,
    private val maxImageFavorites: Int = RavenBackupPayload.MAX_IMAGE_FAVORITES,
    private val clock: () -> Long = System::currentTimeMillis,
    private val privateLibrary: PrivateLibraryAccess? = null,
) {
    // ---- Page bookmarks ----

    fun observePageBookmarks(): Flow<List<PageBookmark>> =
        transactionRunner.read(Select.Pages, native = { pages(it) }) {
            checkNotNull(pageBookmarkDao).observeAll()
        }.map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, PageBookmark::siteId, PageBookmark::mediaId)

    fun observePageBookmarks(siteId: SiteId, mediaId: String): Flow<List<PageBookmark>> =
        transactionRunner.read(Select.PagesByMedia, siteId.value, mediaId, native = { pages(it) }) {
            checkNotNull(pageBookmarkDao).observeByMedia(siteId.value, mediaId)
        }.map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, PageBookmark::siteId, PageBookmark::mediaId)

    private suspend fun findPage(bookmark: PageBookmark) =
        transactionRunner.read(Select.Page, bookmark.siteId.value, bookmark.mediaId, bookmark.page, native = { page(it) }) {
            checkNotNull(pageBookmarkDao).getByMediaAndPage(bookmark.siteId.value, bookmark.mediaId, bookmark.page)
        }

    private suspend fun savePage(row: PageBookmarkEntity) {
        transactionRunner.write(
            Change.SavePage, row.id, row.siteId, row.mediaId, row.url, row.title, row.coverUrl, row.page,
            row.totalPages, row.scrollOffsetPx, row.note, row.createdAt,
        ) ?: checkNotNull(pageBookmarkDao).upsert(row)
    }

    suspend fun savePageBookmark(bookmark: PageBookmark): PageBookmark {
        require(bookmark.mediaId.isNotBlank()) { "PageBookmark.mediaId must not be blank" }
        require(bookmark.page >= 1) { "PageBookmark.page must be >= 1" }
        return transactionRunner {
            val existing = findPage(bookmark)
            val resolvedId = existing?.id
                ?: bookmark.id.trim().ifBlank { UUID.randomUUID().toString() }
            val resolved = bookmark.copy(
                id = resolvedId,
                createdAt = bookmark.createdAt.takeIf { it > 0L } ?: clock(),
            )
            savePage(resolved.toEntity())
            resolved
        }
    }

    /**
     * Toggles a bookmark on `(siteId, mediaId, page)`. Returns `true` if added, `false` if removed.
     */
    suspend fun togglePageBookmark(bookmark: PageBookmark): Boolean {
        require(bookmark.mediaId.isNotBlank()) { "PageBookmark.mediaId must not be blank" }
        require(bookmark.page >= 1) { "PageBookmark.page must be >= 1" }
        return transactionRunner {
            val existing = findPage(bookmark)
            if (existing != null) {
                deletePageBookmark(existing.id)
                false
            } else {
                val prepared = bookmark.copy(
                    id = bookmark.id.trim().ifBlank { UUID.randomUUID().toString() },
                    createdAt = bookmark.createdAt.takeIf { it > 0L } ?: clock(),
                )
                savePage(prepared.toEntity())
                true
            }
        }
    }

    suspend fun deletePageBookmark(id: String) {
        transactionRunner.write(Change.DeletePage, id) ?: checkNotNull(pageBookmarkDao).deleteById(id)
    }

    suspend fun deletePageBookmarksForMedia(siteId: SiteId, mediaId: String) {
        transactionRunner.write(Change.DeleteMediaPages, siteId.value, mediaId) ?: checkNotNull(pageBookmarkDao).deleteByMedia(siteId.value, mediaId)
    }

    // ---- Time bookmarks ----

    fun observeTimeBookmarks(): Flow<List<TimeBookmark>> =
        transactionRunner.read(Select.Times, native = { times(it) }) {
            checkNotNull(timeBookmarkDao).observeAll()
        }.map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, TimeBookmark::siteId, TimeBookmark::mediaId)

    fun observeTimeBookmarks(siteId: SiteId, mediaId: String): Flow<List<TimeBookmark>> =
        transactionRunner.read(Select.TimesByMedia, siteId.value, mediaId, native = { times(it) }) {
            checkNotNull(timeBookmarkDao).observeByMedia(siteId.value, mediaId)
        }.map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, TimeBookmark::siteId, TimeBookmark::mediaId)

    suspend fun saveTimeBookmark(bookmark: TimeBookmark): TimeBookmark {
        require(bookmark.mediaId.isNotBlank()) { "TimeBookmark.mediaId must not be blank" }
        require(bookmark.positionMs >= 0L) { "TimeBookmark.positionMs must be >= 0" }
        require(bookmark.endPositionMs?.let { it > bookmark.positionMs } ?: true) {
            "TimeBookmark.endPositionMs must be greater than positionMs"
        }
        require(bookmark.label.length <= MAX_TIME_BOOKMARK_LABEL_LENGTH) {
            "TimeBookmark.label exceeds $MAX_TIME_BOOKMARK_LABEL_LENGTH characters"
        }
        require(bookmark.groupName.length <= MAX_TIME_BOOKMARK_GROUP_LENGTH) {
            "TimeBookmark.groupName exceeds $MAX_TIME_BOOKMARK_GROUP_LENGTH characters"
        }
        val cleanId = bookmark.id.trim()
        return transactionRunner {
            val existing = if (cleanId.isNotEmpty()) {
                transactionRunner.read(Select.Time, cleanId, native = { time(it) }) { checkNotNull(timeBookmarkDao).getById(cleanId) }
            } else null
            // The backup merge uses `createdAt` to order edits of the same bookmark.
            val editedAt = existing?.takeIf {
                it.label != bookmark.label || it.groupName != bookmark.groupName ||
                    it.positionMs != bookmark.positionMs || it.endPositionMs != bookmark.endPositionMs
            }?.let { maxOf(clock(), it.createdAt.coerceAtMost(Long.MAX_VALUE - 1L) + 1L) }
            val prepared = bookmark.copy(
                id = cleanId.ifBlank { UUID.randomUUID().toString() },
                createdAt = editedAt ?: bookmark.createdAt.takeIf { it > 0L } ?: clock(),
            )
            val row = prepared.toEntity()
            transactionRunner.write(
                Change.SaveTime, row.id, row.siteId, row.mediaId, row.url, row.title, row.coverUrl,
                row.positionMs, row.durationMs, row.label, row.groupName, row.createdAt, row.endPositionMs,
            ) ?: checkNotNull(timeBookmarkDao).upsert(row)
            prepared
        }
    }

    suspend fun deleteTimeBookmark(id: String) {
        transactionRunner.write(Change.DeleteTime, id) ?: checkNotNull(timeBookmarkDao).deleteById(id)
    }

    suspend fun deleteTimeBookmarksForMedia(siteId: SiteId, mediaId: String) {
        transactionRunner.write(Change.DeleteMediaTimes, siteId.value, mediaId) ?: checkNotNull(timeBookmarkDao).deleteByMedia(siteId.value, mediaId)
    }

    // ---- Image favorites (capped at 20,000) ----

    fun observeImageFavorites(): Flow<List<ImageFavorite>> =
        transactionRunner.read(Select.Images, native = { images(it) }) {
            checkNotNull(imageFavoriteDao).observeAll()
        }.map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, ImageFavorite::siteId, ImageFavorite::mediaId)

    fun observeImageFavoritesBySite(siteId: SiteId): Flow<List<ImageFavorite>> =
        transactionRunner.read(Select.ImagesBySite, siteId.value, native = { images(it) }) {
            checkNotNull(imageFavoriteDao).observeBySite(siteId.value)
        }.map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, ImageFavorite::siteId, ImageFavorite::mediaId)

    fun observeImageFavoritesForMedia(siteId: SiteId, mediaId: String): Flow<List<ImageFavorite>> =
        transactionRunner.read(Select.ImagesByMedia, siteId.value, mediaId, native = { images(it) }) {
            checkNotNull(imageFavoriteDao).observeByMedia(siteId.value, mediaId)
        }.map { rows -> rows.map { it.toDomain() } }
            .filterLibraryMedia(privateLibrary, ImageFavorite::siteId, ImageFavorite::mediaId)

    fun observeIsImageFavorite(siteId: SiteId, mediaId: String, pageIndex: Int): Flow<Boolean> {
        val normalizedPage = pageIndex.coerceAtLeast(1)
        return transactionRunner.read(Select.ImageExists, siteId.value, mediaId, normalizedPage, native = { imageExists(it) }) {
            checkNotNull(imageFavoriteDao).observeExists(siteId.value, mediaId, normalizedPage)
        }
            .withLibraryVisibility(privateLibrary) { exists, policy ->
                exists && policy?.allowsMedia(siteId, mediaId) != false
            }
    }

    /** Updates an existing favorite or throws [ImageFavoriteLimitReachedException] when full. */
    suspend fun saveImageFavorite(favorite: ImageFavorite): ImageFavorite {
        require(favorite.mediaId.isNotBlank()) { "ImageFavorite.mediaId must not be blank" }
        require(favorite.pageIndex >= 0) { "ImageFavorite.pageIndex must be >= 0" }
        val normalizedPage = favorite.pageIndex.coerceAtLeast(1)
        return transactionRunner {
            val existing = findImageFavorite(favorite, normalizedPage)
            upsertImageFavorite(favorite, normalizedPage, existing?.id)
        }
    }

    /**
     * Toggles a single-page image favorite by `(siteId, mediaId, pageIndex)`.
     * Returns `true` if added, `false` if removed. Throws [ImageFavoriteLimitReachedException]
     * when adding a new favorite would exceed capacity.
     */
    suspend fun toggleImageFavorite(favorite: ImageFavorite): Boolean {
        require(favorite.mediaId.isNotBlank()) { "ImageFavorite.mediaId must not be blank" }
        require(favorite.pageIndex >= 0) { "ImageFavorite.pageIndex must be >= 0" }
        val normalizedPage = favorite.pageIndex.coerceAtLeast(1)
        return transactionRunner {
            val existing = findImageFavorite(favorite, normalizedPage)
            if (existing != null) {
                deleteImageFavorite(existing.id)
                false
            } else {
                upsertImageFavorite(favorite, normalizedPage)
                true
            }
        }
    }

    private suspend fun findImageFavorite(favorite: ImageFavorite, pageIndex: Int) =
        transactionRunner.read(Select.Image, favorite.siteId.value, favorite.mediaId, pageIndex, native = { image(it) }) {
            checkNotNull(imageFavoriteDao).getByMediaAndPage(favorite.siteId.value, favorite.mediaId, pageIndex)
        }

    private suspend fun upsertImageFavorite(
        favorite: ImageFavorite,
        pageIndex: Int,
        existingId: String? = null,
    ): ImageFavorite {
        if (existingId == null && countImages() >= maxImageFavorites) {
            throw ImageFavoriteLimitReachedException(maxImageFavorites)
        }
        val prepared = favorite.copy(
            id = existingId ?: newImageFavoriteId(favorite.id),
            pageIndex = pageIndex,
            addedAt = favorite.addedAt.takeIf { it > 0L } ?: clock(),
        )
        val row = prepared.toEntity()
        transactionRunner.write(
            Change.SaveImage, row.id, row.siteId, row.mediaId, row.mediaTitle, row.pageUrl, row.imageUrl,
            row.pageIndex, row.addedAt,
        ) ?: checkNotNull(imageFavoriteDao).upsert(row)
        return prepared
    }

    private suspend fun countImages() =
        transactionRunner.read(Select.ImageCount, native = { imageCount(it) }) { checkNotNull(imageFavoriteDao).count() }

    private suspend fun newImageFavoriteId(id: String): String {
        val requestedId = id.trim()
        if (requestedId.isNotEmpty()) {
            val taken = transactionRunner.read(Select.ImageIdExists, requestedId, native = { exists(it) }) {
                checkNotNull(imageFavoriteDao).existsById(requestedId)
            }
            if (!taken) return requestedId
        }
        return UUID.randomUUID().toString()
    }

    suspend fun deleteImageFavorite(id: String) {
        transactionRunner.write(Change.DeleteImage, id) ?: checkNotNull(imageFavoriteDao).deleteById(id)
    }

    suspend fun clearImageFavorites(): Unit = transactionRunner {
        val policy = privateLibrary?.policyForBulkMutation()
        if (policy == null || policy.revealPrivate || !policy.hasPrivateData) {
            transactionRunner.write(Change.DeleteAllImages) ?: checkNotNull(imageFavoriteDao).deleteAll()
        } else {
            val hidden = policy.hiddenSiteIds.map { it.value }.toTypedArray()
            val rows = transactionRunner.read(Select.VisibleImageKeys, *hidden, native = { imageIdentities(it) }) {
                checkNotNull(imageFavoriteDao).getAll().map { ImageIdentity(it.id, it.siteId, it.mediaId) }
            }.filter { policy.allowsMedia(SiteId.of(it.siteId), it.mediaId) }
            transactionRunner.writeBatch(Change.DeleteImage, rows.map { arrayOf(it.id) })
                ?: rows.forEach { checkNotNull(imageFavoriteDao).deleteById(it.id) }
        }
    }

    companion object {
        const val MAX_TIME_BOOKMARK_LABEL_LENGTH: Int = 500
        const val MAX_TIME_BOOKMARK_GROUP_LENGTH: Int = 80
    }
}
