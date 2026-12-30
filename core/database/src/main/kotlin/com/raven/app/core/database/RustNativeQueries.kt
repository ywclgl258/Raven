package com.raven.app.core.database

import com.raven.app.core.database.dao.DownloadCatalogRow
import com.raven.app.core.database.dao.DownloadOrganizationRow
import com.raven.app.core.database.dao.PrivateLibraryIdentity
import com.raven.app.core.database.entity.BackupRestoreJournalEntity
import com.raven.app.core.database.entity.BlockedTermEntity
import com.raven.app.core.database.entity.BrowsePositionEntity
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.database.entity.FavoriteEntity
import com.raven.app.core.database.entity.FavoriteFolderEntity
import com.raven.app.core.database.entity.FavoriteFolderItemEntity
import com.raven.app.core.database.entity.ImageFavoriteEntity
import com.raven.app.core.database.entity.LocalMediaMetadataEntity
import com.raven.app.core.database.entity.MediaAuthorOverrideEntity
import com.raven.app.core.database.entity.MediaLikeEntity
import com.raven.app.core.database.entity.MediaTagCacheEntity
import com.raven.app.core.database.entity.MediaTagOverrideEntity
import com.raven.app.core.database.entity.NovelAnnotationEntity
import com.raven.app.core.database.entity.NovelPreferencesEntity
import com.raven.app.core.database.entity.PageBookmarkEntity
import com.raven.app.core.database.entity.PlaybackPreferencesEntity
import com.raven.app.core.database.entity.ReaderPreferencesEntity
import com.raven.app.core.database.entity.ReadingProgressEntity
import com.raven.app.core.database.entity.ReadingSessionEntity
import com.raven.app.core.database.entity.SavedSearchEntity
import com.raven.app.core.database.entity.SearchHistoryEntity
import com.raven.app.core.database.entity.SeriesFollowEntity
import com.raven.app.core.database.entity.SeriesSkipRuleEntity
import com.raven.app.core.database.entity.ShelfEntity
import com.raven.app.core.database.entity.ShelfItemEntity
import com.raven.app.core.database.entity.SmartShelfEntity
import com.raven.app.core.database.entity.TagSubscriptionEntity
import com.raven.app.core.database.entity.TagTranslationEntity
import com.raven.app.core.database.entity.TimeBookmarkEntity
import com.raven.app.core.database.entity.UpdateInboxEntity
import com.raven.app.core.database.entity.WatchProgressEntity
import com.raven.app.core.database.model.SmartShelfEntry
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow

/** SQL supplied by Rust with positional parameters in their original Kotlin types. */
internal class RustSqlQuery(
    val sql: String,
    val args: Array<out Any?>,
)

