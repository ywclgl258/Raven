package com.raven.app.feature.reader

import com.raven.app.core.media.reader.OfflineGallerySnapshot
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.RavenRoute
import java.util.concurrent.atomic.AtomicReference

internal data class PreparedReaderChapter(
    val item: MediaItem,
    val snapshot: OfflineGallerySnapshot,
    val pageLinks: Map<Int, GalleryPage>,
    val preferOriginal: Boolean,
    val catalog: List<MediaItem>,
)

/** Holds the prepared chapter between two consecutive Reader destinations. */
internal class ReaderChapterHandoff {
    private val pending = AtomicReference<PreparedReaderChapter?>()

    fun offer(chapter: PreparedReaderChapter) {
        pending.set(chapter)
    }

    fun take(route: RavenRoute.Reader): PreparedReaderChapter? = pending.getAndSet(null)?.takeIf {
        !route.offlineOnly && route.siteId == it.item.siteId.value &&
            route.mediaId == it.item.id && route.url == it.item.url
    }

    fun discard(chapter: PreparedReaderChapter) {
        pending.compareAndSet(chapter, null)
    }
}
