package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.LruCache
import com.raven.app.sites.video.IwaraSitePlugin.Companion.API_BASE
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

internal class IwaraGallerySource(
    private val api: IwaraApi,
    private val session: IwaraSession,
) : GallerySource {
    override val allowsSharedDetailCache: Boolean = false
    private val galleryCache = LruCache<Pair<Long, String>, JsonObject>(maxEntries = 16)

    override suspend fun loadGalleryDetail(url: String): GalleryDetail = coroutineScope {
        val id = IwaraLinkResolver.extractMediaId(url, "image")
            ?: throw SiteException.ParseError("无法识别 Iwara 图库地址", siteId = SiteId.IWARA)
        val endpoint = "$API_BASE/image/$id"
        val epoch = session.epoch()
        val dataDeferred = async { fetchGalleryMetadata(id, refresh = false, epoch = epoch) }
        val relatedDeferred = async { api.fetchOptionalResults("$endpoint/related", authEpoch = epoch) }
        val commentsDeferred = async { api.fetchOptionalResults("$endpoint/comments?limit=12&page=0", authEpoch = epoch) }
        val data = dataDeferred.await()
        val detail = IwaraDetailParser.parseGalleryDetail(data, relatedDeferred.await(), commentsDeferred.await())
        session.ensureEpoch(epoch)
        if (detail.pageCount <= 0) {
            throw SiteException.ParseError("该图库没有可阅读的图片文件", siteId = SiteId.IWARA)
        }
        detail
    }

    override suspend fun loadGalleryPage(detail: GalleryDetail, pageIndex: Int, forceReload: Boolean): GalleryPage =
        loadPage(detail.item.id, pageIndex, refresh = forceReload)

    override suspend fun resolvePageImage(pageUrl: String, preferOriginal: Boolean, forceReload: Boolean): GalleryPage {
        val id = IwaraLinkResolver.extractMediaId(pageUrl, "image")
            ?: throw SiteException.ParseError("无法识别 Iwara 图库页地址", siteId = SiteId.IWARA)
        val uri = UrlSanitizer.parseUriOrNull(pageUrl)
            ?: throw SiteException.ParseError("无法解析 Iwara 图库页地址", siteId = SiteId.IWARA)
        val page = IwaraLinkResolver.pageIndex(uri)
            ?: throw SiteException.ParseError("Iwara 图库页码缺失", siteId = SiteId.IWARA)
        val reload = forceReload || VideoSiteSupport.queryParam(uri, "reload") == "1"
        return loadPage(id, page, refresh = reload)
    }

    private suspend fun loadPage(id: String, pageIndex: Int, refresh: Boolean): GalleryPage {
        val data = fetchGalleryMetadata(id, refresh)
        val (pages, _) = IwaraDetailParser.parseGalleryFiles(data)
        return pages.getOrNull(pageIndex - 1)
            ?: throw SiteException.NotFound("Iwara 图库没有第 $pageIndex 张可读图片", siteId = SiteId.IWARA)
    }

    private suspend fun fetchGalleryMetadata(id: String, refresh: Boolean, epoch: Long = session.epoch()): JsonObject {
        val key = epoch to id
        val cached = if (refresh) null else galleryCache.get(key)
        val metadata = cached ?: api.fetchObject("$API_BASE/image/$id", allowCache = false, authEpoch = epoch)
        session.ensureEpoch(epoch)
        if (cached == null) galleryCache.put(key, metadata)
        return metadata
    }
}
