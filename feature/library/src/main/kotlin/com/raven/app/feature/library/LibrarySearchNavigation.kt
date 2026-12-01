package com.raven.app.feature.library

import com.raven.app.core.database.dao.LibrarySearchHit
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId

internal fun LibraryNavigator.openSearchHit(hit: LibrarySearchHit) {
    val site = hit.siteId.takeIf(String::isNotBlank)?.let(SiteId::of)
    when (hit.source) {
        "shelves" -> openShelfDetail(hit.targetId)
        "smart_shelves" -> openSmartShelfDetail(hit.targetId)
        "series_follows" -> if (site == null || hit.url.isBlank()) openSubscriptions(site) else openSearchMedia(hit, site)
        "favorites" -> if (hit.kind in setOf("TAG", "AUTHOR", "CHARACTER")) openFavorites(site) else openSearchMedia(hit, site)
        else -> openSearchMedia(hit, site)
    }
}

private fun LibraryNavigator.openSearchMedia(hit: LibrarySearchHit, site: SiteId?) {
    if (site == null || hit.url.isBlank() || hit.mediaId.isBlank()) {
        when (hit.source) {
            "favorites" -> openFavorites(site)
            "image_favorites", "page_bookmarks" -> openImageFavorites()
            else -> openHistory()
        }
        return
    }
    when {
        hit.kind == MediaKind.VIDEO.name || hit.source == "time_bookmarks" ->
            openVideo(
                site, hit.mediaId, hit.url, title = hit.title,
                startPositionMs = hit.positionMs.takeIf { hit.source == "time_bookmarks" && it >= 0 },
                offlineOnly = site.isLocal,
            )
        hit.kind == MediaKind.AUDIO.name ->
            openAudioWork(site, hit.mediaId, hit.url, title = hit.title)
        hit.pageNumber > 0 -> openReader(site, hit.mediaId, hit.url, startPage = hit.pageNumber, offlineOnly = site.isLocal)
        else -> openGallery(site, hit.mediaId, hit.url)
    }
}
