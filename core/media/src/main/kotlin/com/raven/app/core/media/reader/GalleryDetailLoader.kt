package com.raven.app.core.media.reader

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GalleryUnlockCache
import com.raven.app.core.sitespi.SiteRegistry
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Cached gallery detail ready for instant rendering, plus whether background revalidation can be skipped. */
data class CachedGalleryDetailSnapshot(
    val snapshot: OfflineGallerySnapshot,
    val isFresh: Boolean,
)

/** Loads gallery metadata and projects any verified offline pages into the reader snapshot. */
internal class GalleryDetailLoader(
    private val registry: () -> SiteRegistry,
    private val offline: GalleryOfflineBooks,
    private val cache: GalleryPageCache,
) {
    private fun Exception.allowsFallback(checksImageCounts: Boolean): Boolean = when (this) {
        is CancellationException, is SiteException.Cancelled, is SiteException.AuthRequired, is SiteException.Forbidden -> false
        is SiteException.ParseError -> !checksImageCounts
        else -> this is IOException || this is SiteException
    }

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
        val counts = source.imageCounts
        val allowCache = source.allowsSharedDetailCache && (counts == null || counts.expected(mediaId) != null)
        val incognito = cache.isPrivate(siteId)
        val pendingUnlock = GalleryUnlockCache.peek(siteId, mediaId) != null
        val fresh = if (!forceRefresh && allowCache && !pendingUnlock) {
            cache.readDetailIfFresh(siteId, url, incognito, source.cachedDetailTtlMs)
                ?.takeIf { counts == null || counts.expected(mediaId) == it.pageCount }
                ?.also { counts?.check(mediaId, it) }
        } else null
        val detail = fresh ?: try {
            source.loadGalleryDetail(url).also { loaded ->
                val verified = counts?.check(mediaId, loaded) ?: true
                if (allowCache && verified) cache.storeDetail(siteId, url, loaded, incognito)
            }
        } catch (error: Exception) {
            if (!allowCache || pendingUnlock || !error.allowsFallback(counts != null)) throw error
            val fallback = diskBook?.detail ?: cache.readDetail(siteId, url, incognito) ?: throw error
            if (counts?.check(mediaId, fallback) == false) throw error
            RavenLog.w("GalleryDetailLoader", "Using cached gallery detail after a source failure", error)
            fallback
        }
        return buildSnapshot(detail, diskBook, resolvedRoot)
    }

    /**
     * Non-network cache lookup for instant SWR detail rendering: returns a previously viewed detail
     * when allowed by [com.raven.app.core.sitespi.GallerySource.allowsSharedDetailCache] and count
     * checks. Entries younger than [freshTtlMs] (or the source's own `cachedDetailTtlMs`) mark
     * [CachedGalleryDetailSnapshot.isFresh] `true` so callers can skip revalidation entirely.
     */
    suspend fun peekCached(
        siteId: SiteId,
        mediaId: String,
        url: String,
        sourceRoot: String = "",
        freshTtlMs: Long = DEFAULT_FRESH_TTL_MS,
        maxStaleTtlMs: Long = DEFAULT_STALE_TTL_MS,
        nowMs: Long = System.currentTimeMillis(),
    ): CachedGalleryDetailSnapshot? {
        if (siteId.isLocal || url.isBlank()) return null
        val source = registry().get(siteId)?.gallerySource ?: return null
        val counts = source.imageCounts
        if (!source.allowsSharedDetailCache || GalleryUnlockCache.peek(siteId, mediaId) != null) return null
        val incognito = cache.isPrivate(siteId)
        val (cachedDetail, modifiedAtMs) = cache.readDetailWithTimestamp(siteId, url, incognito, nowMs) ?: return null
        val maxWindow = maxOf(maxStaleTtlMs, source.cachedDetailTtlMs)
        if (!incognito && !isCachedDetailFresh(modifiedAtMs, nowMs, maxWindow)) return null
        if (counts?.check(mediaId, cachedDetail) == false) return null
        val resolvedRoot = sourceRoot.ifBlank { offline.resolveReadingRoot(siteId, mediaId) }
        val diskBook = offline.openBook(siteId, mediaId, resolvedRoot)
        val isFresh = incognito || isCachedDetailFresh(modifiedAtMs, nowMs, maxOf(freshTtlMs, source.cachedDetailTtlMs))
        return CachedGalleryDetailSnapshot(
            snapshot = buildSnapshot(cachedDetail, diskBook, resolvedRoot),
            isFresh = isFresh,
        )
    }

    private suspend fun buildSnapshot(
        detail: com.raven.app.core.model.GalleryDetail,
        diskBook: DiskBook?,
        resolvedRoot: String,
    ): OfflineGallerySnapshot {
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

    internal companion object {
        const val DEFAULT_FRESH_TTL_MS: Long = 5L * 60L * 1_000L
        const val DEFAULT_STALE_TTL_MS: Long = 7L * 24L * 60L * 60L * 1_000L
    }
}
