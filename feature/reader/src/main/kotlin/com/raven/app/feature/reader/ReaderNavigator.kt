package com.raven.app.feature.reader

import android.net.Uri
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.MediaItem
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

    /** Optional `FileProvider` authority for image sharing (null → `"${context.packageName}.fileprovider"`). */
    val fileProviderAuthority: String?
        get() = null
}

/**
 * Opens a [MediaItem] from a sequential reading/playback queue according to its [MediaItem.kind]
 * with zero site-ID branching.
 */
fun ReaderNavigator.openQueueItem(
    item: MediaItem,
    queueToken: String,
    offlineOnly: Boolean,
) {
    if (item.kind.isVideo) {
        // Use the queue-aware overload so the video inherits the offline flag and queue token the
        // gallery branch passes. The plain `openVideo` drops both and would re-query online data.
        openQueueVideo(
            siteId = item.siteId,
            mediaId = item.id,
            url = item.url,
            title = item.title,
            coverUrl = item.coverUrl,
            offlineOnly = offlineOnly,
            queueToken = queueToken,
        )
    } else if (item.kind.isAudio) {
        openQueueAudioWork(
            siteId = item.siteId,
            mediaId = item.id,
            url = item.url,
            title = item.title,
            coverUrl = item.coverUrl,
            offlineOnly = offlineOnly,
            queueToken = queueToken,
        )
    } else {
        openReader(
            siteId = item.siteId,
            mediaId = item.id,
            url = item.url,
            offlineOnly = offlineOnly,
            queueToken = queueToken,
        )
    }
}
/**
 * Resolves a known work-level identity for [detail], preferring an explicitly supplied route
 * parent so series identity survives chapter details without catalogue metadata.
 */
fun resolveReaderParent(
    detail: GalleryDetail,
    explicit: RavenRoute.ReaderParent? = null,
): RavenRoute.ReaderParent? {
    explicit?.takeIf { it.seriesId.isNotBlank() }?.let { return it }
    val item = detail.item
    val extras = item.extra
    val explicitSeriesId = listOf("seriesId", "comicId", "albumId")
        .firstNotNullOfOrNull { key -> extras[key]?.trim()?.takeIf(String::isNotBlank) }
    val hasCatalogue = !detail.chaptersUrl.isNullOrBlank()
    val compositeSeriesId = item.id.substringBefore(':').takeIf {
        item.id.contains(':') && it.isNotBlank()
    }
    val seriesId = explicitSeriesId
        ?: compositeSeriesId
        ?: item.id.takeIf { hasCatalogue && it.isNotBlank() }
        ?: return null
    val seriesUrl = detail.chaptersUrl?.substringBefore('#')?.trim()?.takeIf(String::isNotBlank)
        ?: item.url.substringBefore("/chapter/").trimEnd('/').takeIf(String::isNotBlank)
        ?: item.url.takeIf(String::isNotBlank)
        ?: return null
    val seriesTitle = listOf("seriesTitle", "comicTitle", "comicName")
        .firstNotNullOfOrNull { key -> extras[key]?.trim()?.takeIf(String::isNotBlank) }
        ?: item.title.substringBefore(" · ").trim().takeIf(String::isNotBlank)
        ?: item.title.trim().takeIf(String::isNotBlank)
        ?: return null
    return RavenRoute.ReaderParent(seriesId = seriesId, title = seriesTitle, url = seriesUrl)
}

/**
 * Token-scoped host window controller acquired by a single [ReaderScreen] composition.
 * Only the current session owner may mutate or release Activity-wide window attributes.
 */
interface ReaderWindowSession {
    val sessionToken: String
    fun setSystemBarsVisible(visible: Boolean)
    fun setReaderBrightness(value: Float)
    fun setKeepScreenOn(enabled: Boolean)
    fun registerVolumeKeyHandler(handler: ((up: Boolean, isLongPress: Boolean) -> Boolean)?)
    fun release()
}

/**
 * In-process ownership registry backing [DefaultReaderWindowSession] so rapid reader-to-reader
 * transitions never allow a departing screen's `onDispose` to clobber the incoming screen's
 * window brightness, keep-screen-on flag, system bars, or volume-key listener.
 */
internal object ReaderWindowOwnership {
    private val lock = Any()
    private var activeToken: String? = null

    fun acquire(token: String) {
        synchronized(lock) {
            activeToken = token
        }
    }

    fun isOwner(token: String): Boolean = synchronized(lock) { activeToken == token }

    fun release(token: String): Boolean = synchronized(lock) {
        if (activeToken == token) {
            activeToken = null
            true
        } else {
            false
        }
    }

    internal fun resetForTest() {
        synchronized(lock) { activeToken = null }
    }
}

private class DefaultReaderWindowSession(
    private val navigator: ReaderNavigator,
    override val sessionToken: String,
    private val registerVolumeKey: (((up: Boolean, isLongPress: Boolean) -> Boolean)?) -> Unit,
) : ReaderWindowSession {
    init {
        ReaderWindowOwnership.acquire(sessionToken)
    }

    override fun setSystemBarsVisible(visible: Boolean) {
        if (ReaderWindowOwnership.isOwner(sessionToken)) {
            navigator.setSystemBarsVisible(visible)
        }
    }

    override fun setReaderBrightness(value: Float) {
        if (ReaderWindowOwnership.isOwner(sessionToken)) {
            navigator.setReaderBrightness(value)
        }
    }

    override fun setKeepScreenOn(enabled: Boolean) {
        if (ReaderWindowOwnership.isOwner(sessionToken)) {
            navigator.setKeepScreenOn(enabled)
        }
    }

    override fun registerVolumeKeyHandler(handler: ((up: Boolean, isLongPress: Boolean) -> Boolean)?) {
        if (ReaderWindowOwnership.isOwner(sessionToken)) {
            registerVolumeKey(handler)
        }
    }

    override fun release() {
        if (ReaderWindowOwnership.release(sessionToken)) {
            registerVolumeKey(null)
            navigator.setSystemBarsVisible(true)
            navigator.setReaderBrightness(-1f)
            navigator.setKeepScreenOn(false)
        }
    }
}
