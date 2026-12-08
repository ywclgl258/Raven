package com.raven.app.core.media.reader

import com.raven.app.core.media.download.GalleryDownloadQuality
import com.raven.app.core.media.storage.StorageLayout
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Session-scoped download bridge: batches `links.json` writes once per book instead of the
 * O(n²) per-page rewrite. Kept out of [GalleryPageRepository] to stay inside the file-size budget.
 */
internal fun GalleryPageRepository.openDownloadLinkSession(
    item: MediaItem,
    layout: StorageLayout = downloadLayout(),
): DownloadLinkSession = downloads.openLinkSession(offline.bookFolder(item.siteId, item.id, layout))

internal suspend fun GalleryPageRepository.downloadPageInSession(
    detail: GalleryDetail,
    pageIndex: Int,
    layout: StorageLayout,
    preferOriginal: Boolean,
    quality: GalleryDownloadQuality?,
    session: DownloadLinkSession,
): Pair<GalleryPage, Long> = withContext(Dispatchers.IO) {
    downloads.download(detail, pageIndex, layout, preferOriginal, quality, session)
}
