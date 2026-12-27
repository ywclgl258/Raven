package com.raven.app.core.media.reader

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Coordinates local, downloaded, cached, and online page sources. */
internal class GalleryPageLoader(
    private val registry: () -> SiteRegistry,
    private val offline: GalleryOfflineBooks,
    private val cache: GalleryPageCache,
    private val fetcher: GalleryImageFetcher,
) {
    private val thumbnailPermits = Semaphore(GalleryPageRepository.THUMBNAIL_CONCURRENCY)

    fun cachedPageUrl(siteId: SiteId, mediaId: String, galleryUrl: String, pageIndex: Int, sourceRoot: String): String? {
        if (siteId.isLocal) return offline.localPageUrl(LocalLibraryImporter.parseLocalBookId(galleryUrl) ?: mediaId, pageIndex)
        val downloaded = if (mediaId.isBlank()) null else offline.pageLocation(siteId, mediaId, pageIndex, sourceRoot)
        return downloaded?.pageUrl ?: cache.cachedLink(siteId, galleryUrl, pageIndex)
    }

    suspend fun resolveReaderPageLink(detail: GalleryDetail, pageIndex: Int, preferOriginal: Boolean): GalleryPage {
        val plugin = registry().require(detail.item.siteId)
        val source = readingSource(plugin, "图集不支持读取")
        val page = detail.pages.firstOrNull { it.index == pageIndex }
        if (!preferOriginal && page != null && page.imageUrl.isNotBlank()) return page
        return fetcher.resolveOnlineGalleryPage(detail, pageIndex, page?.pageUrl, source, preferOriginal, forceReload = false)
    }

    suspend fun loadOriginal(
        detail: GalleryDetail,
        pageIndex: Int,
        preferOriginal: Boolean,
        forceReload: Boolean,
        offlineOnly: Boolean,
        sourceRoot: String,
        preparedPage: GalleryPage?,
    ): OriginalGalleryPage {
        val item = detail.item
        if (item.siteId.isLocal) return offline.localOriginal(item, pageIndex)
        val incognito = cache.isPrivate(item.siteId)
        val location = locatePage(detail, pageIndex, sourceRoot)
        val knownPageUrl = location.pageUrl
        if (!forceReload || offlineOnly) {
            offline.downloadedOriginal(location, offlineOnly)?.let { return it }
        }
        check(!offlineOnly) { "下载图页缺失，请在下载中心重新下载；离线阅读不会连接网络" }

        val plugin = registry().require(item.siteId)
        val source = readingSource(plugin, "站点 ${item.siteId.value} 不支持图集读取")
        val canRetry = !forceReload && (!knownPageUrl.isNullOrBlank() || preparedPage != null)
        return recoverPageLink(item, pageIndex, knownPageUrl, canRetry, incognito) { retry ->
            val reload = forceReload || retry
            val hint = knownPageUrl.takeUnless { retry }
            val previous = if (hint.isNullOrBlank()) null else if (reload) {
                cache.previousPage(item.siteId, hint, pageIndex, preferOriginal, incognito)
            } else {
                cache.readPage(item.siteId, hint, pageIndex, preferOriginal, incognito, item.url)?.let {
                    return it.copy(fellBackFromOriginal = preferOriginal && it.page.originalImageUrl.isNullOrBlank())
                }
                null
            }
            val supplied = preparedPage?.takeIf { !reload && it.index == pageIndex && it.imageUrl.isNotBlank() }
            val page = supplied ?: fetcher.resolveOnlineGalleryPage(detail, pageIndex, hint, source, preferOriginal, reload, previous)
            fetchAndCache(detail, page, plugin, source, hint, preferOriginal, incognito)
        }
    }

    fun readCachedOriginal(
        detail: GalleryDetail, pageIndex: Int, preferOriginal: Boolean, offlineOnly: Boolean, sourceRoot: String,
    ): OriginalGalleryPage? {
        val item = detail.item
        if (item.siteId.isLocal) {
            return try {
                offline.localOriginal(item, pageIndex)
            } catch (error: CancellationException) {
                throw error
            } catch (_: IllegalArgumentException) {
                RavenLog.d("GalleryPageLoader", "Preview page outside local book range")
                // Preview selection can fall outside the current book's page range.
                null
            } catch (error: IllegalStateException) {
                RavenLog.w("GalleryPageLoader", "Unable to read cached local preview", error)
                null
            }
        }
        val location = locatePage(detail, pageIndex, sourceRoot)
        return readThumbnailPage(item, location, preferOriginal, cache.isPrivate(item.siteId), offlineOnly)
    }

    suspend fun fetchForThumbnail(
        detail: GalleryDetail, pageIndex: Int, sourceRoot: String, preferOriginal: Boolean,
    ): OriginalGalleryPage {
        val item = detail.item
        val incognito = cache.isPrivate(item.siteId)
        val location = locatePage(detail, pageIndex, sourceRoot)
        val knownPageUrl = location.pageUrl
        readThumbnailPage(item, location, preferOriginal, incognito, offlineOnly = false)?.let { return it }
        return thumbnailPermits.withPermit {
            // A preceding fetch may have filled the reading cache while this request was queued.
            if (!knownPageUrl.isNullOrBlank()) {
                cache.readPage(item.siteId, knownPageUrl, pageIndex, preferOriginal, incognito)?.let { return@withPermit it }
            }
            val plugin = registry().require(item.siteId)
            val source = readingSource(plugin, "站点 ${item.siteId.value} 不支持图集读取")
            // Thumbnail self-healing retries link resolution only. Transport handles its own retries.
            val page = recoverPageLink(item, pageIndex, knownPageUrl, !knownPageUrl.isNullOrBlank(), incognito) { retry ->
                fetcher.resolveOnlineGalleryPage(detail, pageIndex, knownPageUrl.takeUnless { retry }, source, preferOriginal, retry)
            }
            fetchAndCache(detail, page, plugin, source, knownPageUrl, preferOriginal, incognito)
        }
    }

    private fun readThumbnailPage(
        item: MediaItem,
        location: DownloadedPageLocation,
        preferOriginal: Boolean,
        incognito: Boolean,
        offlineOnly: Boolean,
    ): OriginalGalleryPage? {
        val url = location.pageUrl
        if (url.isNullOrBlank()) return null
        val downloaded = offline.downloadedOriginal(location, offlineOnly = false)
        if (downloaded != null || offlineOnly) return downloaded
        return cache.readPage(item.siteId, url, location.pageIndex, preferOriginal, incognito)
    }

    private fun locatePage(detail: GalleryDetail, pageIndex: Int, sourceRoot: String): DownloadedPageLocation {
        val item = detail.item
        val location = offline.pageLocation(item.siteId, item.id, pageIndex, sourceRoot)
        if (location.pageUrl != null) return location
        val url = cache.cachedLink(item.siteId, item.url, pageIndex)
            ?: detail.pages.firstOrNull { it.index == pageIndex }?.pageUrl
        return location.copy(pageUrl = url)
    }

    private fun readingSource(plugin: SitePlugin, message: String): GallerySource = plugin.gallerySource
        ?: throw SiteException.Unsupported(message, siteId = plugin.descriptor.id)

    private suspend inline fun <T> recoverPageLink(
        item: MediaItem, pageIndex: Int, hint: String?, canRetry: Boolean, incognito: Boolean, load: (retry: Boolean) -> T,
    ): T = try {
        load(false)
    } catch (error: Exception) {
        if (!canRetry || error is CancellationException || error is SiteException.Cancelled ||
            error is SiteException.RateLimited || error is SiteException.AuthRequired || error is SiteException.QuotaExceeded
        ) throw error
        if (hint != null) cache.forgetLink(item.siteId, item.url, pageIndex, hint, incognito)
        RavenLog.w("GalleryPageLoader", "Retrying gallery page with a fresh link", error)
        load(true)
    }

    private suspend fun fetchAndCache(
        detail: GalleryDetail,
        page: GalleryPage,
        plugin: SitePlugin,
        source: GallerySource,
        canonicalUrl: String?,
        preferOriginal: Boolean,
        incognito: Boolean,
    ): OriginalGalleryPage {
        val item = detail.item
        val (fetched, bytes) = fetcher.fetchAndUnscrambleWithReload(
            item.siteId, page, source, plugin.imageUnscrambler, preferOriginal, item.extra["imageReferer"],
        )
        val normalized = fetched.copy(pageUrl = canonicalUrl ?: fetched.pageUrl)
        cache.storePage(item.siteId, item.url, normalized, bytes, preferOriginal, incognito)
        return OriginalGalleryPage(
            page = normalized,
            bytes = bytes,
            fromCache = false,
            fellBackFromOriginal = preferOriginal && normalized.originalImageUrl.isNullOrBlank(),
        )
    }
}
