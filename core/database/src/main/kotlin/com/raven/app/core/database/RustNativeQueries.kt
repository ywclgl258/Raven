package com.raven.app.core.database

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteProgram
import androidx.sqlite.db.SupportSQLiteQuery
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow

/** Carries raw SQL and bind arguments directly to [RustNativeQueries] without losing types. */
internal class RustSqlQuery(
    override val sql: String,
    val args: Array<out Any?>,
) : SupportSQLiteQuery {
    override val argCount: Int get() = args.size

    override fun bindTo(statement: SupportSQLiteProgram) {
        SimpleSQLiteQuery(sql, args).bindTo(statement)
    }
}

/**
 * Executes every [NativeQueries] SELECT directly against the Rust-owned [NativeSqliteConnection]
 * and drives reactive [Flow] queries from [RustConnectionTransactionRunner]'s invalidation bus.
 */
internal class RustNativeQueries(
    private val runner: RustConnectionTransactionRunner,
) : NativeQueries {

    private suspend fun rows(query: SupportSQLiteQuery): List<List<Any?>> {
        val rustQuery = query as? RustSqlQuery
            ?: error("RustNativeQueries requires RustSqlQuery, got ${query::class.simpleName}")
        val params = normalizeSqlArgs(rustQuery.args)
        return runner.readLocked { connection -> connection.query(rustQuery.sql, params) }
    }

    // The union of two valid backups can exceed one JNI frame. Hold one read
    // lock and decode each page directly into entities, including during replay.
    private suspend fun <T> snapshotRows(query: SupportSQLiteQuery, map: (List<Any?>) -> T): List<T> {
        require(query is RustSqlQuery)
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

    private fun <T> observe(vararg tables: String, map: (List<List<Any?>>) -> T, query: SupportSQLiteQuery): Flow<T> =
        runner.observeTables(tables.toSet()) { map(rows(query)) }

    override suspend fun watch(query: SupportSQLiteQuery): WatchProgressEntity? =
        rows(query).firstOrNull()?.toWatchProgress()

    override fun observeWatch(query: SupportSQLiteQuery): Flow<WatchProgressEntity?> =
        observe("watch_progress", map = { it.firstOrNull()?.toWatchProgress() }, query = query)

    override fun watches(query: SupportSQLiteQuery): Flow<List<WatchProgressEntity>> =
        observe("watch_progress", map = { r -> r.map { it.toWatchProgress() } }, query = query)

    override fun visibleWatches(query: SupportSQLiteQuery): Flow<List<WatchProgressEntity>> =
        observe(
            "watch_progress", "reading_progress", "shelves", "shelf_items",
            map = { r -> r.map { it.toWatchProgress() } },
            query = query,
        )

    override suspend fun reading(query: SupportSQLiteQuery): ReadingProgressEntity? =
        rows(query).firstOrNull()?.toReadingProgress()

    override fun observeReading(query: SupportSQLiteQuery): Flow<ReadingProgressEntity?> =
        observe("reading_progress", map = { it.firstOrNull()?.toReadingProgress() }, query = query)

    override fun readings(query: SupportSQLiteQuery): Flow<List<ReadingProgressEntity>> =
        observe("reading_progress", map = { r -> r.map { it.toReadingProgress() } }, query = query)

    override fun visibleReadings(query: SupportSQLiteQuery): Flow<List<ReadingProgressEntity>> =
        observe(
            "reading_progress", "shelves", "shelf_items",
            map = { r -> r.map { it.toReadingProgress() } },
            query = query,
        )

    override fun favorites(query: SupportSQLiteQuery): Flow<List<FavoriteEntity>> =
        observe("favorites", map = { r -> r.map { it.toFavorite() } }, query = query)

    override fun isFavorite(query: SupportSQLiteQuery): Flow<Boolean> =
        observe("favorites", map = { r -> r.firstOrNull()?.firstOrNull()?.asBool() == true }, query = query)

    override suspend fun exists(query: SupportSQLiteQuery): Boolean =
        rows(query).firstOrNull()?.firstOrNull()?.asBool() == true

    override fun likes(query: SupportSQLiteQuery): Flow<List<MediaLikeEntity>> =
        observe("media_likes", map = { r -> r.map { it.toMediaLike() } }, query = query)

    override fun isLiked(query: SupportSQLiteQuery): Flow<Boolean> =
        observe("media_likes", map = { r -> r.firstOrNull()?.firstOrNull()?.asBool() == true }, query = query)

    override suspend fun allLikes(query: SupportSQLiteQuery): List<MediaLikeEntity> =
        rows(query).map { it.toMediaLike() }

    override fun positions(query: SupportSQLiteQuery): Flow<List<BrowsePositionEntity>> =
        observe("browse_positions", map = { r -> r.map { it.toBrowsePosition() } }, query = query)

    override fun observePosition(query: SupportSQLiteQuery): Flow<BrowsePositionEntity?> =
        observe("browse_positions", map = { it.firstOrNull()?.toBrowsePosition() }, query = query)

    override suspend fun position(query: SupportSQLiteQuery): BrowsePositionEntity? =
        rows(query).firstOrNull()?.toBrowsePosition()

    override fun searches(query: SupportSQLiteQuery): Flow<List<SearchHistoryEntity>> =
        observe("search_history", map = { r -> r.map { it.toSearchHistory() } }, query = query)

    override fun observeDownloads(query: SupportSQLiteQuery): Flow<List<DownloadItemEntity>> =
        observe("download_items", map = { r -> r.map { it.toDownloadItem() } }, query = query)

    override fun observeDownload(query: SupportSQLiteQuery): Flow<DownloadItemEntity?> =
        observe("download_items", map = { it.firstOrNull()?.toDownloadItem() }, query = query)

    override fun completedCount(query: SupportSQLiteQuery): Flow<Int> =
        observe("download_items", map = { r -> (r.firstOrNull()?.firstOrNull() as? Number)?.toInt() ?: 0 }, query = query)

    override suspend fun download(query: SupportSQLiteQuery): DownloadItemEntity? =
        rows(query).firstOrNull()?.toDownloadItem()

    override suspend fun downloads(query: SupportSQLiteQuery): List<DownloadItemEntity> =
        rows(query).map { it.toDownloadItem() }

    override suspend fun galleryQueue(query: SupportSQLiteQuery): List<GalleryQueueRow> =
        rows(query).map { it.toGalleryQueueRow() }

    override suspend fun galleryPriorityOrder(query: SupportSQLiteQuery): List<GalleryPriorityRow> =
        rows(query).map { it.toGalleryPriorityRow() }

    override suspend fun organization(query: SupportSQLiteQuery): DownloadOrganizationRow =
        rows(query).first().toDownloadOrganizationRow()

    override fun observeTags(query: SupportSQLiteQuery): Flow<List<MediaTagCacheEntity>> =
        observe("media_tag_cache", map = { r -> r.map { it.toMediaTagCache() } }, query = query)

    override suspend fun tags(query: SupportSQLiteQuery): List<MediaTagCacheEntity> =
        rows(query).map { it.toMediaTagCache() }

    override suspend fun tag(query: SupportSQLiteQuery): MediaTagCacheEntity? =
        rows(query).firstOrNull()?.toMediaTagCache()

    override suspend fun eventKeys(query: SupportSQLiteQuery): List<String> =
        rows(query).map { it[0] as String }

    override suspend fun eventCount(query: SupportSQLiteQuery): Int =
        (rows(query).firstOrNull()?.firstOrNull() as? Number)?.toInt() ?: 0

    override fun shelves(query: SupportSQLiteQuery): Flow<List<ShelfEntity>> =
        observe("shelves", map = { r -> r.map { it.toShelf() } }, query = query)

    override fun observeShelf(query: SupportSQLiteQuery): Flow<ShelfEntity?> =
        observe("shelves", map = { it.firstOrNull()?.toShelf() }, query = query)

    override suspend fun shelf(query: SupportSQLiteQuery): ShelfEntity? =
        rows(query).firstOrNull()?.toShelf()

    override fun observeItems(query: SupportSQLiteQuery): Flow<List<ShelfItemEntity>> =
        observe("shelf_items", map = { r -> r.map { it.toShelfItem() } }, query = query)

    override suspend fun shelfItems(query: SupportSQLiteQuery): List<ShelfItemEntity> =
        rows(query).map { it.toShelfItem() }

    override fun containingShelves(query: SupportSQLiteQuery): Flow<List<String>> =
        observe("shelf_items", map = { r -> r.map { it[0] as String } }, query = query)

    override fun smartShelves(query: SupportSQLiteQuery): Flow<List<SmartShelfEntity>> =
        observe("smart_shelves", map = { r -> r.map { it.toSmartShelf() } }, query = query)

    override fun observeSmartShelf(query: SupportSQLiteQuery): Flow<SmartShelfEntity?> =
        observe("smart_shelves", map = { it.firstOrNull()?.toSmartShelf() }, query = query)

    override fun catalogDownloads(query: SupportSQLiteQuery): Flow<List<DownloadCatalogRow>> =
        observe("download_items", map = { r -> r.map { it.toDownloadCatalogRow() } }, query = query)

    override fun pages(query: SupportSQLiteQuery): Flow<List<PageBookmarkEntity>> =
        observe("page_bookmarks", map = { r -> r.map { it.toPageBookmark() } }, query = query)

    override suspend fun page(query: SupportSQLiteQuery): PageBookmarkEntity? =
        rows(query).firstOrNull()?.toPageBookmark()

    override fun times(query: SupportSQLiteQuery): Flow<List<TimeBookmarkEntity>> =
        observe("time_bookmarks", map = { r -> r.map { it.toTimeBookmark() } }, query = query)

    override suspend fun time(query: SupportSQLiteQuery): TimeBookmarkEntity? =
        rows(query).firstOrNull()?.toTimeBookmark()

    override fun images(query: SupportSQLiteQuery): Flow<List<ImageFavoriteEntity>> =
        observe("image_favorites", map = { r -> r.map { it.toImageFavorite() } }, query = query)

    override suspend fun image(query: SupportSQLiteQuery): ImageFavoriteEntity? =
        rows(query).firstOrNull()?.toImageFavorite()

    override suspend fun imageCount(query: SupportSQLiteQuery): Int =
        (rows(query).firstOrNull()?.firstOrNull() as? Number)?.toInt() ?: 0

    override fun imageExists(query: SupportSQLiteQuery): Flow<Boolean> =
        observe("image_favorites", map = { r -> r.firstOrNull()?.firstOrNull()?.asBool() == true }, query = query)

    override fun inbox(query: SupportSQLiteQuery): Flow<List<UpdateInboxEntity>> =
        observe("update_inbox", map = { r -> r.map { it.toUpdateInbox() } }, query = query)

    override fun unread(query: SupportSQLiteQuery): Flow<Int> =
        observe("update_inbox", map = { r -> (r.firstOrNull()?.firstOrNull() as? Number)?.toInt() ?: 0 }, query = query)

    override fun visibleUnread(query: SupportSQLiteQuery): Flow<Int> =
        observe(
            "update_inbox", "reading_progress", "shelves", "shelf_items",
            map = { r -> (r.firstOrNull()?.firstOrNull() as? Number)?.toInt() ?: 0 },
            query = query,
        )

    override suspend fun entryKeys(query: SupportSQLiteQuery): List<String> =
        rows(query).map { it[0] as String }

    override fun subscriptions(query: SupportSQLiteQuery): Flow<List<TagSubscriptionEntity>> =
        observe("tag_subscriptions", map = { r -> r.map { it.toTagSubscription() } }, query = query)

    override fun subscribed(query: SupportSQLiteQuery): Flow<Boolean> =
        observe("tag_subscriptions", map = { r -> r.firstOrNull()?.firstOrNull()?.asBool() == true }, query = query)

    override suspend fun siteSubscriptions(query: SupportSQLiteQuery): List<TagSubscriptionEntity> =
        rows(query).map { it.toTagSubscription() }

    override suspend fun subscription(query: SupportSQLiteQuery): TagSubscriptionEntity? =
        rows(query).firstOrNull()?.toTagSubscription()

    override suspend fun maxOrder(query: SupportSQLiteQuery): Int? =
        (rows(query).firstOrNull()?.firstOrNull() as? Number)?.toInt()

    override fun savedSearches(query: SupportSQLiteQuery): Flow<List<SavedSearchEntity>> =
        observe("saved_searches", map = { r -> r.map { it.toSavedSearch() } }, query = query)

    override fun observeSearch(query: SupportSQLiteQuery): Flow<SavedSearchEntity?> =
        observe("saved_searches", map = { it.firstOrNull()?.toSavedSearch() }, query = query)

    override suspend fun savedSearch(query: SupportSQLiteQuery): SavedSearchEntity? =
        rows(query).firstOrNull()?.toSavedSearch()

    override fun series(query: SupportSQLiteQuery): Flow<List<SeriesFollowEntity>> =
        observe("series_follows", map = { r -> r.map { it.toSeriesFollow() } }, query = query)

    override suspend fun follow(query: SupportSQLiteQuery): SeriesFollowEntity? =
        rows(query).firstOrNull()?.toSeriesFollow()

    override suspend fun loadWatchProgress(query: SupportSQLiteQuery): List<WatchProgressEntity> =
        snapshotRows(query) { it.toWatchProgress() }

    override suspend fun loadReadingProgress(query: SupportSQLiteQuery): List<ReadingProgressEntity> =
        snapshotRows(query) { it.toReadingProgress() }

    override suspend fun loadFavorite(query: SupportSQLiteQuery): List<FavoriteEntity> =
        snapshotRows(query) { it.toFavorite() }

    override suspend fun favoriteIdentities(query: SupportSQLiteQuery): List<FavoriteIdentity> =
        rows(query).map { it.toFavoriteIdentity() }

    override suspend fun progressIdentities(query: SupportSQLiteQuery): List<ProgressIdentity> =
        rows(query).map { it.toProgressIdentity() }

    override suspend fun imageIdentities(query: SupportSQLiteQuery): List<ImageIdentity> =
        rows(query).map { it.toImageIdentity() }

    override suspend fun loadShelf(query: SupportSQLiteQuery): List<ShelfEntity> =
        snapshotRows(query) { it.toShelf() }

    override suspend fun loadShelfItem(query: SupportSQLiteQuery): List<ShelfItemEntity> =
        snapshotRows(query) { it.toShelfItem() }

    override suspend fun loadSmartShelf(query: SupportSQLiteQuery): List<SmartShelfEntity> =
        snapshotRows(query) { it.toSmartShelf() }

    override suspend fun loadPageBookmark(query: SupportSQLiteQuery): List<PageBookmarkEntity> =
        snapshotRows(query) { it.toPageBookmark() }

    override suspend fun loadTimeBookmark(query: SupportSQLiteQuery): List<TimeBookmarkEntity> =
        snapshotRows(query) { it.toTimeBookmark() }

    override suspend fun loadImageFavorite(query: SupportSQLiteQuery): List<ImageFavoriteEntity> =
        snapshotRows(query) { it.toImageFavorite() }

    override suspend fun loadTagSubscription(query: SupportSQLiteQuery): List<TagSubscriptionEntity> =
        snapshotRows(query) { it.toTagSubscription() }

    override suspend fun loadSeriesFollow(query: SupportSQLiteQuery): List<SeriesFollowEntity> =
        snapshotRows(query) { it.toSeriesFollow() }

    override suspend fun loadSavedSearch(query: SupportSQLiteQuery): List<SavedSearchEntity> =
        snapshotRows(query) { it.toSavedSearch() }

    override suspend fun loadUpdateInbox(query: SupportSQLiteQuery): List<UpdateInboxEntity> =
        snapshotRows(query) { it.toUpdateInbox() }

    override suspend fun loadBlockedTerm(query: SupportSQLiteQuery): List<BlockedTermEntity> =
        snapshotRows(query) { it.toBlockedTerm() }

    override suspend fun loadSearchHistory(query: SupportSQLiteQuery): List<SearchHistoryEntity> =
        snapshotRows(query) { it.toSearchHistory() }

    override suspend fun loadPlaybackPreferences(query: SupportSQLiteQuery): List<PlaybackPreferencesEntity> =
        snapshotRows(query) { it.toPlaybackPreferences() }

    override suspend fun loadReaderPreferences(query: SupportSQLiteQuery): List<ReaderPreferencesEntity> =
        snapshotRows(query) { it.toReaderPreferences() }

    override suspend fun loadTagTranslation(query: SupportSQLiteQuery): List<TagTranslationEntity> =
        snapshotRows(query) { it.toTagTranslation() }

    override suspend fun loadNovelAnnotation(query: SupportSQLiteQuery): List<NovelAnnotationEntity> =
        snapshotRows(query) { it.toNovelAnnotation() }

    override suspend fun loadReadingSession(query: SupportSQLiteQuery): List<ReadingSessionEntity> =
        snapshotRows(query) { it.toReadingSession() }

    override fun playback(query: SupportSQLiteQuery): Flow<PlaybackPreferencesEntity?> =
        observe("playback_preferences", map = { it.firstOrNull()?.toPlaybackPreferences() }, query = query)

    override fun observeReader(query: SupportSQLiteQuery): Flow<ReaderPreferencesEntity?> =
        observe("reader_preferences", map = { it.firstOrNull()?.toReaderPreferences() }, query = query)

    override suspend fun reader(query: SupportSQLiteQuery): ReaderPreferencesEntity? =
        rows(query).firstOrNull()?.toReaderPreferences()

    override fun annotations(query: SupportSQLiteQuery): Flow<List<NovelAnnotationEntity>> =
        observe("novel_annotations", map = { r -> r.map { it.toNovelAnnotation() } }, query = query)

    override suspend fun journal(query: SupportSQLiteQuery): BackupRestoreJournalEntity? =
        rows(query).firstOrNull()?.toBackupRestoreJournal()

    override suspend fun novel(query: SupportSQLiteQuery): NovelPreferencesEntity? =
        rows(query).firstOrNull()?.toNovelPreferences()

    override suspend fun novels(query: SupportSQLiteQuery): List<NovelPreferencesEntity> =
        rows(query).map { it.toNovelPreferences() }

    override fun observeNovel(query: SupportSQLiteQuery): Flow<NovelPreferencesEntity?> =
        observe("novel_preferences", map = { it.firstOrNull()?.toNovelPreferences() }, query = query)

    override fun folders(query: SupportSQLiteQuery): Flow<List<FavoriteFolderEntity>> =
        observe("favorite_folders", map = { r -> r.map { it.toFavoriteFolder() } }, query = query)

    override fun memberships(query: SupportSQLiteQuery): Flow<List<FavoriteFolderItemEntity>> =
        observe("favorite_folder_items", map = { r -> r.map { it.toFavoriteFolderItem() } }, query = query)

    override suspend fun loadMemberships(query: SupportSQLiteQuery): List<FavoriteFolderItemEntity> =
        snapshotRows(query) { it.toFavoriteFolderItem() }

    override suspend fun nextFolderPosition(query: SupportSQLiteQuery): Int =
        (rows(query).firstOrNull()?.firstOrNull() as? Number)?.toInt() ?: 0

    override fun tagOverrides(query: SupportSQLiteQuery): Flow<List<MediaTagOverrideEntity>> =
        observe("media_tag_overrides", map = { r -> r.map { it.toMediaTagOverride() } }, query = query)

    override suspend fun tagOverride(query: SupportSQLiteQuery): MediaTagOverrideEntity? =
        rows(query).firstOrNull()?.toMediaTagOverride()

    override fun authorOverrides(query: SupportSQLiteQuery): Flow<List<MediaAuthorOverrideEntity>> =
        observe("media_author_overrides", map = { r -> r.map { it.toMediaAuthorOverride() } }, query = query)

    override suspend fun authorOverride(query: SupportSQLiteQuery): MediaAuthorOverrideEntity? =
        rows(query).firstOrNull()?.toMediaAuthorOverride()

    override fun observeRule(query: SupportSQLiteQuery): Flow<SeriesSkipRuleEntity?> =
        observe("series_skip_rules", map = { it.firstOrNull()?.toSeriesSkipRule() }, query = query)

    override suspend fun rule(query: SupportSQLiteQuery): SeriesSkipRuleEntity? =
        rows(query).firstOrNull()?.toSeriesSkipRule()

    override fun rules(query: SupportSQLiteQuery): Flow<List<SeriesSkipRuleEntity>> =
        observe("series_skip_rules", map = { r -> r.map { it.toSeriesSkipRule() } }, query = query)

    override fun translationCount(query: SupportSQLiteQuery): Flow<Int> =
        observe("tag_translations", map = { r -> (r.firstOrNull()?.firstOrNull() as? Number)?.toInt() ?: 0 }, query = query)

    override fun translations(query: SupportSQLiteQuery): Flow<List<TagTranslationEntity>> =
        runner.observeTables(setOf("tag_translations")) { loadTagTranslation(query) }

    override fun observeLocal(query: SupportSQLiteQuery): Flow<LocalMediaMetadataEntity?> =
        observe("local_media_metadata", map = { it.firstOrNull()?.toLocalMediaMetadata() }, query = query)

    override suspend fun local(query: SupportSQLiteQuery): LocalMediaMetadataEntity? =
        rows(query).firstOrNull()?.toLocalMediaMetadata()

    override suspend fun locals(query: SupportSQLiteQuery): List<LocalMediaMetadataEntity> =
        rows(query).map { it.toLocalMediaMetadata() }

    override suspend fun localBookShelves(query: SupportSQLiteQuery): List<String> =
        rows(query).map { it[0] as String }

    override fun pendingRestore(query: SupportSQLiteQuery): Flow<String?> =
        observe("backup_restore_journal", map = { it.firstOrNull()?.firstOrNull() as String? }, query = query)

    override suspend fun restoreId(query: SupportSQLiteQuery): String? =
        rows(query).firstOrNull()?.firstOrNull() as String?

    override fun observeHidden(query: SupportSQLiteQuery): Flow<List<PrivateLibraryIdentity>> =
        observe(
            "shelves", "shelf_items", "reading_progress",
            map = { r -> r.map { it.toPrivateLibraryIdentity() } },
            query = query,
        )

    override suspend fun hidden(query: SupportSQLiteQuery): List<PrivateLibraryIdentity> =
        rows(query).map { it.toPrivateLibraryIdentity() }

    override fun summaryItems(query: SupportSQLiteQuery): Flow<List<ShelfSummaryItem>> =
        observe("shelf_items", map = { r -> r.map { it.toShelfSummaryItem() } }, query = query)

    private fun Any.asBool(): Boolean = (this as Number).toLong() != 0L
}
