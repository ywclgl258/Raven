package com.raven.app

import android.content.Intent
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.feature.player.PlayerLaunchArgs
import com.raven.app.feature.player.PlayerNavigator
import com.raven.app.feature.player.PlayerOrientationLock
import com.raven.app.feature.settings.auth.SiteAuthActivity

internal fun PlayerActivity.createPlayerNavigator(): PlayerNavigator = object : PlayerNavigator {
    private var orientationLock = PlayerOrientationLock.AUTO
    private var fullscreenLandscape = true

    override fun openTagFeed(siteId: SiteId, tag: TagRef) {
        openVideoLookup(MainActivityIntentContract.resolveTagRoute(siteRegistry, siteId, tag))
    }

    override fun openAuthorFeed(siteId: SiteId, author: AuthorRef) {
        openVideoLookup(MainActivityIntentContract.resolveAuthorFeedRoute(siteRegistry, siteId, author))
    }

    override fun openCrossSiteWorkSearch(siteId: SiteId, query: String) {
        openVideoLookup(
            RavenRoute.Search(
                initialQuery = query,
                crossSite = true,
                sourceSiteId = siteId.value,
                initialMediaKind = MediaKind.VIDEO.name,
            ),
        )
    }

    override fun openCrossSiteSearch(siteId: SiteId, query: String) {
        openVideoLookup(
            RavenRoute.Search(
                initialQuery = query,
                crossSite = true,
                sourceSiteId = siteId.value,
            ),
        )
    }

    override fun openExternalUrl(url: String) = openPlaybackPage(url, inBrowserTab = false)

    override fun openSitePlayerPage(url: String) = openPlaybackPage(url, inBrowserTab = true)

    private fun openPlaybackPage(url: String, inBrowserTab: Boolean) {
        if (!UrlSanitizer.isSafeHttpUrl(url, allowHttp = !inBrowserTab)) {
            hostNotices.tryEmit(HostNotice("已拦截不安全的外部链接协议"))
            return
        }
        suppressAutoPipOnce = true
        suppressBackgroundAudioOnce = true
        updatePipParams()
        runCatching {
            val uri = url.toUri()
            if (inBrowserTab) {
                CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(this@createPlayerNavigator, uri)
            } else {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            }
        }.onFailure {
            suppressAutoPipOnce = false
            suppressBackgroundAudioOnce = false
            updatePipParams()
            hostNotices.tryEmit(HostNotice("无法打开外部链接"))
        }
    }

    override fun openAudioFromQueue(item: com.raven.app.core.model.MediaItem, queueToken: String) {
        navigateBackToMain(RavenRoute.AudioWork(item.siteId.value, item.id, item.url, item.title, item.coverUrl, queueToken))
    }

    override fun openGallery(
        siteId: SiteId,
        mediaId: String,
        url: String,
        offlineOnly: Boolean,
        queueToken: String?,
    ) {
        if (!queueToken.isNullOrBlank()) {
            navigateBackToMain(
                RavenRoute.Reader(
                    siteId = siteId.value,
                    mediaId = mediaId,
                    url = url,
                    offlineOnly = offlineOnly,
                    queueToken = queueToken,
                ),
            )
        } else {
            navigateBackToMain(
                RavenRoute.GalleryDetail(
                    siteId = siteId.value,
                    mediaId = mediaId,
                    url = url,
                ),
            )
        }
    }

    override fun openSiteAccount(siteId: SiteId) {
        navigateBackToMain(RavenRoute.SiteAccount(siteId = siteId.value))
    }

    override fun openSiteChallenge(siteId: SiteId, targetUrl: String?) {
        val descriptor = siteRegistry.get(siteId)?.descriptor ?: return
        if (descriptor.hasCapability(SiteCapability.CHALLENGE_VERIFICATION)) {
            suppressAutoPipOnce = true
            suppressBackgroundAudioOnce = true
            updatePipParams()
            runCatching {
                startActivity(SiteAuthActivity.createChallengeIntent(this@createPlayerNavigator, siteId, targetUrl))
            }.onFailure {
                suppressAutoPipOnce = false
                suppressBackgroundAudioOnce = false
                updatePipParams()
                hostNotices.tryEmit(HostNotice("无法打开安全验证页面"))
            }
            return
        }
        val url = targetUrl?.let(UrlSanitizer::parseUriOrNull)?.takeIf {
            it.scheme.equals("https", ignoreCase = true) && it.rawUserInfo == null &&
                (it.port == -1 || it.port == 443) && it.host?.let(descriptor::matchesHost) == true
        } ?: run { hostNotices.tryEmit(HostNotice("无法打开站点的官方 HTTPS 页面")); return }
        openExternalUrl(url.toASCIIString())
    }

    override fun openLocalLibrary() {
        if (isFinishing || appLockCoordinator.state.value.isLocked || !canAccessPlayback()) return
        suppressAutoPipAndBackgroundOnce()
        navigateBackToMain(RavenRoute.LocalLibrary)
    }

    override fun requestPip(aspectRatio: Pair<Int, Int>?) {
        enterPipMode(aspectRatio)
    }

    override fun setDocumentPickerOpen(open: Boolean) {
        documentPickerOpen = open
        updatePipParams()
    }

    override fun requestFullscreen(landscape: Boolean) {
        isFullscreen = true
        fullscreenLandscape = landscape
        applyOrientation()
        window.showSystemBars(false)
    }

    override fun exitFullscreen() {
        isFullscreen = false
        applyOrientation()
        window.showSystemBars(true)
    }

    override fun applyOrientationLock(lock: PlayerOrientationLock) {
        orientationLock = lock
        applyOrientation()
    }

    private fun applyOrientation() {
        requestedOrientation = when (orientationLock) {
            PlayerOrientationLock.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            PlayerOrientationLock.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            PlayerOrientationLock.AUTO -> when {
                !isFullscreen -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                fullscreenLandscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }
        }
    }

    override fun setWindowBrightness(value: Float) = window.applyMediaBrightness(value)

    override fun onActiveMediaChanged(args: PlayerLaunchArgs) {
        activeLaunchArgs = args
        if (!canExposePlayback()) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        updatePipParams()
        args.writeToIntent(intent)
    }

    override fun suppressAutoPipAndBackgroundOnce() {
        suppressAutoPipOnce = true
        suppressBackgroundAudioOnce = true
        updatePipParams()
    }

    override fun onClose() {
        finish()
    }
}

private fun PlayerActivity.openVideoLookup(results: RavenRoute.LookupResults) {
    val args = activeLaunchArgs ?: initialLaunchArgs ?: return
    val position = playbackController.state.value.takeIf {
        it.isInitialized && it.siteId == args.siteId && it.mediaId == args.mediaId
    }?.positionMs ?: args.startPositionMs
    val detail = RavenRoute.VideoDetail(
        args.siteId.value, args.mediaId, args.url, args.title, args.coverUrl,
        args.offlineOnly, args.queueToken, position,
    )
    navigateBackToMain(RavenRoute.VideoLookup(detail, results))
}

internal fun RavenRoute.VideoDetail.toPausedPlayerArgs() = PlayerLaunchArgs(
    siteId = SiteId.of(siteId), mediaId = mediaId, url = url, title = title, coverUrl = coverUrl,
    autoplay = false, offlineOnly = offlineOnly, queueToken = queueToken, startPositionMs = positionMs,
)

private fun PlayerActivity.navigateBackToMain(route: RavenRoute) {
    suppressAutoPipOnce = true
    startActivity(MainActivityIntentContract.createNavigateIntent(this, route))
    finish()
}
