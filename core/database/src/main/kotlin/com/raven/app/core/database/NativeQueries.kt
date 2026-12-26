package com.raven.app.core.database

import androidx.room.Dao
import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.RawQuery
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.raven.app.core.common.RustParsers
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
import com.raven.app.core.model.FavoriteKind
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow

// Unsupported shapes are valid frames. A null decoder result would count as a rejection.
private class NativeSql(val sql: String?)

// Stable wire IDs. Rust sees only the operation and argument count, never the values.
internal enum class Select(val operation: Int) {
    Watch(500),
    Reading(501),
    Watches(502),
    Readings(503),
    WatchesBySite(504),
    ReadingsBySite(505),
    RecentWatch(506),
    RecentReading(507),
    VisibleWatch(508),
    VisibleReading(509),
    Favorites(510),
    MediaFavorites(511),
    FavoritesBySite(512),
    FavoritesByKind(513),
    FavoritesBySiteAndKind(514),
    IsFavorite(515),
    Likes(516),
    LikesBySite(517),
    IsLiked(518),
    Position(519),
    Positions(520),
    Searches(521),
    SearchesBySite(522),
    VisibleSearches(523),
    Downloads(524),
    DownloadsByStatus(525),
    DownloadsByStatuses(526),
    DownloadsBySite(527),
    Download(528),
    DownloadsByMedia(529),
    CompletedCount(530),
    DownloadOrganization(531),
    GalleryDownloads(532),
    TagRows(533),
    TagRowsBySite(534),
    TagRow(535),
    TagRowsByIds(536),
    EventKeysSince(537),
    EventKeys(538),
    EventCount(539),
    Shelves(540),
    Shelf(541),
    ShelfItems(542),
    AllShelfItems(543),
    ContainingShelves(544),
    SmartShelves(545),
    SmartShelf(546),
    DownloadCatalog(547),
    Pages(548),
    PagesByMedia(549),
    Page(550),
    Times(551),
    TimesByMedia(552),
    Time(553),
    Images(554),
    ImagesBySite(555),
    ImagesByMedia(556),
    Image(557),
    ImageExists(558),
    ImageIdExists(559),
    ImageCount(560),
    Inbox(561),
    Unread(562),
    UnreadCount(563),
    UnreadKind(564),
    VisibleUnread(565),
    VisibleUnreadKind(566),
    InboxBySource(567),
    InboxBySite(568),
    DismissedKeys(569),
    Subscriptions(570),
    SiteSubscriptions(571),
    IsSubscribed(572),
    Subscription(573),
    MaxSubscription(574),
    SavedSearches(575),
    SavedSearch(576),
    Series(577),
    SiteSeries(578),
    Follow(579),
    InboxKeys(580),
    BlockedTerms(581),
    BackupSearchHistory(582),
    Playbacks(583),
    Playback(584),
    Readers(585),
    Reader(586),
    EffectiveReader(587),
    Translations(588),
    Annotations(589),
    BookAnnotations(590),
    RecentAnnotations(591),
    Sessions(592),
    RestoreJournal(593),
    NovelSettings(594),
    NovelSetting(595),
    EffectiveNovel(596),
    Folders(597),
    NextFolderPosition(598),
    AllMemberships(599),
    MembershipsForItem(600),
    AuthorOverrides(601),
    AuthorOverride(602),
    TagOverrides(603),
    TagOverride(604),
    SkipRules(605),
    SkipRulesBySite(606),
    SkipRule(607),
    TranslationCount(608),
    FindTranslations(609),
    LocalMetadata(610),
    AllLocalMetadata(611),
    LocalBookShelves(612),
    EffectivePlayback(613),
    PendingRestore(614),
    HiddenLibrary(615),
    ShelfSummaryItems(616),
    SmartShelvesByIds(617),
    NewerDownloadsInSeries(618),
    FavoriteIdentities(619),
    CleanupCandidates(620),
    VisibleWatchKeys(621),
    VisibleReadingKeys(622),
    VisibleImageKeys(623),
    VisibleFavoriteKeys(624),
    GalleryQueue(625),
    GalleryPriorityOrder(626);

