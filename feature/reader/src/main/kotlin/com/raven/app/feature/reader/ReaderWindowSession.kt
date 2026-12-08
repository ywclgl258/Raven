package com.raven.app.feature.reader

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute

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

internal class DefaultReaderWindowSession(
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
