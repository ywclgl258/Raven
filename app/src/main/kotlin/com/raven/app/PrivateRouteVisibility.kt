package com.raven.app

import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink

internal fun PrivateLibraryVisibility.allows(route: RavenRoute): Boolean = when (route) {
    is RavenRoute.GalleryDetail -> allowsRouteMedia(route.siteId, route.mediaId, route.parent?.seriesId)
    is RavenRoute.Reader -> allowsRouteMedia(route.siteId, route.mediaId, route.parent?.seriesId)
    is RavenRoute.AudioWork -> allowsRouteMedia(route.siteId, route.mediaId)
    is RavenRoute.NovelDetail -> allowsRouteMedia(route.siteId, route.mediaId)
    is RavenRoute.NovelReader -> allowsRouteMedia(route.siteId, route.mediaId)
    is RavenRoute.VideoDetail -> allowsRouteMedia(route.siteId, route.mediaId)
    is RavenRoute.VideoLookup -> allows(route.detail) && allows(route.results)
    is RavenRoute.ShelfDetail -> allowsShelf(route.shelfId)
    is RavenRoute.SiteFeed -> allowsRouteSite(route.siteId)
    is RavenRoute.SiteDirectory -> allowsRouteSite(route.siteId)
    is RavenRoute.SiteFunctions -> allowsRouteSite(route.siteId)
    is RavenRoute.SiteAccount -> allowsRouteSite(route.siteId)
    is RavenRoute.BlockedTerms -> false
    is RavenRoute.Search -> allowsRouteSite(route.sourceSiteId)
    is RavenRoute.Library -> allowsRouteSite(route.siteId)
    is RavenRoute.Downloads -> allowsRouteSite(route.siteId)
    is RavenRoute.Favorites -> allowsRouteSite(route.siteId)
    is RavenRoute.Subscriptions -> allowsRouteSite(route.siteId)
    is RavenRoute.Settings -> allowsRouteSite(route.diagnosticsSiteId)
    else -> true
}

internal fun PrivateLibraryVisibility.allows(link: SharedLinkPrompt): Boolean = when (val target = link.resolved) {
    is ResolvedLink.Video -> allowsMedia(target.siteId, target.id)
    is ResolvedLink.Audio -> allowsMedia(target.siteId, target.id)
    is ResolvedLink.Gallery -> allowsMedia(target.siteId, target.id)
    is ResolvedLink.Novel -> allowsMedia(target.siteId, target.id)
    is ResolvedLink.Feed -> allowsSite(target.request.siteId)
    is ResolvedLink.Directory -> allowsSite(target.siteId)
    null -> !restoring && link.plugin?.id?.let(::allowsSite) != false
}

private fun PrivateLibraryVisibility.allowsRouteSite(rawSiteId: String?): Boolean =
    !restoring && rawSiteId?.takeIf(String::isNotBlank)?.let { allowsSite(SiteId.of(it)) } != false

private fun PrivateLibraryVisibility.allowsRouteMedia(rawSiteId: String, mediaId: String, parentId: String? = null): Boolean {
    val siteId = rawSiteId.takeIf(String::isNotBlank)?.let(SiteId::of) ?: return false
    return allowsMedia(siteId, mediaId) && (parentId?.let { allowsMedia(siteId, it) } != false)
}
