package com.raven.app.feature.library

import com.raven.app.core.database.domain.LibrarySearchHit
import com.raven.app.core.database.domain.LibrarySearchSource
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId

internal fun LibraryNavigator.openSearchHit(hit: LibrarySearchHit) {
    val site = hit.siteId
    when (hit.source) {
        LibrarySearchSource.SHELF -> openShelfDetail(hit.targetId)
        LibrarySearchSource.SMART_SHELF -> openSmartShelfDetail(hit.targetId)
        LibrarySearchSource.SERIES_FOLLOW -> if (site == null || hit.url.isBlank()) openSubscriptions(site) else openSearchMedia(hit, site)
        LibrarySearchSource.FAVORITE -> if (hit.kind in setOf("TAG", "AUTHOR", "CHARACTER")) openFavorites(site) else openSearchMedia(hit, site)
        else -> openSearchMedia(hit, site)
    }
}

private fun LibraryNavigator.openSearchMedia(hit: LibrarySearchHit, site: SiteId?) {
    if (site == null || hit.url.isBlank() || hit.mediaId.isBlank()) {
        when (hit.source) {
            LibrarySearchSource.FAVORITE -> openFavorites(site)
            LibrarySearchSource.IMAGE_FAVORITE, LibrarySearchSource.PAGE_BOOKMARK -> openImageFavorites()
            else -> openHistory()
        }
        return
    }
    when {
        hit.kind == MediaKind.VIDEO.name || hit.source == LibrarySearchSource.TIME_BOOKMARK ->
            openVideo(
                site, hit.mediaId, hit.url, title = hit.title,
                startPositionMs = hit.positionMs.takeIf { hit.source == LibrarySearchSource.TIME_BOOKMARK && it >= 0 },
                offlineOnly = site.isLocal,
            )
        hit.kind == MediaKind.AUDIO.name ->
            openAudioWork(site, hit.mediaId, hit.url, title = hit.title)
        hit.kind == MediaKind.NOVEL.name ->
            openNovel(site, hit.mediaId, hit.url, title = hit.title)
        hit.pageNumber > 0 -> openReader(site, hit.mediaId, hit.url, startPage = hit.pageNumber, offlineOnly = site.isLocal)
        else -> openGallery(site, hit.mediaId, hit.url)
    }
}
