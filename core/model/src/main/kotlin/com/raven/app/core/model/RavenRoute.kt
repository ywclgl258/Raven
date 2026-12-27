package com.raven.app.core.model

import kotlinx.serialization.Serializable

/**
 * Type-Safe Navigation Compose route contract shared across `:core:designsystem`, all `:feature:*`, and `:app`.
 * Every site-scoped route carries an explicit `siteId` string (matching [SiteId.value]).
 */
@Serializable
sealed interface RavenRoute {

    // 5 Primary Top-Level Destinations
    @Serializable
    data object Home : RavenRoute

    @Serializable
    data object Explore : RavenRoute

    @Serializable
    sealed interface LookupResults : RavenRoute

    @Serializable
    data class Search(
        val initialQuery: String? = null,
        val crossSite: Boolean = false,
        /**
         * Site that originated the search (e.g. the gallery's site when searching a tag/author
         * from a library-opened detail page). `null` means "use the currently active site".
         * Without this, a detail page for site B opened while site A is active would search A.
         */
        val sourceSiteId: String? = null,
        val initialMediaKind: String? = null,
        val savedSearchId: String? = null,
    ) : LookupResults

    @Serializable
    data object Library : RavenRoute

    @Serializable
    data object Profile : RavenRoute

    // Browse & Site Detail Routes
    @Serializable
    data class SiteFeed(
        val siteId: String,
        val section: String? = null,
        val category: String? = null,
        val query: String? = null,
        val scope: String = "ALL",
        val title: String? = null,
        /**
         * Share-link feed fidelity (e.g. Iwara `?tags=...&page=3&sort=...&type=images`).
         * When set, the feed destination starts on this server sort, page, media kind, and
         * include-tag set instead of resetting to page 1 of the site's default video list.
         */
        val sort: String? = null,
        val page: Int? = null,
        val mediaKind: String? = null,
        val includeTags: List<String> = emptyList(),
    ) : LookupResults

    @Serializable
    data class SiteDirectory(
        val siteId: String,
        val section: String,
        val parentTitle: String? = null,
    ) : LookupResults

    @Serializable
    data class SiteFunctions(
        val siteId: String,
    ) : RavenRoute

    @Serializable
    data class ReaderParent(
        val seriesId: String,
        val title: String = "",
        val url: String = "",
    ) : java.io.Serializable

    @Serializable
    data class GalleryDetail(
        val siteId: String,
        val mediaId: String,
        val url: String,
        val offlineOnly: Boolean = false,
        val parent: ReaderParent? = null,
        val title: String = "",
        val coverUrl: String = "",
    ) : RavenRoute

    @Serializable
    data class Reader(
        val siteId: String,
        val mediaId: String,
        val url: String,
        val startPage: Int = UNSPECIFIED_START_PAGE,
        val offlineOnly: Boolean = false,
        val queueToken: String? = null,
        val parent: ReaderParent? = null,
    ) : RavenRoute {
        companion object {
            /** Let the reader choose using its start-position preference and reading progress. */
            const val UNSPECIFIED_START_PAGE = 0

            /** An explicit first page: never triggers the reader's implicit resume. */
            const val FIRST_PAGE = 1
        }
    }

    /** Back-stack entry for a video whose dedicated Activity yielded to a metadata lookup. */
    @Serializable
    data class VideoDetail(
        val siteId: String,
        val mediaId: String,
        val url: String,
        val title: String = "",
        val coverUrl: String = "",
        val offlineOnly: Boolean = false,
        val queueToken: String? = null,
        val positionMs: Long? = null,
    ) : RavenRoute

    /** An internal navigation request, not a destination: push the detail, then its results. */
    @Serializable
    data class VideoLookup(val detail: VideoDetail, val results: LookupResults) : RavenRoute

    /** 音声（ASMR）作品播放页：宿主在主 Activity 导航内，离开页面后可继续后台播放。 */
    @Serializable
    data class AudioWork(
        val siteId: String,
        val mediaId: String,
        val url: String,
        val title: String = "",
        val coverUrl: String = "",
        val queueToken: String? = null,
        val showDownloadOptions: Boolean = false,
        val offlineOnly: Boolean = false,
    ) : RavenRoute

    /** 轻小说详情与目录页。 */
    @Serializable
    data class NovelDetail(
        val siteId: String,
        val mediaId: String,
        val url: String,
        val title: String = "",
        val coverUrl: String = "",
        val notice: String = "",
        val offlineOnly: Boolean = false,
    ) : RavenRoute

    /** 轻小说阅读器页。 */
    @Serializable
    data class NovelReader(
        val siteId: String,
        val mediaId: String,
        val novelUrl: String,
        val chapterId: String,
        val chapterUrl: String,
        val novelTitle: String = "",
        val coverUrl: String = "",
        val offlineOnly: Boolean = false,
    ) : RavenRoute

    // Library Sub-Routes
    @Serializable
    data class Downloads(
        val siteId: String? = null,
    ) : RavenRoute

    @Serializable
    data class ShelfDetail(
        val shelfId: String,
    ) : RavenRoute

    @Serializable
    data class SmartShelfDetail(
        val smartShelfId: String,
    ) : RavenRoute

    @Serializable
    data class Favorites(
        val siteId: String? = null,
    ) : RavenRoute

    @Serializable
    data object History : RavenRoute

    @Serializable
    data object ImageFavorites : RavenRoute

    @Serializable
    data class Subscriptions(
        val siteId: String? = null,
    ) : RavenRoute

    @Serializable
    data object GlobalInbox : RavenRoute

    @Serializable
    data object LocalLibrary : RavenRoute

    @Serializable
    data object Stats : RavenRoute

    // Settings & Workflow Sub-Routes (zero chained AlertDialogs)
    @Serializable
    data class Settings(val section: String? = null, val diagnosticsSiteId: String? = null) : RavenRoute

    @Serializable
    data class SiteAccount(
        val siteId: String,
        val openFolders: Boolean = false,
    ) : RavenRoute

    /** Preserves the destination ID for back stacks saved by the former blocked terms screen. */
    @Serializable
    data class BlockedTerms(
        val siteId: String,
    ) : RavenRoute

    @Serializable
    data object TagDictionary : RavenRoute

    @Serializable
    data class BackupRestore(val showWebDav: Boolean = false) : RavenRoute

    @Serializable
    data object LanSync : RavenRoute

    @Serializable
    data object Feedback : RavenRoute

    @Serializable
    data object StorageMigration : RavenRoute

    @Serializable
    data object StorageHealth : RavenRoute

    @Serializable
    data object DuplicateScanner : RavenRoute
}
