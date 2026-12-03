package com.raven.app.feature.reader

import com.raven.app.core.media.download.DownloadCoordinator
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.Flow

/**
 * Abstraction over [DownloadCoordinator] for observing and enqueueing gallery downloads.
 */
interface GalleryDownloadGateway {
    fun observeByMedia(siteId: SiteId, mediaId: String): Flow<List<DownloadItem>>

    suspend fun enqueueGallery(
        item: MediaItem,
        selectedPages: Collection<Int>? = null,
        groupName: String = "",
        recheckSavedPages: Boolean = false,
        preferOriginal: Boolean? = null,
    ): DownloadItem
}

/**
 * Production [GalleryDownloadGateway] delegating directly to [DownloadCoordinator].
 */
class CoordinatorGalleryDownloadGateway(
    private val coordinator: DownloadCoordinator,
) : GalleryDownloadGateway {
    override fun observeByMedia(siteId: SiteId, mediaId: String): Flow<List<DownloadItem>> =
        coordinator.observeByMedia(siteId, mediaId)

    override suspend fun enqueueGallery(
        item: MediaItem,
        selectedPages: Collection<Int>?,
        groupName: String,
        recheckSavedPages: Boolean,
        preferOriginal: Boolean?,
    ): DownloadItem = coordinator.enqueueGallery(
        item = item,
        selectedPages = selectedPages,
        groupName = groupName,
        recheckSavedPages = recheckSavedPages,
        preferOriginal = preferOriginal,
    )
}
