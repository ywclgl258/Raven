package com.raven.app.feature.library

import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.toSiteFeedRoute
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePlugin

/**
 * Opens the "all continue" destination for [ProfileScreen]: prefers the user's existing UNFINISHED
 * smart shelf when present, otherwise falls back to the history screen.
 */
fun LibraryNavigator.openProfileContinueAll(unfinishedSmartShelfId: String?) {
    if (!unfinishedSmartShelfId.isNullOrBlank()) {
        openSmartShelfDetail(unfinishedSmartShelfId)
    } else {
        openHistory()
    }
}

/**
 * Opens the active site's account surface only when the site exposes an auth provider.
 */
fun LibraryNavigator.openProfileSiteAccount(
    activeSite: SiteDescriptor?,
    supportsAccount: Boolean,
) {
    if (!supportsAccount) return
    val siteId = activeSite?.id ?: return
    openSiteAccount(siteId)
}

/**
 * Navigates to a [ResolvedLink] resolved via `SiteRegistry.resolveLinkFromText`.
 */
fun LibraryNavigator.openResolvedLink(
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
        is ResolvedLink.Audio -> openAudioWork(link.siteId, link.id, link.canonicalUrl, title = fallbackTitle.orEmpty())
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
        is ResolvedLink.Directory -> openSiteDirectory(link.siteId, link.section)
        is ResolvedLink.Novel -> openNovel(link.siteId, link.id, link.canonicalUrl, title = fallbackTitle.orEmpty())
    }
}

/**
 * Opens a [FavoriteItem] cleanly according to its [FavoriteKind] and optional [SitePlugin.linkResolver].
 */
fun LibraryNavigator.openFavorite(
    item: FavoriteItem,
    plugin: SitePlugin? = null,
) {
    when (item.kind) {
        FavoriteKind.VIDEO -> openVideo(
            siteId = item.siteId,
            mediaId = item.targetId,
            url = item.url,
            title = item.title,
            coverUrl = item.coverUrl,
            offlineOnly = item.siteId.isLocal,
        )
        FavoriteKind.AUDIO -> openAudioWork(item.siteId, item.targetId, item.url, item.title, item.coverUrl)
        FavoriteKind.NOVEL -> openNovel(item.siteId, item.targetId, item.url, item.title, item.coverUrl)
        FavoriteKind.COMIC, FavoriteKind.PHOTO -> {
            if (item.siteId.isLocal) {
                openReader(
                    siteId = item.siteId,
                    mediaId = item.targetId,
                    url = item.url,
                    offlineOnly = true,
                )
            } else {
                openGallery(
                    siteId = item.siteId,
                    mediaId = item.targetId,
                    url = item.url,
                )
            }
        }
        FavoriteKind.TAG, FavoriteKind.AUTHOR, FavoriteKind.CHARACTER -> {
            val resolved = plugin?.linkResolver
                ?.takeIf { item.url.isNotBlank() && it.canHandle(item.url) }
                ?.resolve(item.url)
            if (resolved != null) {
                openResolvedLink(resolved, fallbackTitle = item.title)
                return
            }
            val scope = when (item.kind) {
                FavoriteKind.TAG -> SearchScope.TAG
                FavoriteKind.AUTHOR -> SearchScope.AUTHOR
                FavoriteKind.CHARACTER -> SearchScope.CHARACTER
                else -> SearchScope.ALL
            }
            openSiteFeed(
                RavenRoute.SiteFeed(
                    siteId = item.siteId.value,
                    query = item.targetId,
                    scope = scope.name,
                    title = item.title,
                ),
            )
        }
    }
}

fun LibraryNavigator.openWatchProgress(progress: WatchProgress) {
    openVideo(
        siteId = progress.siteId,
        mediaId = progress.mediaId,
        url = progress.url,
        title = progress.title,
        coverUrl = progress.coverUrl,
        offlineOnly = progress.siteId.isLocal,
    )
}

fun LibraryNavigator.openReadingProgress(progress: ReadingProgress) {
    openReader(
        siteId = progress.siteId,
        mediaId = progress.mediaId,
        url = progress.url,
        startPage = progress.currentPage.coerceAtLeast(1),
        offlineOnly = progress.siteId.isLocal,
    )
}
