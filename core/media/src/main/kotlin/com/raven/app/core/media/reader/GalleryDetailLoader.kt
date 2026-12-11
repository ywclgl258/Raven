package com.raven.app.core.media.reader

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Loads gallery metadata and projects any verified offline pages into the reader snapshot. */
internal class GalleryDetailLoader(
    private val registry: () -> SiteRegistry,
    private val offline: GalleryOfflineBooks,
    private val cache: GalleryPageCache,
) {
    suspend fun load(
        siteId: SiteId,
        mediaId: String,
        url: String,
        offlineOnly: Boolean,
        sourceRoot: String,
        forceRefresh: Boolean = false,
    ): OfflineGallerySnapshot {
        if (siteId.isLocal) return offline.localDetail(mediaId, url)
        val resolvedRoot = sourceRoot.ifBlank { offline.resolveReadingRoot(siteId, mediaId) }
        val diskBook = offline.openBook(siteId, mediaId, resolvedRoot)
        if (offlineOnly) {
            return (diskBook ?: error("图集下载信息缺失，请重新下载")).offlineSnapshot(resolvedRoot)
        }

        val source = registry().require(siteId).gallerySource
            ?: throw SiteException.Unsupported("站点 ${siteId.value} 不支持图集浏览", siteId = siteId)
        val allowCache = source.allowsSharedDetailCache
        val incognito = cache.isPrivate(siteId)
        val fresh = if (!forceRefresh && allowCache) {
            cache.readDetailIfFresh(siteId, url, incognito, source.cachedDetailTtlMs)
        } else null
        val detail = fresh ?: try {
            source.loadGalleryDetail(url).also { if (allowCache) cache.storeDetail(siteId, url, it, incognito) }
        } catch (error: Exception) {
            if (!allowCache || error is CancellationException || error is SiteException.Cancelled ||
                error is SiteException.AuthRequired || error is SiteException.Forbidden ||
                (error !is IOException && error !is SiteException)
            ) throw error
            val fallback = diskBook?.detail ?: cache.readDetail(siteId, url, incognito) ?: throw error
            RavenLog.w("GalleryDetailLoader", "Using cached gallery detail after a source failure", error)
            fallback
        }
        val context = currentCoroutineContext()
        val audit = diskBook?.audit { context.ensureActive() }
        return OfflineGallerySnapshot(
            detail = detail,
            downloadedPages = audit?.validPages.orEmpty(),
            requestedPages = diskBook?.selection.orEmpty(),
            sourceRoot = resolvedRoot,
            isComplete = diskBook?.hasCompleteMarker == true && audit?.isComplete == true,
        )
    }
}
