package com.raven.app.feature.player

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef

/**
 * Decoupled navigation and host window contract for `:feature:player`.
 *
 * `:app`'s `PlayerActivity` wires these callbacks to PiP, orientation/system-bars fullscreen,
 * window brightness, external browser intents, and `MainActivity` (`FLAG_ACTIVITY_CLEAR_TOP`).
 */
interface PlayerNavigator {
    fun openTagFeed(siteId: SiteId, tag: TagRef)

    fun openAuthorFeed(siteId: SiteId, author: AuthorRef)

    fun openCrossSiteWorkSearch(siteId: SiteId, query: String) {}

    fun openCrossSiteSearch(siteId: SiteId, query: String) = openCrossSiteWorkSearch(siteId, query)

    fun openAudioFromQueue(item: MediaItem, queueToken: String)

    fun openExternalUrl(url: String)

    fun openSitePlayerPage(url: String) = openExternalUrl(url)

    fun openGallery(
        siteId: SiteId,
        mediaId: String,
        url: String,
        offlineOnly: Boolean = false,
        queueToken: String? = null,
    )

    fun requestPip(aspectRatio: Pair<Int, Int>?)

    fun requestFullscreen(landscape: Boolean)

    fun exitFullscreen()

    /** Applies the session-level orientation lock; [PlayerOrientationLock.AUTO] restores the host policy. */
    fun applyOrientationLock(lock: PlayerOrientationLock) {}

    /** Prevent automatic PiP from covering the document picker. */
    fun setDocumentPickerOpen(open: Boolean) {}

    /** Sets Activity window brightness (`0.01f..1.0f`, or `< 0f` for system default). */
    fun setWindowBrightness(value: Float)

    fun onClose()

    /** Optional hook when a site requires login before playing a video. */
    fun openSiteAccount(siteId: SiteId) {}

    /** Strategy C1: opens visible human challenge verification for sites declaring `CHALLENGE_VERIFICATION`. */
    fun openSiteChallenge(siteId: SiteId, targetUrl: String? = null) {}

    fun openLocalLibrary()

    /** Optional hook when switching videos in-place so the host Activity can keep metadata fresh. */
    fun onActiveMediaChanged(args: PlayerLaunchArgs) {}

    /**
     * Suppresses the next automatic PiP or background-audio handoff (e.g., when handing playback
     * off to an external system/third-party video player).
     */
    fun suppressAutoPipAndBackgroundOnce() {}
}