    fun sql(count: Int): String? {
        val cacheAvailable = RustParsers.available
        val key = (ordinal.toLong() shl 32) or (count.toLong() and 0xffffffffL)
        if (cacheAvailable) {
            sqlCache[key]?.let { return it }
        }
        val visibility = when (this) {
            VisibleWatch, VisibleReading, VisibleUnread, VisibleUnreadKind, HiddenLibrary,
            VisibleWatchKeys, VisibleReadingKeys, VisibleImageKeys, VisibleFavoriteKeys -> true
            else -> false
        }
        val resolved = RustParsers.request(if (visibility) 504 else 500, {
            int(operation)
            int(count)
        }) {
            val sql = text()
            if (sql.isEmpty()) return@request NativeSql(null)
            val prefix = when {
                visibility -> "WITH hidden_members AS ("
                this@Select == CleanupCandidates -> "WITH download_works AS ("
                this@Select == GalleryQueue -> "WITH gallery AS ("
                else -> "SELECT "
            }
            require(sql.startsWith(prefix))
            require(sql.count { it == '?' } == count)
            NativeSql(sql)
        }?.sql
        if (cacheAvailable && resolved != null && sqlCache.size < SQL_CACHE_LIMIT) {
            sqlCache.putIfAbsent(key, resolved)
        }
        return resolved
    }

    companion object {
        private const val SQL_CACHE_LIMIT = 256
        private val sqlCache = ConcurrentHashMap<Long, String>()
    }
}

/** Resolve the implementation before executing a query. A null row is a valid result. */
internal inline fun <T> DatabaseTransactionRunner?.read(
    select: Select,
    vararg args: Any?,
    native: NativeQueries.(SupportSQLiteQuery) -> T,
    fallback: () -> T,
): T {
    return when (this) {
        is RustConnectionTransactionRunner -> {
            val sql = checkNotNull(select.sql(args.size)) {
                "Rust query unavailable after cutover; refusing Room fallback for ${select.name}"
            }
            this.rustQueries.native(RustSqlQuery(sql, args))
        }
        else -> fallback()
    }
}

internal data class ProgressIdentity(
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "series_id") val seriesId: String? = null,
)

internal data class ImageIdentity(
    val id: String,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
)

internal data class FavoriteIdentity(
    @ColumnInfo(name = "site_id") val siteId: String,
    val kind: FavoriteKind,
    @ColumnInfo(name = "target_id") val targetId: String,
)

internal data class ShelfSummaryItem(
    @ColumnInfo(name = "shelf_id") val shelfId: String,
    @ColumnInfo(name = "site_id") val siteId: String,
    @ColumnInfo(name = "media_id") val mediaId: String,
    @ColumnInfo(name = "cover_url") val coverUrl: String,
    val completed: Boolean,
)

internal data class GalleryQueueRow(
    @Embedded val item: DownloadItemEntity,
    @ColumnInfo(name = "runnable_count") val runnableCount: Int,
    @ColumnInfo(name = "is_primary") val primary: Boolean,
    @ColumnInfo(name = "is_next") val next: Boolean,
)

internal data class GalleryPriorityRow(val id: String, val priority: Int)

/** Room binds values, maps types and observes invalidations for the Rust-generated SELECTs. */
@Dao
internal interface NativeQueries {
    @RawQuery
    suspend fun watch(query: SupportSQLiteQuery): WatchProgressEntity?

    @RawQuery(observedEntities = [WatchProgressEntity::class])
    fun observeWatch(query: SupportSQLiteQuery): Flow<WatchProgressEntity?>

    @RawQuery(observedEntities = [WatchProgressEntity::class])
    fun watches(query: SupportSQLiteQuery): Flow<List<WatchProgressEntity>>

    @RawQuery(observedEntities = [WatchProgressEntity::class, ReadingProgressEntity::class, ShelfEntity::class, ShelfItemEntity::class])
    fun visibleWatches(query: SupportSQLiteQuery): Flow<List<WatchProgressEntity>>

