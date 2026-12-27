package com.raven.app.feature.browse

import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.MediaDestination
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.destination
import com.raven.app.core.model.toSiteFeedRoute
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePlugin

/**
 * Decoupled navigation callback contract for `:feature:browse`.
 * `:app` wires this to Type-Safe Navigation Compose (`NavController`) and `PlayerActivity`
 * without introducing any feature-to-feature module dependencies.
 */
interface BrowseNavigator {
    /** Display-only provenance of the selected video. Never add it to MediaItem or its URL. */
    fun openAccountWatchLaterVideo(item: MediaItem, authEpoch: Long) = openMedia(item)

    fun openVideo(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String = "",
        coverUrl: String = "",
    )

    /** 音声（ASMR）作品详情/播放页；宿主在主 Activity 导航内打开，支持后台播放。 */
    fun openAudioWork(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String = "",
        coverUrl: String = "",
        showDownloadOptions: Boolean = false,
    )

    fun openGallery(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String = "",
        coverUrl: String = "",
    )

    fun openNovel(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String = "",
        coverUrl: String = "",
        notice: String = "",
    ) {}

    fun openNovelReader(
        siteId: SiteId,
        mediaId: String,
        novelUrl: String,
        chapterId: String,
        chapterUrl: String,
        novelTitle: String = "",
        coverUrl: String = "",
    )

    fun openReader(
        siteId: SiteId,
        mediaId: String,
        url: String,
        startPage: Int = RavenRoute.Reader.UNSPECIFIED_START_PAGE,
        offlineOnly: Boolean = false,
    )

    fun openSiteFeed(route: RavenRoute.SiteFeed)

    fun openSiteDirectory(siteId: SiteId, section: String)
    fun openSiteDirectory(route: RavenRoute.SiteDirectory) = openSiteDirectory(SiteId.of(route.siteId), route.section)

    fun openSiteFunctions(siteId: SiteId)

    fun openSearch(
        initialQuery: String? = null,
        crossSite: Boolean = false,
        /** Search must run against the site whose list the user is currently viewing. */
        sourceSiteId: SiteId? = null,
    )

    fun openHomeSearch(sourceSiteId: SiteId?, mediaKind: MediaKind?, initialQuery: String? = null) =
        openSearch(initialQuery, sourceSiteId = sourceSiteId)
    fun openSiteAccount(siteId: SiteId)
    fun openSiteAccountFolders(siteId: SiteId) = openSiteAccount(siteId)

    /** Strategy C1: opens visible human challenge verification for sites declaring `CHALLENGE_VERIFICATION`. */
    fun openSiteChallenge(siteId: SiteId, targetUrl: String? = null) {}

    fun openFavorites(siteId: SiteId? = null)

    fun openHistory()

    fun openDownloads(siteId: SiteId? = null)

    fun openSubscriptions(siteId: SiteId? = null)

    fun openSettings()

    fun openNetworkDiagnostics(siteId: SiteId) = openSettings()

    /** Optional Boss Key (one-tap safe cover blur) hook; no-op by default for backward compatibility. */
    fun toggleSafeCoverMode() {}

    fun navigateBack()

    /**
     * Routes a [MediaItem] cleanly by its [MediaItem.kind], supporting dual-media sites
     * (e.g. Iwara videos & image galleries, Cosplaytele photo galleries & embedded videos)
     * with zero site-ID branching.
     */
    fun openMedia(item: MediaItem) {
        when (item.destination()) {
            MediaDestination.VIDEO -> openVideo(item.siteId, item.id, item.url, item.title, item.coverUrl)
            MediaDestination.AUDIO -> openAudioWork(item.siteId, item.id, item.url, item.title, item.coverUrl)
            MediaDestination.NOVEL -> openNovel(item.siteId, item.id, item.url, item.title, item.coverUrl)
            MediaDestination.READER -> openReader(item.siteId, item.id, item.url)
            MediaDestination.GALLERY -> openGallery(item.siteId, item.id, item.url, item.title, item.coverUrl)
        }
    }
}

