package com.raven.app.feature.library

import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId

internal class RecordingLibraryNavigator : LibraryNavigator {
    data class VideoOpen(
        val siteId: SiteId,
        val mediaId: String,
        val url: String,
        val title: String,
        val coverUrl: String,
        val offlineOnly: Boolean,
        val queueToken: String?,
        val startPositionMs: Long?,
        val autoplay: Boolean = true,
    )

    data class ReaderOpen(
        val siteId: SiteId,
        val mediaId: String,
        val url: String,
        val startPage: Int,
        val offlineOnly: Boolean,
        val queueToken: String?,
    )

    data class GalleryOpen(
        val siteId: SiteId,
        val mediaId: String,
        val url: String,
        val offlineOnly: Boolean = false,
    )

    data class NovelOpen(
        val siteId: SiteId,
        val mediaId: String,
        val url: String,
        val title: String,
        val coverUrl: String,
        val notice: String = "",
        val offlineOnly: Boolean = false,
    )

    val videoOpens = mutableListOf<VideoOpen>()
    val readerOpens = mutableListOf<ReaderOpen>()
    val galleryOpens = mutableListOf<GalleryOpen>()
    val novelOpens = mutableListOf<NovelOpen>()
    val novelReaderOpens = mutableListOf<RavenRoute.NovelReader>()
    var settingsCount: Int = 0
    val downloadsOpens = mutableListOf<SiteId?>()
    var localLibraryOpens: Int = 0
    var audioRoute: RavenRoute.AudioWork? = null
    override fun openAudioWork(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
        queueToken: String?,
        offlineOnly: Boolean,
    ) {
        audioRoute = RavenRoute.AudioWork(siteId.value, mediaId, url, title, coverUrl, queueToken, offlineOnly = offlineOnly)
    }

    var historyCount: Int = 0
    var openedSmartShelfId: String? = null
    var openedSiteAccountId: SiteId? = null

    override fun openHistory() {
        historyCount += 1
    }

    override fun openSmartShelfDetail(smartShelfId: String) {
        openedSmartShelfId = smartShelfId
    }

    override fun openSiteAccount(siteId: SiteId) {
        openedSiteAccountId = siteId
    }

    override fun openSiteFeed(route: RavenRoute.SiteFeed) = Unit

    override fun openSiteFunctions(siteId: SiteId) = Unit

    override fun openSiteDirectory(siteId: SiteId, section: String) = Unit

    override fun openSearch(initialQuery: String?, crossSite: Boolean, sourceSiteId: SiteId?) = Unit

    override fun openSavedSearch(id: String) = Unit

    override fun openShelfDetail(shelfId: String) = Unit

    override fun openDownloads(siteId: SiteId?) {
        downloadsOpens += siteId
    }

    override fun openFavorites(siteId: SiteId?) = Unit

    override fun openStats() = Unit

    override fun openImageFavorites() = Unit

    override fun openSubscriptions(siteId: SiteId?) = Unit

    override fun openGlobalInbox() = Unit

    override fun openLocalLibrary() {
        localLibraryOpens += 1
    }

    override fun openSettings() {
        settingsCount += 1
    }

    override fun openTagDictionary() = Unit
    override fun openStorageHealth() = Unit
    override fun openLanSync() = Unit
    override fun openBackupRestore() = Unit
    override fun navigateBack() = Unit

    override fun openVideo(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
        offlineOnly: Boolean,
        queueToken: String?,
        startPositionMs: Long?,
        autoplay: Boolean,
    ) {
        videoOpens += VideoOpen(siteId, mediaId, url, title, coverUrl, offlineOnly, queueToken, startPositionMs, autoplay)
    }

    override fun openNovel(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
        notice: String,
        offlineOnly: Boolean,
    ) {
        novelOpens += NovelOpen(siteId, mediaId, url, title, coverUrl, notice, offlineOnly)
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

    override fun openGallery(
        siteId: SiteId,
        mediaId: String,
        url: String,
        offlineOnly: Boolean,
        title: String,
        coverUrl: String,
    ) {
        galleryOpens += GalleryOpen(siteId, mediaId, url, offlineOnly)
    }

    override fun openReader(
        siteId: SiteId,
        mediaId: String,
        url: String,
        startPage: Int,
        offlineOnly: Boolean,
        queueToken: String?,
    ) {
        readerOpens += ReaderOpen(siteId, mediaId, url, startPage, offlineOnly, queueToken)
    }
}