    @RawQuery
    suspend fun reading(query: SupportSQLiteQuery): ReadingProgressEntity?

    @RawQuery(observedEntities = [ReadingProgressEntity::class])
    fun observeReading(query: SupportSQLiteQuery): Flow<ReadingProgressEntity?>

    @RawQuery(observedEntities = [ReadingProgressEntity::class])
    fun readings(query: SupportSQLiteQuery): Flow<List<ReadingProgressEntity>>

    @RawQuery(observedEntities = [ReadingProgressEntity::class, ShelfEntity::class, ShelfItemEntity::class])
    fun visibleReadings(query: SupportSQLiteQuery): Flow<List<ReadingProgressEntity>>

    @RawQuery(observedEntities = [FavoriteEntity::class])
    fun favorites(query: SupportSQLiteQuery): Flow<List<FavoriteEntity>>

    @RawQuery(observedEntities = [FavoriteEntity::class])
    fun isFavorite(query: SupportSQLiteQuery): Flow<Boolean>

    @RawQuery
    suspend fun exists(query: SupportSQLiteQuery): Boolean

    @RawQuery(observedEntities = [MediaLikeEntity::class])
    fun likes(query: SupportSQLiteQuery): Flow<List<MediaLikeEntity>>

    @RawQuery(observedEntities = [MediaLikeEntity::class])
    fun isLiked(query: SupportSQLiteQuery): Flow<Boolean>

    @RawQuery
    suspend fun allLikes(query: SupportSQLiteQuery): List<MediaLikeEntity>

    @RawQuery(observedEntities = [BrowsePositionEntity::class])
    fun positions(query: SupportSQLiteQuery): Flow<List<BrowsePositionEntity>>

    @RawQuery(observedEntities = [BrowsePositionEntity::class])
    fun observePosition(query: SupportSQLiteQuery): Flow<BrowsePositionEntity?>

    @RawQuery
    suspend fun position(query: SupportSQLiteQuery): BrowsePositionEntity?

    @RawQuery(observedEntities = [SearchHistoryEntity::class])
    fun searches(query: SupportSQLiteQuery): Flow<List<SearchHistoryEntity>>

    @RawQuery(observedEntities = [DownloadItemEntity::class])
    fun observeDownloads(query: SupportSQLiteQuery): Flow<List<DownloadItemEntity>>

    @RawQuery(observedEntities = [DownloadItemEntity::class])
    fun observeDownload(query: SupportSQLiteQuery): Flow<DownloadItemEntity?>

    @RawQuery(observedEntities = [DownloadItemEntity::class])
    fun completedCount(query: SupportSQLiteQuery): Flow<Int>

    @RawQuery
    suspend fun download(query: SupportSQLiteQuery): DownloadItemEntity?

    @RawQuery
    suspend fun downloads(query: SupportSQLiteQuery): List<DownloadItemEntity>

    @RawQuery
    suspend fun galleryQueue(query: SupportSQLiteQuery): List<GalleryQueueRow>

    @RawQuery
    suspend fun galleryPriorityOrder(query: SupportSQLiteQuery): List<GalleryPriorityRow>

    @RawQuery
    suspend fun organization(query: SupportSQLiteQuery): DownloadOrganizationRow

    @RawQuery(observedEntities = [MediaTagCacheEntity::class])
    fun observeTags(query: SupportSQLiteQuery): Flow<List<MediaTagCacheEntity>>

    @RawQuery
    suspend fun tags(query: SupportSQLiteQuery): List<MediaTagCacheEntity>

    @RawQuery
    suspend fun tag(query: SupportSQLiteQuery): MediaTagCacheEntity?

    @RawQuery
    suspend fun eventKeys(query: SupportSQLiteQuery): List<String>

    @RawQuery
    suspend fun eventCount(query: SupportSQLiteQuery): Int