/**
 * Navigates to a resolved [ResolvedLink] cleanly via [BrowseNavigator].
 */
fun BrowseNavigator.openResolvedLink(
    link: ResolvedLink,
    fallbackTitle: String? = null,
) {
    when (link) {
        is ResolvedLink.Feed -> openSiteFeed(link.request.toSiteFeedRoute(title = fallbackTitle))
        is ResolvedLink.Video -> openVideo(
            siteId = link.siteId,
            mediaId = link.id,
            url = link.canonicalUrl,
            title = fallbackTitle.orEmpty(),
        )
        is ResolvedLink.Audio -> openAudioWork(
            siteId = link.siteId,
            mediaId = link.id,
            url = link.canonicalUrl,
            title = fallbackTitle.orEmpty(),
        )
        is ResolvedLink.Gallery -> {
            val page = link.pageIndex
            if (page != null && page > 0) {
                openReader(
                    siteId = link.siteId,
                    mediaId = link.id,
                    url = link.canonicalUrl,
                    startPage = page,
                )
            } else {
                openGallery(
                    siteId = link.siteId,
                    mediaId = link.id,
                    url = link.canonicalUrl,
                )
            }
        }
        is ResolvedLink.Directory -> openSiteDirectory(
            RavenRoute.SiteDirectory(
                link.siteId.value,
                link.section,
                parentTitle = fallbackTitle?.takeIf { link.section.startsWith("series:") },
            ),
        )
        is ResolvedLink.Novel -> openNovel(
            siteId = link.siteId,
            mediaId = link.id,
            url = link.canonicalUrl,
            title = fallbackTitle.orEmpty(),
        )
    }
}

/**
 * Navigates to a [DirectoryEntry] through its worker destination or [SitePlugin.linkResolver],
 * falling back to a scoped [RavenRoute.SiteFeed].
 */
fun BrowseNavigator.openDirectoryEntry(
    plugin: SitePlugin?,
    entry: DirectoryEntry,
) {
    val resolved = entry.feedRequest?.takeIf { it.siteId == entry.siteId && it.siteId == plugin?.id }
        ?.let(ResolvedLink::Feed)
        ?: plugin?.linkResolver?.takeIf { it.canHandle(entry.url) }?.resolve(entry.url)
    if (resolved != null) {
        openResolvedLink(resolved, fallbackTitle = entry.title)
        return
    }
    val isAllScope = entry.kind == SearchScope.ALL
    openSiteFeed(
        RavenRoute.SiteFeed(
            siteId = entry.siteId.value,
            category = if (isAllScope) entry.id else null,
            query = if (isAllScope) null else entry.id,
            scope = entry.kind.name,
            title = entry.title,
        ),
    )
}

/**
 * Navigates cleanly for a [MediaItem] that may represent a directory search jump card
 * (`extra["isDirectoryEntry"] == "true"`).
 */
fun BrowseNavigator.openSearchResultItem(
    plugin: SitePlugin?,
    item: MediaItem,
    watchLaterFeed: AccountWatchLaterFeed? = null,
) {
    if (item.isDirectoryEntryItem()) {
        val rawKind = item.extra["directoryKind"]
        val kind = SearchScope.entries.firstOrNull { it.name.equals(rawKind, ignoreCase = true) }
            ?: SearchScope.ALL
        openDirectoryEntry(
            plugin = plugin,
            entry = DirectoryEntry(
                siteId = item.siteId,
                id = item.id,
                title = item.title,
                url = item.url,
                kind = kind,
                coverUrl = item.coverUrl,
            ),
        )
    } else {
        openFeedMedia(item, watchLaterFeed)
    }
}

internal fun BrowseNavigator.openFeedMedia(item: MediaItem, source: AccountWatchLaterFeed?) {
    if (source != null && !source.isEmpty && source.siteId == item.siteId && item.kind == MediaKind.VIDEO) {
        openAccountWatchLaterVideo(item, source.authEpoch)
    } else {
        openMedia(item)
    }
}

fun MediaItem.isDirectoryEntryItem(): Boolean =
    extra["isDirectoryEntry"].equals("true", ignoreCase = true)
