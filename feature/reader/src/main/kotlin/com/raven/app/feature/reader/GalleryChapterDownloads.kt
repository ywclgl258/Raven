package com.raven.app.feature.reader

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.FavoriteItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Favorites + tag subscriptions + cached tags + dictionary revision for one site. */
internal data class SitePersonalSnapshot(
    val favorites: List<FavoriteItem>,
    val subscribedSlugs: Set<String>,
    val cachedTagsByKey: Map<String, List<TagRef>>,
    val dictionaryRevision: Long,
)

/**
 * Site-wide completed downloads for the gallery detail chapter picker. Kept as a top-level helper
 * so both the detail observer and the reader chapter sheet share one projection.
 */
internal fun observeCompletedChapterDownloads(
    scope: CoroutineScope,
    dispatchers: AppDispatchers,
    gateway: GalleryDownloadGateway,
    siteId: SiteId,
    onCompleted: (Set<String>) -> Unit,
) {
    scope.launch(dispatchers.main) {
        gateway.observeBySite(siteId).collectLatest { items ->
            onCompleted(items.filter { it.status == DownloadStatus.COMPLETED }.mapTo(hashSetOf()) { it.mediaId })
        }
    }
}