    @RawQuery(observedEntities = [ShelfEntity::class])
    fun shelves(query: SupportSQLiteQuery): Flow<List<ShelfEntity>>

    @RawQuery(observedEntities = [ShelfEntity::class])
    fun observeShelf(query: SupportSQLiteQuery): Flow<ShelfEntity?>

    @RawQuery
    suspend fun shelf(query: SupportSQLiteQuery): ShelfEntity?

    @RawQuery(observedEntities = [ShelfItemEntity::class])
    fun observeItems(query: SupportSQLiteQuery): Flow<List<ShelfItemEntity>>

    @RawQuery
    suspend fun shelfItems(query: SupportSQLiteQuery): List<ShelfItemEntity>

    @RawQuery(observedEntities = [ShelfItemEntity::class])
    fun containingShelves(query: SupportSQLiteQuery): Flow<List<String>>

    @RawQuery(observedEntities = [SmartShelfEntity::class])
    fun smartShelves(query: SupportSQLiteQuery): Flow<List<SmartShelfEntity>>

    @RawQuery(observedEntities = [SmartShelfEntity::class])
    fun observeSmartShelf(query: SupportSQLiteQuery): Flow<SmartShelfEntity?>

    @RawQuery(observedEntities = [DownloadItemEntity::class])
    fun catalogDownloads(query: SupportSQLiteQuery): Flow<List<DownloadCatalogRow>>

    @RawQuery(observedEntities = [PageBookmarkEntity::class])
    fun pages(query: SupportSQLiteQuery): Flow<List<PageBookmarkEntity>>

    @RawQuery
    suspend fun page(query: SupportSQLiteQuery): PageBookmarkEntity?

    @RawQuery(observedEntities = [TimeBookmarkEntity::class])
    fun times(query: SupportSQLiteQuery): Flow<List<TimeBookmarkEntity>>

    @RawQuery
    suspend fun time(query: SupportSQLiteQuery): TimeBookmarkEntity?

    @RawQuery(observedEntities = [ImageFavoriteEntity::class])
    fun images(query: SupportSQLiteQuery): Flow<List<ImageFavoriteEntity>>

    @RawQuery
    suspend fun image(query: SupportSQLiteQuery): ImageFavoriteEntity?

    @RawQuery
    suspend fun imageCount(query: SupportSQLiteQuery): Int

    @RawQuery(observedEntities = [ImageFavoriteEntity::class])
    fun imageExists(query: SupportSQLiteQuery): Flow<Boolean>

    @RawQuery(observedEntities = [UpdateInboxEntity::class])
    fun inbox(query: SupportSQLiteQuery): Flow<List<UpdateInboxEntity>>

    @RawQuery(observedEntities = [UpdateInboxEntity::class])
    fun unread(query: SupportSQLiteQuery): Flow<Int>

    @RawQuery(observedEntities = [UpdateInboxEntity::class, ReadingProgressEntity::class, ShelfEntity::class, ShelfItemEntity::class])
    fun visibleUnread(query: SupportSQLiteQuery): Flow<Int>

    @RawQuery
    suspend fun entryKeys(query: SupportSQLiteQuery): List<String>

    @RawQuery(observedEntities = [TagSubscriptionEntity::class])
    fun subscriptions(query: SupportSQLiteQuery): Flow<List<TagSubscriptionEntity>>

    @RawQuery(observedEntities = [TagSubscriptionEntity::class])
    fun subscribed(query: SupportSQLiteQuery): Flow<Boolean>

    @RawQuery
    suspend fun siteSubscriptions(query: SupportSQLiteQuery): List<TagSubscriptionEntity>

    @RawQuery
    suspend fun subscription(query: SupportSQLiteQuery): TagSubscriptionEntity?

    @RawQuery
    suspend fun maxOrder(query: SupportSQLiteQuery): Int?

    @RawQuery(observedEntities = [SavedSearchEntity::class])
    fun savedSearches(query: SupportSQLiteQuery): Flow<List<SavedSearchEntity>>

