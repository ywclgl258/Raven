package com.raven.app.feature.player

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

internal suspend fun loadAudioWorkDetail(
    siteRegistry: SiteRegistry,
    siteId: SiteId,
    route: RavenRoute.AudioWork,
): VideoDetail {
    val plugin = siteRegistry.get(siteId)
        ?: throw SiteException.Unsupported("站点不可用：${route.siteId}")
    val source = plugin.videoSource
        ?: throw SiteException.Unsupported("站点不提供音声详情解析：${route.siteId}")
    val url = route.url.ifBlank {
        throw SiteException.Unsupported("缺少音声作品地址")
    }
    return source.loadVideoDetail(url)
}

internal suspend fun loadSavedAudioProgress(
    historyRepository: HistoryRepository?,
    dispatchers: AppDispatchers,
    siteId: SiteId,
    resolvedMediaId: String,
    routeMediaId: String,
): WatchProgress? {
    val repo = historyRepository ?: return null
    return runCatching {
        withContext(dispatchers.io) {
            repo.getWatchProgress(siteId, resolvedMediaId)
                ?: if (resolvedMediaId != routeMediaId) repo.getWatchProgress(siteId, routeMediaId) else null
        }
    }.onFailure { if (it is CancellationException) throw it }.getOrNull()
}

internal fun resolveAudioMediaItem(
    detailItem: MediaItem?,
    siteId: SiteId,
    route: RavenRoute.AudioWork,
): MediaItem = detailItem ?: MediaItem(
    siteId = siteId,
    id = route.mediaId,
    url = route.url,
    kind = MediaKind.AUDIO,
    title = route.title.ifBlank { route.mediaId },
    coverUrl = route.coverUrl,
)
