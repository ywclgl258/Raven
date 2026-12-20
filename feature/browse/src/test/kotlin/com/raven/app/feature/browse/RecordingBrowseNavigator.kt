package com.raven.app.feature.browse

import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId

internal class RecordingBrowseNavigator : BrowseNavigator {
    data class ReaderOpen(val siteId: SiteId, val mediaId: String, val url: String, val startPage: Int)
    data class NovelOpen(
        val siteId: SiteId,
        val mediaId: String,
        val url: String,
        val title: String,
        val coverUrl: String,
        val notice: String,
    )

    data class GalleryOpen(val siteId: SiteId, val mediaId: String, val url: String)

    val readerOpens = mutableListOf<ReaderOpen>()
    val novelOpens = mutableListOf<NovelOpen>()
    val galleryOpens = mutableListOf<GalleryOpen>()
    val novelReaderOpens = mutableListOf<RavenRoute.NovelReader>()

    override fun openVideo(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String) = Unit
    override fun openAudioWork(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
        showDownloadOptions: Boolean,
    ) = Unit

    override fun openGallery(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String) {
        galleryOpens += GalleryOpen(siteId, mediaId, url)
    }
    override fun openNovel(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
        notice: String,
    ) {
        novelOpens += NovelOpen(siteId, mediaId, url, title, coverUrl, notice)
    }

    override fun openNovelReader(
        siteId: SiteId,
        mediaId: String,
        novelUrl: String,
        chapterId: String,
        chapterUrl: String,
        novelTitle: String,
        coverUrl: String,
    ) {
        novelReaderOpens += RavenRoute.NovelReader(
            siteId.value, mediaId, novelUrl, chapterId, chapterUrl, novelTitle, coverUrl,
        )
    }

    override fun openReader(siteId: SiteId, mediaId: String, url: String, startPage: Int, offlineOnly: Boolean) {
        readerOpens += ReaderOpen(siteId, mediaId, url, startPage)
    }

    override fun openSiteFeed(route: RavenRoute.SiteFeed) = Unit
    override fun openSiteDirectory(siteId: SiteId, section: String) = Unit
    override fun openSiteFunctions(siteId: SiteId) = Unit
    override fun openSearch(initialQuery: String?, crossSite: Boolean, sourceSiteId: SiteId?) = Unit
    override fun openSiteAccount(siteId: SiteId) = Unit
    override fun openFavorites(siteId: SiteId?) = Unit
    override fun openHistory() = Unit
    override fun openDownloads(siteId: SiteId?) = Unit
    override fun openSubscriptions(siteId: SiteId?) = Unit
    override fun openSettings() = Unit
    override fun navigateBack() = Unit
}