    @RawQuery(observedEntities = [SavedSearchEntity::class])
    fun observeSearch(query: SupportSQLiteQuery): Flow<SavedSearchEntity?>

    @RawQuery
    suspend fun savedSearch(query: SupportSQLiteQuery): SavedSearchEntity?

    @RawQuery(observedEntities = [SeriesFollowEntity::class])
    fun series(query: SupportSQLiteQuery): Flow<List<SeriesFollowEntity>>

    @RawQuery
    suspend fun follow(query: SupportSQLiteQuery): SeriesFollowEntity?

    @RawQuery
    suspend fun loadWatchProgress(query: SupportSQLiteQuery): List<WatchProgressEntity>

    @RawQuery
    suspend fun loadReadingProgress(query: SupportSQLiteQuery): List<ReadingProgressEntity>

    @RawQuery
    suspend fun loadFavorite(query: SupportSQLiteQuery): List<FavoriteEntity>

    @RawQuery
    suspend fun favoriteIdentities(query: SupportSQLiteQuery): List<FavoriteIdentity>

    @RawQuery
    suspend fun progressIdentities(query: SupportSQLiteQuery): List<ProgressIdentity>

    @RawQuery
    suspend fun imageIdentities(query: SupportSQLiteQuery): List<ImageIdentity>

    @RawQuery
    suspend fun loadShelf(query: SupportSQLiteQuery): List<ShelfEntity>

    @RawQuery
    suspend fun loadShelfItem(query: SupportSQLiteQuery): List<ShelfItemEntity>

    @RawQuery
    suspend fun loadSmartShelf(query: SupportSQLiteQuery): List<SmartShelfEntity>

    @RawQuery
    suspend fun loadPageBookmark(query: SupportSQLiteQuery): List<PageBookmarkEntity>

    @RawQuery
    suspend fun loadTimeBookmark(query: SupportSQLiteQuery): List<TimeBookmarkEntity>

    @RawQuery
    suspend fun loadImageFavorite(query: SupportSQLiteQuery): List<ImageFavoriteEntity>

    @RawQuery
    suspend fun loadTagSubscription(query: SupportSQLiteQuery): List<TagSubscriptionEntity>

    @RawQuery
    suspend fun loadSeriesFollow(query: SupportSQLiteQuery): List<SeriesFollowEntity>

    @RawQuery
    suspend fun loadSavedSearch(query: SupportSQLiteQuery): List<SavedSearchEntity>

    @RawQuery
    suspend fun loadUpdateInbox(query: SupportSQLiteQuery): List<UpdateInboxEntity>

    @RawQuery
    suspend fun loadBlockedTerm(query: SupportSQLiteQuery): List<BlockedTermEntity>

    @RawQuery
    suspend fun loadSearchHistory(query: SupportSQLiteQuery): List<SearchHistoryEntity>

    @RawQuery
    suspend fun loadPlaybackPreferences(query: SupportSQLiteQuery): List<PlaybackPreferencesEntity>

    @RawQuery
    suspend fun loadReaderPreferences(query: SupportSQLiteQuery): List<ReaderPreferencesEntity>

    @RawQuery
    suspend fun loadTagTranslation(query: SupportSQLiteQuery): List<TagTranslationEntity>

    @RawQuery
    suspend fun loadNovelAnnotation(query: SupportSQLiteQuery): List<NovelAnnotationEntity>

    @RawQuery
    suspend fun loadReadingSession(query: SupportSQLiteQuery): List<ReadingSessionEntity>

    @RawQuery(observedEntities = [PlaybackPreferencesEntity::class])
    fun playback(query: SupportSQLiteQuery): Flow<PlaybackPreferencesEntity?>

    @RawQuery(observedEntities = [ReaderPreferencesEntity::class])
    fun observeReader(query: SupportSQLiteQuery): Flow<ReaderPreferencesEntity?>

    @RawQuery
    suspend fun reader(query: SupportSQLiteQuery): ReaderPreferencesEntity?

