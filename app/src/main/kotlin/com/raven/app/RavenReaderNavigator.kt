package com.raven.app

import android.net.Uri
import androidx.navigation.NavHostController
import com.raven.app.core.common.crossSiteWorkQuery
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.library.LibraryNavigator
import com.raven.app.feature.player.PlayerLaunchArgs
import com.raven.app.feature.reader.ReaderNavigator
import com.raven.app.feature.reader.ReaderWindowSession
import com.raven.app.feature.reader.openQueueItem

internal class RavenReaderNavigator(
    private val navController: NavHostController,
    private val siteRegistry: SiteRegistry,
    private val hostActions: MainActivityHostActions,
    private val navigateReaderRoute: (RavenRoute.Reader) -> Unit,
    private val libraryNavigator: LibraryNavigator,
) : ReaderNavigator {
    override val fileProviderAuthority: String
        get() = hostActions.fileProviderAuthority

    override fun openReader(
        siteId: SiteId,
        mediaId: String,
        url: String,
        startPage: Int,
        offlineOnly: Boolean,
        queueToken: String?,
        parent: RavenRoute.ReaderParent?,
    ) {
        navigateReaderRoute(
            RavenRoute.Reader(
                siteId = siteId.value,
                mediaId = mediaId,
                url = url,
                startPage = startPage,
                offlineOnly = offlineOnly,
                queueToken = queueToken,
                parent = parent,
            ),
        )
    }

    override fun openVideo(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
    ) {
        hostActions.launchPlayer(
            PlayerLaunchArgs(
                siteId = siteId,
                mediaId = mediaId,
                url = url,
                title = title,
                coverUrl = coverUrl,
            ),
        )
    }

    override fun openAudioWork(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
    ) {
        navController.navigate(
            RavenRoute.AudioWork(
                siteId = siteId.value,
                mediaId = mediaId,
                url = url,
                title = title,
                coverUrl = coverUrl,
            ),
        ) {
            launchSingleTop = true
        }
    }

    override suspend fun deliverQueueItem(item: MediaItem, queueToken: String, offlineOnly: Boolean): Boolean {
        if (item.kind.isVideo) {
            return hostActions.launchQueuedPlayer(
                PlayerLaunchArgs.fromMediaItem(item, offlineOnly = offlineOnly, queueToken = queueToken),
            )
        }
        if (offlineOnly && item.kind.isAudio) return false
        return hostActions.deliverQueuedMedia(item.siteId, item.id) {
            openQueueItem(item, queueToken = queueToken, offlineOnly = offlineOnly)
        }
    }

    override fun openQueueAudioWork(
        siteId: SiteId, mediaId: String, url: String, title: String, coverUrl: String,
        offlineOnly: Boolean, queueToken: String,
    ) {
        if (!offlineOnly) libraryNavigator.openAudioWork(siteId, mediaId, url, title, coverUrl, queueToken)
    }

    // Mixed gallery→video queue: preserve the offline flag and queue token so the player
    // does not re-query online metadata and can continue along the same queue.
    override fun openQueueVideo(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
        offlineOnly: Boolean,
        queueToken: String,
    ) {
        hostActions.launchPlayer(
            PlayerLaunchArgs(
                siteId = siteId,
                mediaId = mediaId,
                url = url,
                title = title,
                coverUrl = coverUrl,
                offlineOnly = offlineOnly,
                queueToken = queueToken,
            ),
        )
    }

    override fun openGallery(
        siteId: SiteId,
        mediaId: String,
        url: String,
        offlineOnly: Boolean,
        queueToken: String?,
        parent: RavenRoute.ReaderParent?,
    ) = openGallery(siteId, mediaId, url, offlineOnly, queueToken, parent, title = "", coverUrl = "")

    override fun openGallery(
        siteId: SiteId,
        mediaId: String,
        url: String,
        offlineOnly: Boolean,
        queueToken: String?,
        parent: RavenRoute.ReaderParent?,
        title: String,
        coverUrl: String,
    ) {
        if (!queueToken.isNullOrBlank()) {
            navigateReaderRoute(
                RavenRoute.Reader(
                    siteId = siteId.value,
                    mediaId = mediaId,
                    url = url,
                    offlineOnly = offlineOnly,
                    queueToken = queueToken,
                    parent = parent,
                ),
            )
        } else {
            navController.navigate(
                RavenRoute.GalleryDetail(
                    siteId = siteId.value,
                    mediaId = mediaId,
                    url = url,
                    offlineOnly = offlineOnly,
                    parent = parent,
                    title = title,
                    coverUrl = coverUrl,
                ),
            )
        }
    }

    override fun openTagFeed(siteId: SiteId, tag: TagRef) {
        navController.navigate(
            MainActivityIntentContract.resolveTagRoute(siteRegistry, siteId, tag),
        )
    }

    override fun openAuthorFeed(siteId: SiteId, author: AuthorRef) {
        navController.navigate(
            MainActivityIntentContract.resolveAuthorFeedRoute(siteRegistry, siteId, author),
        )
    }

    override fun openTagSearch(tag: TagRef, crossSite: Boolean, sourceSiteId: SiteId?) {
        navController.navigate(tagSearchRoute(tag, crossSite, sourceSiteId)) {
            launchSingleTop = true
        }
    }

    override fun openWorkSearch(item: MediaItem) {
        val query = crossSiteWorkQuery(item.title).ifBlank { item.author?.name.orEmpty() }
        if (query.isBlank()) return
        navController.navigate(
            RavenRoute.Search(
                initialQuery = query,
                crossSite = true,
                sourceSiteId = item.siteId.value,
                initialMediaKind = item.kind.name,
            ),
        ) { launchSingleTop = true }
    }

    override fun openAuthorSearch(author: AuthorRef, crossSite: Boolean, sourceSiteId: SiteId?) {
        navController.navigate(authorSearchRoute(author, crossSite, sourceSiteId)) {
            launchSingleTop = true
        }
    }
    override fun openSiteAccount(siteId: SiteId) {
        navController.navigate(RavenRoute.SiteAccount(siteId = siteId.value)) {
            launchSingleTop = true
        }
    }

    override fun openSiteChallenge(siteId: SiteId, targetUrl: String?) {
        hostActions.launchChallengeVerification(siteId, targetUrl)
    }

    override fun openGalleryUnlock(siteId: SiteId, albumUrl: String) {
        hostActions.launchGalleryUnlock(siteId, albumUrl)
    }

    override fun setSystemBarsVisible(visible: Boolean) {
        hostActions.setSystemBarsVisible(visible)
    }

    override fun setReaderBrightness(value: Float) {
        hostActions.setReaderBrightness(value)
    }

    override fun setKeepScreenOn(enabled: Boolean) {
        hostActions.setKeepScreenOn(enabled)
    }

    override fun acquireWindowSession(
        sessionToken: String,
        fallbackRegisterVolumeKeyHandler: (((up: Boolean, isLongPress: Boolean) -> Boolean)?) -> Unit,
    ): ReaderWindowSession = hostActions.acquireReaderWindowSession(sessionToken)

    override fun shareFiles(uris: List<Uri>, mimeType: String, subject: String) {
        hostActions.shareFiles(uris, mimeType, subject)
    }

    override fun navigateBack() {
        navController.popBackStack()
    }
}
