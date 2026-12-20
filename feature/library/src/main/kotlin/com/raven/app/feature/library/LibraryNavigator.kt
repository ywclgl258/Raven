package com.raven.app.feature.library

import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaDestination
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.model.destination

/**
 * Decoupled navigation callback contract for `:feature:library`.
 * `:app` wires this to Type-Safe Navigation Compose (`NavController`) and `PlayerActivity`
 * without introducing any feature-to-feature module dependencies.
 */
@Suppress("TooManyFunctions")
interface LibraryNavigator {
    fun openVideo(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String = "",
        coverUrl: String = "",
        offlineOnly: Boolean = false,
        queueToken: String? = null,
        startPositionMs: Long? = null,
        autoplay: Boolean = true,
    )

    /** 音声（ASMR）作品详情/播放页；离开页面可后台继续播放。 */
    fun openAudioWork(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String = "",
        coverUrl: String = "",
        queueToken: String? = null,
        offlineOnly: Boolean = false,
    )

    fun openGallery(
        siteId: SiteId,
        mediaId: String,
        url: String,
        offlineOnly: Boolean = false,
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
        offlineOnly: Boolean = false,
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
        queueToken: String? = null,
    )

    fun openSiteFeed(route: RavenRoute.SiteFeed)

    fun openSiteDirectory(siteId: SiteId, section: String)

    fun openSiteFunctions(siteId: SiteId)

    /**
     * Opens the per-site account/authentication surface for the active site.
     */
    fun openSiteAccount(siteId: SiteId)

    /** Strategy C1: opens visible human challenge verification for sites declaring `CHALLENGE_VERIFICATION`. */
    fun openSiteChallenge(siteId: SiteId, targetUrl: String? = null) {}

    fun openSearch(
        initialQuery: String? = null,
        crossSite: Boolean = false,
        sourceSiteId: SiteId? = null,
    )

    fun openSavedSearch(id: String)

    fun openShelfDetail(shelfId: String)

    fun openSmartShelfDetail(smartShelfId: String)

    fun openDownloads(siteId: SiteId? = null)

    fun openFavorites(siteId: SiteId? = null)

    fun openStats()

    fun openHistory()

    fun openImageFavorites()

    fun openSubscriptions(siteId: SiteId? = null)

    fun openGlobalInbox()

    fun openLocalLibrary()

    fun openSettings()

    fun openSiteAccounts() = openSettings()

    fun openTagDictionary()

    fun openStorageHealth()

    fun openLanSync()

    fun openBackupRestore()

    fun navigateBack()

    /** Returns true after the destination accepts this queue item. */
    suspend fun deliverQueueLaunch(item: MediaItem, offlineOnly: Boolean, queueToken: String): Boolean {
        openMedia(item = item, offlineOnly = offlineOnly, queueToken = queueToken)
        return true
    }
}

/**
 * Routes a [MediaItem] cleanly by its [MediaItem.kind], supporting dual-media sites,
 * local books, offline-only mode, and sequential queue playback with zero site-ID branching.
 */
fun LibraryNavigator.openMedia(
    item: MediaItem,
    offlineOnly: Boolean = false,
    queueToken: String? = null,
    startPage: Int = RavenRoute.Reader.UNSPECIFIED_START_PAGE,
) {
    val local = offlineOnly || item.siteId.isLocal
    when (item.destination(openReader = local || queueToken != null || startPage > 1)) {
        MediaDestination.VIDEO -> openVideo(item.siteId, item.id, item.url, item.title, item.coverUrl, local, queueToken)
        MediaDestination.AUDIO -> if (!offlineOnly) {
            openAudioWork(item.siteId, item.id, item.url, item.title, item.coverUrl, queueToken)
        }
        MediaDestination.NOVEL -> openNovel(item.siteId, item.id, item.url, item.title, item.coverUrl)
        MediaDestination.READER -> openReader(item.siteId, item.id, item.url, startPage, local, queueToken)
        MediaDestination.GALLERY -> openGallery(item.siteId, item.id, item.url, offlineOnly = false, title = item.title, coverUrl = item.coverUrl)
    }
}

internal fun LibraryNavigator.openInboxItem(entry: UpdateInboxItem) {
    val item = entry.item
    if (entry.sourceKind == InboxSourceKind.SERIES_FOLLOW && item.kind.isGallery) {
        openReader(siteId = item.siteId, mediaId = item.id, url = item.url)
    } else {
        openMedia(item)
    }
}
