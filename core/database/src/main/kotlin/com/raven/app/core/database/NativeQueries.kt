package com.raven.app.core.database

import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.entity.DownloadItemEntity
import com.raven.app.core.model.FavoriteKind
import java.util.concurrent.ConcurrentHashMap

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
    native: RustNativeQueries.(RustSqlQuery) -> T,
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
    val siteId: String,
    val mediaId: String,
    val seriesId: String? = null,
)

internal data class ImageIdentity(
    val id: String,
    val siteId: String,
    val mediaId: String,
)

internal data class FavoriteIdentity(
    val siteId: String,
    val kind: FavoriteKind,
    val targetId: String,
)

internal data class ShelfSummaryItem(
    val shelfId: String,
    val siteId: String,
    val mediaId: String,
    val coverUrl: String,
    val completed: Boolean,
)

internal data class GalleryQueueRow(
    val item: DownloadItemEntity,
    val runnableCount: Int,
    val primary: Boolean,
    val next: Boolean,
)

internal data class GalleryPriorityRow(val id: String, val priority: Int)