/** Maps Rust SQLite results and subscribes to tables changed by committed transactions. */
internal class RustNativeQueries(
    private val runner: RustConnectionTransactionRunner,
) {
    private suspend fun rows(query: RustSqlQuery): List<List<Any?>> {
        val params = normalizeSqlArgs(query.args)
        return runner.readLocked { connection -> connection.query(query.sql, params) }
    }

    // The union of two valid backups can exceed one JNI frame. Hold one read
    // lock and decode each page directly into entities, including during replay.
    private suspend fun <T> snapshotRows(query: RustSqlQuery, map: (List<Any?>) -> T): List<T> {
        val params = normalizeSqlArgs(query.args)
        return runner.readLockedSuspend { connection ->
            buildList {
                do {
                    currentCoroutineContext().ensureActive()
                    val (more, batch) = connection.queryPage(query.sql, params, size, map)
                    check(!more || batch.isNotEmpty()) { "Empty SQLite continuation page" }
                    addAll(batch)
                } while (more)
            }
        }
    }

    private fun <T> observe(vararg tables: String, map: (List<List<Any?>>) -> T, query: RustSqlQuery): Flow<T> =
        runner.observeTables(tables.toSet()) { map(rows(query)) }

    // All continuation pages share the runner lock. A cancelled collector cannot
    // publish a partial catalog or leave a native cursor behind.
    suspend fun smartCatalog(policy: PrivateLibraryVisibility?): List<SmartShelfEntry> {
        if (policy?.restoring == true) return emptyList()
        return runner.readLockedSuspend { connection ->
            buildList {
                do {
                    currentCoroutineContext().ensureActive()
                    val (more, batch) = connection.catalogPage(size, policy)
                    check(!more || batch.isNotEmpty()) { "Empty smart catalog continuation page" }
                    addAll(batch)
                } while (more)
            }
        }
    }

    suspend fun watch(query: RustSqlQuery): WatchProgressEntity? =
        rows(query).firstOrNull()?.toWatchProgress()

    fun observeWatch(query: RustSqlQuery): Flow<WatchProgressEntity?> =
        observe("watch_progress", map = { it.firstOrNull()?.toWatchProgress() }, query = query)

    fun watches(query: RustSqlQuery): Flow<List<WatchProgressEntity>> =
        observe("watch_progress", map = { r -> r.map { it.toWatchProgress() } }, query = query)

    fun visibleWatches(query: RustSqlQuery): Flow<List<WatchProgressEntity>> =
        observe(
            "watch_progress", "reading_progress", "shelves", "shelf_items",
            map = { r -> r.map { it.toWatchProgress() } },
            query = query,
        )

    suspend fun reading(query: RustSqlQuery): ReadingProgressEntity? =
        rows(query).firstOrNull()?.toReadingProgress()

    fun observeReading(query: RustSqlQuery): Flow<ReadingProgressEntity?> =
        observe("reading_progress", map = { it.firstOrNull()?.toReadingProgress() }, query = query)

    fun readings(query: RustSqlQuery): Flow<List<ReadingProgressEntity>> =
        observe("reading_progress", map = { r -> r.map { it.toReadingProgress() } }, query = query)

    fun visibleReadings(query: RustSqlQuery): Flow<List<ReadingProgressEntity>> =
        observe(
            "reading_progress", "shelves", "shelf_items",
            map = { r -> r.map { it.toReadingProgress() } },
            query = query,
        )

    fun favorites(query: RustSqlQuery): Flow<List<FavoriteEntity>> =
        observe("favorites", map = { r -> r.map { it.toFavorite() } }, query = query)

    fun isFavorite(query: RustSqlQuery): Flow<Boolean> =
        observe("favorites", map = { r -> r.firstOrNull()?.firstOrNull()?.asBool() == true }, query = query)

    suspend fun exists(query: RustSqlQuery): Boolean =
        rows(query).firstOrNull()?.firstOrNull()?.asBool() == true

    fun likes(query: RustSqlQuery): Flow<List<MediaLikeEntity>> =
        observe("media_likes", map = { r -> r.map { it.toMediaLike() } }, query = query)

    fun isLiked(query: RustSqlQuery): Flow<Boolean> =
        observe("media_likes", map = { r -> r.firstOrNull()?.firstOrNull()?.asBool() == true }, query = query)

    suspend fun allLikes(query: RustSqlQuery): List<MediaLikeEntity> =
        rows(query).map { it.toMediaLike() }

    fun positions(query: RustSqlQuery): Flow<List<BrowsePositionEntity>> =
        observe("browse_positions", map = { r -> r.map { it.toBrowsePosition() } }, query = query)

    fun observePosition(query: RustSqlQuery): Flow<BrowsePositionEntity?> =
        observe("browse_positions", map = { it.firstOrNull()?.toBrowsePosition() }, query = query)

    suspend fun position(query: RustSqlQuery): BrowsePositionEntity? =
        rows(query).firstOrNull()?.toBrowsePosition()

    fun searches(query: RustSqlQuery): Flow<List<SearchHistoryEntity>> =
        observe("search_history", map = { r -> r.map { it.toSearchHistory() } }, query = query)

    fun observeDownloads(query: RustSqlQuery): Flow<List<DownloadItemEntity>> =
        observe("download_items", map = { r -> r.map { it.toDownloadItem() } }, query = query)

    fun observeDownload(query: RustSqlQuery): Flow<DownloadItemEntity?> =
        observe("download_items", map = { it.firstOrNull()?.toDownloadItem() }, query = query)

    fun completedCount(query: RustSqlQuery): Flow<Int> =
        observe("download_items", map = { r -> (r.firstOrNull()?.firstOrNull() as? Number)?.toInt() ?: 0 }, query = query)

    suspend fun download(query: RustSqlQuery): DownloadItemEntity? =
        rows(query).firstOrNull()?.toDownloadItem()

    suspend fun downloads(query: RustSqlQuery): List<DownloadItemEntity> =
        rows(query).map { it.toDownloadItem() }

    suspend fun galleryQueue(query: RustSqlQuery): List<GalleryQueueRow> =
        rows(query).map { it.toGalleryQueueRow() }

    suspend fun galleryPriorityOrder(query: RustSqlQuery): List<GalleryPriorityRow> =
        rows(query).map { it.toGalleryPriorityRow() }

    suspend fun organization(query: RustSqlQuery): DownloadOrganizationRow =
        rows(query).first().toDownloadOrganizationRow()

    fun observeTags(query: RustSqlQuery): Flow<List<MediaTagCacheEntity>> =
        observe("media_tag_cache", map = { r -> r.map { it.toMediaTagCache() } }, query = query)

    suspend fun tags(query: RustSqlQuery): List<MediaTagCacheEntity> =
        rows(query).map { it.toMediaTagCache() }

    suspend fun tag(query: RustSqlQuery): MediaTagCacheEntity? =
        rows(query).firstOrNull()?.toMediaTagCache()

    suspend fun eventKeys(query: RustSqlQuery): List<String> =
        rows(query).map { it[0] as String }

    suspend fun eventCount(query: RustSqlQuery): Int =
        (rows(query).firstOrNull()?.firstOrNull() as? Number)?.toInt() ?: 0

    fun shelves(query: RustSqlQuery): Flow<List<ShelfEntity>> =
        observe("shelves", map = { r -> r.map { it.toShelf() } }, query = query)

    fun observeShelf(query: RustSqlQuery): Flow<ShelfEntity?> =
        observe("shelves", map = { it.firstOrNull()?.toShelf() }, query = query)

    suspend fun shelf(query: RustSqlQuery): ShelfEntity? =
        rows(query).firstOrNull()?.toShelf()

    fun observeItems(query: RustSqlQuery): Flow<List<ShelfItemEntity>> =
        observe("shelf_items", map = { r -> r.map { it.toShelfItem() } }, query = query)

    suspend fun shelfItems(query: RustSqlQuery): List<ShelfItemEntity> =
        rows(query).map { it.toShelfItem() }

    fun containingShelves(query: RustSqlQuery): Flow<List<String>> =
        observe("shelf_items", map = { r -> r.map { it[0] as String } }, query = query)

    fun smartShelves(query: RustSqlQuery): Flow<List<SmartShelfEntity>> =
        observe("smart_shelves", map = { r -> r.map { it.toSmartShelf() } }, query = query)

    fun observeSmartShelf(query: RustSqlQuery): Flow<SmartShelfEntity?> =
        observe("smart_shelves", map = { it.firstOrNull()?.toSmartShelf() }, query = query)

    fun catalogDownloads(query: RustSqlQuery): Flow<List<DownloadCatalogRow>> =
        observe("download_items", map = { r -> r.map { it.toDownloadCatalogRow() } }, query = query)

    fun pages(query: RustSqlQuery): Flow<List<PageBookmarkEntity>> =
        observe("page_bookmarks", map = { r -> r.map { it.toPageBookmark() } }, query = query)

    suspend fun page(query: RustSqlQuery): PageBookmarkEntity? =
        rows(query).firstOrNull()?.toPageBookmark()

    fun times(query: RustSqlQuery): Flow<List<TimeBookmarkEntity>> =
        observe("time_bookmarks", map = { r -> r.map { it.toTimeBookmark() } }, query = query)

    suspend fun time(query: RustSqlQuery): TimeBookmarkEntity? =
        rows(query).firstOrNull()?.toTimeBookmark()

    fun images(query: RustSqlQuery): Flow<List<ImageFavoriteEntity>> =
        observe("image_favorites", map = { r -> r.map { it.toImageFavorite() } }, query = query)

    suspend fun image(query: RustSqlQuery): ImageFavoriteEntity? =
        rows(query).firstOrNull()?.toImageFavorite()

    suspend fun imageCount(query: RustSqlQuery): Int =
        (rows(query).firstOrNull()?.firstOrNull() as? Number)?.toInt() ?: 0

    fun imageExists(query: RustSqlQuery): Flow<Boolean> =
        observe("image_favorites", map = { r -> r.firstOrNull()?.firstOrNull()?.asBool() == true }, query = query)

    fun inbox(query: RustSqlQuery): Flow<List<UpdateInboxEntity>> =
        observe("update_inbox", map = { r -> r.map { it.toUpdateInbox() } }, query = query)

    fun unread(query: RustSqlQuery): Flow<Int> =
        observe("update_inbox", map = { r -> (r.firstOrNull()?.firstOrNull() as? Number)?.toInt() ?: 0 }, query = query)

    fun visibleUnread(query: RustSqlQuery): Flow<Int> =
        observe(
            "update_inbox", "reading_progress", "shelves", "shelf_items",
            map = { r -> (r.firstOrNull()?.firstOrNull() as? Number)?.toInt() ?: 0 },
            query = query,
        )

    suspend fun entryKeys(query: RustSqlQuery): List<String> =
        rows(query).map { it[0] as String }

    fun subscriptions(query: RustSqlQuery): Flow<List<TagSubscriptionEntity>> =
        observe("tag_subscriptions", map = { r -> r.map { it.toTagSubscription() } }, query = query)

    fun subscribed(query: RustSqlQuery): Flow<Boolean> =
        observe("tag_subscriptions", map = { r -> r.firstOrNull()?.firstOrNull()?.asBool() == true }, query = query)

    suspend fun siteSubscriptions(query: RustSqlQuery): List<TagSubscriptionEntity> =
        rows(query).map { it.toTagSubscription() }

    suspend fun subscription(query: RustSqlQuery): TagSubscriptionEntity? =
        rows(query).firstOrNull()?.toTagSubscription()

    suspend fun maxOrder(query: RustSqlQuery): Int? =
        (rows(query).firstOrNull()?.firstOrNull() as? Number)?.toInt()

    fun savedSearches(query: RustSqlQuery): Flow<List<SavedSearchEntity>> =
        observe("saved_searches", map = { r -> r.map { it.toSavedSearch() } }, query = query)

    fun observeSearch(query: RustSqlQuery): Flow<SavedSearchEntity?> =
        observe("saved_searches", map = { it.firstOrNull()?.toSavedSearch() }, query = query)

    suspend fun savedSearch(query: RustSqlQuery): SavedSearchEntity? =
        rows(query).firstOrNull()?.toSavedSearch()

    fun series(query: RustSqlQuery): Flow<List<SeriesFollowEntity>> =
        observe("series_follows", map = { r -> r.map { it.toSeriesFollow() } }, query = query)

    suspend fun follow(query: RustSqlQuery): SeriesFollowEntity? =
        rows(query).firstOrNull()?.toSeriesFollow()

    suspend fun loadWatchProgress(query: RustSqlQuery): List<WatchProgressEntity> =
        snapshotRows(query) { it.toWatchProgress() }

    suspend fun loadReadingProgress(query: RustSqlQuery): List<ReadingProgressEntity> =
        snapshotRows(query) { it.toReadingProgress() }

    suspend fun loadFavorite(query: RustSqlQuery): List<FavoriteEntity> =
        snapshotRows(query) { it.toFavorite() }

    suspend fun favoriteIdentities(query: RustSqlQuery): List<FavoriteIdentity> =
        rows(query).map { it.toFavoriteIdentity() }

    suspend fun progressIdentities(query: RustSqlQuery): List<ProgressIdentity> =
        rows(query).map { it.toProgressIdentity() }

    suspend fun imageIdentities(query: RustSqlQuery): List<ImageIdentity> =
        rows(query).map { it.toImageIdentity() }

    suspend fun loadShelf(query: RustSqlQuery): List<ShelfEntity> =
        snapshotRows(query) { it.toShelf() }

    suspend fun loadShelfItem(query: RustSqlQuery): List<ShelfItemEntity> =
        snapshotRows(query) { it.toShelfItem() }

    suspend fun loadSmartShelf(query: RustSqlQuery): List<SmartShelfEntity> =
        snapshotRows(query) { it.toSmartShelf() }

    suspend fun loadPageBookmark(query: RustSqlQuery): List<PageBookmarkEntity> =
        snapshotRows(query) { it.toPageBookmark() }

    suspend fun loadTimeBookmark(query: RustSqlQuery): List<TimeBookmarkEntity> =
        snapshotRows(query) { it.toTimeBookmark() }

    suspend fun loadImageFavorite(query: RustSqlQuery): List<ImageFavoriteEntity> =
        snapshotRows(query) { it.toImageFavorite() }

    suspend fun loadTagSubscription(query: RustSqlQuery): List<TagSubscriptionEntity> =
        snapshotRows(query) { it.toTagSubscription() }

    suspend fun loadSeriesFollow(query: RustSqlQuery): List<SeriesFollowEntity> =
        snapshotRows(query) { it.toSeriesFollow() }

    suspend fun loadSavedSearch(query: RustSqlQuery): List<SavedSearchEntity> =
        snapshotRows(query) { it.toSavedSearch() }

    suspend fun loadUpdateInbox(query: RustSqlQuery): List<UpdateInboxEntity> =
        snapshotRows(query) { it.toUpdateInbox() }

    suspend fun loadBlockedTerm(query: RustSqlQuery): List<BlockedTermEntity> =
        snapshotRows(query) { it.toBlockedTerm() }

    suspend fun loadSearchHistory(query: RustSqlQuery): List<SearchHistoryEntity> =
        snapshotRows(query) { it.toSearchHistory() }

    suspend fun loadPlaybackPreferences(query: RustSqlQuery): List<PlaybackPreferencesEntity> =
        snapshotRows(query) { it.toPlaybackPreferences() }

    suspend fun loadReaderPreferences(query: RustSqlQuery): List<ReaderPreferencesEntity> =
        snapshotRows(query) { it.toReaderPreferences() }

    suspend fun loadTagTranslation(query: RustSqlQuery): List<TagTranslationEntity> =
        snapshotRows(query) { it.toTagTranslation() }

    suspend fun loadNovelAnnotation(query: RustSqlQuery): List<NovelAnnotationEntity> =
        snapshotRows(query) { it.toNovelAnnotation() }

    suspend fun loadReadingSession(query: RustSqlQuery): List<ReadingSessionEntity> =
        snapshotRows(query) { it.toReadingSession() }

    fun playback(query: RustSqlQuery): Flow<PlaybackPreferencesEntity?> =
        observe("playback_preferences", map = { it.firstOrNull()?.toPlaybackPreferences() }, query = query)

    fun observeReader(query: RustSqlQuery): Flow<ReaderPreferencesEntity?> =
        observe("reader_preferences", map = { it.firstOrNull()?.toReaderPreferences() }, query = query)

    suspend fun reader(query: RustSqlQuery): ReaderPreferencesEntity? =
        rows(query).firstOrNull()?.toReaderPreferences()

    fun annotations(query: RustSqlQuery): Flow<List<NovelAnnotationEntity>> =
        observe("novel_annotations", map = { r -> r.map { it.toNovelAnnotation() } }, query = query)

    suspend fun journal(query: RustSqlQuery): BackupRestoreJournalEntity? =
        rows(query).firstOrNull()?.toBackupRestoreJournal()

    suspend fun novel(query: RustSqlQuery): NovelPreferencesEntity? =
        rows(query).firstOrNull()?.toNovelPreferences()

    suspend fun novels(query: RustSqlQuery): List<NovelPreferencesEntity> =
        rows(query).map { it.toNovelPreferences() }

    fun observeNovel(query: RustSqlQuery): Flow<NovelPreferencesEntity?> =
        observe("novel_preferences", map = { it.firstOrNull()?.toNovelPreferences() }, query = query)

    fun folders(query: RustSqlQuery): Flow<List<FavoriteFolderEntity>> =
        observe("favorite_folders", map = { r -> r.map { it.toFavoriteFolder() } }, query = query)

    fun memberships(query: RustSqlQuery): Flow<List<FavoriteFolderItemEntity>> =
        observe("favorite_folder_items", map = { r -> r.map { it.toFavoriteFolderItem() } }, query = query)

    suspend fun loadMemberships(query: RustSqlQuery): List<FavoriteFolderItemEntity> =
        snapshotRows(query) { it.toFavoriteFolderItem() }

    suspend fun nextFolderPosition(query: RustSqlQuery): Int =
        (rows(query).firstOrNull()?.firstOrNull() as? Number)?.toInt() ?: 0

    fun tagOverrides(query: RustSqlQuery): Flow<List<MediaTagOverrideEntity>> =
        observe("media_tag_overrides", map = { r -> r.map { it.toMediaTagOverride() } }, query = query)

    suspend fun tagOverride(query: RustSqlQuery): MediaTagOverrideEntity? =
        rows(query).firstOrNull()?.toMediaTagOverride()

    fun authorOverrides(query: RustSqlQuery): Flow<List<MediaAuthorOverrideEntity>> =
        observe("media_author_overrides", map = { r -> r.map { it.toMediaAuthorOverride() } }, query = query)

    suspend fun authorOverride(query: RustSqlQuery): MediaAuthorOverrideEntity? =
        rows(query).firstOrNull()?.toMediaAuthorOverride()

    fun observeRule(query: RustSqlQuery): Flow<SeriesSkipRuleEntity?> =
        observe("series_skip_rules", map = { it.firstOrNull()?.toSeriesSkipRule() }, query = query)

    suspend fun rule(query: RustSqlQuery): SeriesSkipRuleEntity? =
        rows(query).firstOrNull()?.toSeriesSkipRule()

    fun rules(query: RustSqlQuery): Flow<List<SeriesSkipRuleEntity>> =
        observe("series_skip_rules", map = { r -> r.map { it.toSeriesSkipRule() } }, query = query)

    fun translationCount(query: RustSqlQuery): Flow<Int> =
        observe("tag_translations", map = { r -> (r.firstOrNull()?.firstOrNull() as? Number)?.toInt() ?: 0 }, query = query)

    fun translations(query: RustSqlQuery): Flow<List<TagTranslationEntity>> =
        runner.observeTables(setOf("tag_translations")) { loadTagTranslation(query) }

    fun observeLocal(query: RustSqlQuery): Flow<LocalMediaMetadataEntity?> =
        observe("local_media_metadata", map = { it.firstOrNull()?.toLocalMediaMetadata() }, query = query)

    suspend fun local(query: RustSqlQuery): LocalMediaMetadataEntity? =
        rows(query).firstOrNull()?.toLocalMediaMetadata()

    suspend fun locals(query: RustSqlQuery): List<LocalMediaMetadataEntity> =
        rows(query).map { it.toLocalMediaMetadata() }

    suspend fun localBookShelves(query: RustSqlQuery): List<String> =
        rows(query).map { it[0] as String }

    fun pendingRestore(query: RustSqlQuery): Flow<String?> =
        observe("backup_restore_journal", map = { it.firstOrNull()?.firstOrNull() as String? }, query = query)

    suspend fun restoreId(query: RustSqlQuery): String? =
        rows(query).firstOrNull()?.firstOrNull() as String?

    fun observeHidden(query: RustSqlQuery): Flow<List<PrivateLibraryIdentity>> =
        observe(
            "shelves", "shelf_items", "reading_progress",
            map = { r -> r.map { it.toPrivateLibraryIdentity() } },
            query = query,
        )

    suspend fun hidden(query: RustSqlQuery): List<PrivateLibraryIdentity> =
        rows(query).map { it.toPrivateLibraryIdentity() }

    fun summaryItems(query: RustSqlQuery): Flow<List<ShelfSummaryItem>> =
        observe("shelf_items", map = { r -> r.map { it.toShelfSummaryItem() } }, query = query)

    private fun Any.asBool(): Boolean = (this as Number).toLong() != 0L
}