    @RawQuery(observedEntities = [NovelAnnotationEntity::class])
    fun annotations(query: SupportSQLiteQuery): Flow<List<NovelAnnotationEntity>>

    @RawQuery
    suspend fun journal(query: SupportSQLiteQuery): BackupRestoreJournalEntity?

    @RawQuery
    suspend fun novel(query: SupportSQLiteQuery): NovelPreferencesEntity?

    @RawQuery
    suspend fun novels(query: SupportSQLiteQuery): List<NovelPreferencesEntity>

    @RawQuery(observedEntities = [NovelPreferencesEntity::class])
    fun observeNovel(query: SupportSQLiteQuery): Flow<NovelPreferencesEntity?>

    @RawQuery(observedEntities = [FavoriteFolderEntity::class])
    fun folders(query: SupportSQLiteQuery): Flow<List<FavoriteFolderEntity>>

    @RawQuery(observedEntities = [FavoriteFolderItemEntity::class])
    fun memberships(query: SupportSQLiteQuery): Flow<List<FavoriteFolderItemEntity>>

    @RawQuery
    suspend fun loadMemberships(query: SupportSQLiteQuery): List<FavoriteFolderItemEntity>

    @RawQuery
    suspend fun nextFolderPosition(query: SupportSQLiteQuery): Int

    @RawQuery(observedEntities = [MediaTagOverrideEntity::class])
    fun tagOverrides(query: SupportSQLiteQuery): Flow<List<MediaTagOverrideEntity>>

    @RawQuery
    suspend fun tagOverride(query: SupportSQLiteQuery): MediaTagOverrideEntity?

    @RawQuery(observedEntities = [MediaAuthorOverrideEntity::class])
    fun authorOverrides(query: SupportSQLiteQuery): Flow<List<MediaAuthorOverrideEntity>>

    @RawQuery
    suspend fun authorOverride(query: SupportSQLiteQuery): MediaAuthorOverrideEntity?

    @RawQuery(observedEntities = [SeriesSkipRuleEntity::class])
    fun observeRule(query: SupportSQLiteQuery): Flow<SeriesSkipRuleEntity?>

    @RawQuery
    suspend fun rule(query: SupportSQLiteQuery): SeriesSkipRuleEntity?

    @RawQuery(observedEntities = [SeriesSkipRuleEntity::class])
    fun rules(query: SupportSQLiteQuery): Flow<List<SeriesSkipRuleEntity>>

    @RawQuery(observedEntities = [TagTranslationEntity::class])
    fun translationCount(query: SupportSQLiteQuery): Flow<Int>

    @RawQuery(observedEntities = [TagTranslationEntity::class])
    fun translations(query: SupportSQLiteQuery): Flow<List<TagTranslationEntity>>

    @RawQuery(observedEntities = [LocalMediaMetadataEntity::class])
    fun observeLocal(query: SupportSQLiteQuery): Flow<LocalMediaMetadataEntity?>

    @RawQuery
    suspend fun local(query: SupportSQLiteQuery): LocalMediaMetadataEntity?

    @RawQuery
    suspend fun locals(query: SupportSQLiteQuery): List<LocalMediaMetadataEntity>

    @RawQuery
    suspend fun localBookShelves(query: SupportSQLiteQuery): List<String>

    @RawQuery(observedEntities = [BackupRestoreJournalEntity::class])
    fun pendingRestore(query: SupportSQLiteQuery): Flow<String?>

    @RawQuery
    suspend fun restoreId(query: SupportSQLiteQuery): String?

    @RawQuery(observedEntities = [ShelfEntity::class, ShelfItemEntity::class, ReadingProgressEntity::class])
    fun observeHidden(query: SupportSQLiteQuery): Flow<List<PrivateLibraryIdentity>>

    @RawQuery
    suspend fun hidden(query: SupportSQLiteQuery): List<PrivateLibraryIdentity>

    @RawQuery(observedEntities = [ShelfItemEntity::class])
    fun summaryItems(query: SupportSQLiteQuery): Flow<List<ShelfSummaryItem>>
}
