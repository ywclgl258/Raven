package com.raven.app.feature.library

import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId

internal class RecordingLibraryNavigator : LibraryNavigator {
    var audioRoute: RavenRoute.AudioWork? = null
    override fun openAudioWork(siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String, queueToken: String?) {
        audioRoute = RavenRoute.AudioWork(siteId.value, mediaId, url, title, coverUrl, queueToken)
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

    override fun openShelfDetail(shelfId: String) = Unit

    override fun openDownloads(siteId: SiteId?) = Unit

    override fun openFavorites(siteId: SiteId?) = Unit

    override fun openStats() = Unit

    override fun openImageFavorites() = Unit

    override fun openSubscriptions(siteId: SiteId?) = Unit

    override fun openGlobalInbox() = Unit

    override fun openLocalLibrary() = Unit

    override fun openSettings() = Unit

    override fun openBlockedTerms(siteId: SiteId) = Unit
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
    ) = Unit

    override fun openGallery(siteId: SiteId, mediaId: String, url: String) = Unit

    override fun openReader(
        siteId: SiteId,
        mediaId: String,
        url: String,
        startPage: Int,
        offlineOnly: Boolean,
        queueToken: String?,
    ) = Unit
}
