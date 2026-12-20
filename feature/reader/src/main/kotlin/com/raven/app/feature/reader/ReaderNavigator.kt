package com.raven.app.feature.reader

import android.net.Uri
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef

/**
 * Decoupled navigation and host-window callback contract for `:feature:reader`.
 *
 * `:app` wires this to Type-Safe Navigation Compose (`NavController`), `PlayerActivity`,
 * `WindowInsetsControllerCompat`, Activity window brightness / `FLAG_KEEP_SCREEN_ON`,
 * Activity Result SAF contracts, and Android share sheets without any feature-to-feature coupling.
 */
interface ReaderNavigator {
    suspend fun deliverQueueItem(item: MediaItem, queueToken: String, offlineOnly: Boolean): Boolean {
        openQueueItem(item, queueToken, offlineOnly)
        return true
    }

    fun openReader(
        siteId: SiteId,
        mediaId: String,
        url: String,
        startPage: Int = RavenRoute.Reader.UNSPECIFIED_START_PAGE,
        offlineOnly: Boolean = false,
        queueToken: String? = null,
        parent: RavenRoute.ReaderParent? = null,
    )

    fun openVideo(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String = "",
        coverUrl: String = "",
    )

    /**
     * 音声（ASMR）作品跳转。默认 no-op 保持既有宿主 source-compatible；
     * `:app` 宿主实现为在主 Activity 导航内打开音声播放页。
     */
    fun openAudioWork(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String = "",
        coverUrl: String = "",
    ) = Unit

    /**
     * Mixed gallery→audio queue hand-off preserving [offlineOnly] and [queueToken].
     * Defaults to [openAudioWork] so existing hosts stay source-compatible.
     */
    fun openQueueAudioWork(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
        offlineOnly: Boolean,
        queueToken: String,
    ) {
        openAudioWork(
            siteId = siteId,
            mediaId = mediaId,
            url = url,
            title = title,
            coverUrl = coverUrl,
        )
    }

    /**
     * Mixed gallery→video queue hand-off. Defaults keep single-item hosts source-compatible; a
     * queue-aware host overrides this to preserve [offlineOnly] and [queueToken] so a video reached
     * from a gallery queue stays offline and can continue along the same queue instead of reloading
     * online metadata.
     */
    fun openQueueVideo(
        siteId: SiteId,
        mediaId: String,
        url: String,
        title: String,
        coverUrl: String,
        offlineOnly: Boolean,
        queueToken: String,
    ) {
        openVideo(
            siteId = siteId,
            mediaId = mediaId,
            url = url,
            title = title,
            coverUrl = coverUrl,
        )
    }

    fun openTagFeed(
        siteId: SiteId,
        tag: TagRef,
    )

    fun openAuthorFeed(
        siteId: SiteId,
        author: AuthorRef,
    )

    /**
     * Opens unified Search pre-filled with the tag's canonical slug (raw label fallback),
     * either on the active site or across all searchable sites.
     *
     * [sourceSiteId] is the site that owns the tag. Single-site search must target it (not the
     * ambient active site) so a gallery opened from the library still searches its own site.
     */
    fun openTagSearch(
        tag: TagRef,
        crossSite: Boolean,
        sourceSiteId: SiteId? = null,
    )

    /**
     * Opens unified Search pre-filled with the author's display name (id fallback).
     * Gallery Detail author taps use this instead of the site-locked [openAuthorFeed].
     */
    fun openWorkSearch(item: MediaItem) = Unit

    fun openAuthorSearch(
        author: AuthorRef,
        crossSite: Boolean,
        sourceSiteId: SiteId? = null,
    )

    fun openSiteAccount(siteId: SiteId)

    /** Strategy C1 visible verification for `CHALLENGE_VERIFICATION` sites. */
    fun openSiteChallenge(siteId: SiteId, targetUrl: String? = null) {}

    /** Per-page visible verification that unlocks the album's full image set. */
    fun openGalleryUnlock(siteId: SiteId, albumUrl: String) {}
    fun setSystemBarsVisible(visible: Boolean)


    /**
     * Adjusts reader window brightness: negative value (`-1f`) follows system brightness;
     * values in `0f..1f` set explicit screen brightness override.
     */
    fun setReaderBrightness(value: Float)

    fun setKeepScreenOn(enabled: Boolean)

    /**
     * Acquires an ownership-scoped window control session identified by [sessionToken].
     *
     * Prevents transition races where an outgoing reader screen's `onDispose` resets system bars,
     * brightness, keep-screen-on, or volume-key paging after a newly entered reader screen has
     * already taken ownership. Hosts (e.g. `MainActivity`) may override this with host-level token
     * validation; the default implementation enforces token ownership over the legacy callbacks so
     * existing hosts remain 100% source-compatible.
     */
    fun acquireWindowSession(
        sessionToken: String,
        fallbackRegisterVolumeKeyHandler: (((up: Boolean, isLongPress: Boolean) -> Boolean)?) -> Unit = {},
    ): ReaderWindowSession = DefaultReaderWindowSession(
        navigator = this,
        sessionToken = sessionToken,
        registerVolumeKey = fallbackRegisterVolumeKeyHandler,
    )

    fun shareFiles(
        uris: List<Uri>,
        mimeType: String,
        subject: String = "",
    )

    fun navigateBack()

    /**
     * Optional navigation hook for opening related galleries from Gallery Detail.
     * Defaults to no-op so hosts implementing the core 12 callbacks remain source-compatible.
     */
    fun openGallery(
        siteId: SiteId,
        mediaId: String,
        url: String,
        offlineOnly: Boolean = false,
        queueToken: String? = null,
        parent: RavenRoute.ReaderParent? = null,
    ) = Unit

    fun openGallery(
        siteId: SiteId,
        mediaId: String,
        url: String,
        offlineOnly: Boolean,
        queueToken: String?,
        parent: RavenRoute.ReaderParent?,
        title: String,
        coverUrl: String,
    ) = openGallery(siteId, mediaId, url, offlineOnly, queueToken, parent)

    /** Optional `FileProvider` authority for image sharing (null → `"${context.packageName}.fileprovider"`). */
    val fileProviderAuthority: String?
        get() = null
}
