package com.raven.app.sites.gallery

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.GalleryUnlockCache
import com.raven.app.core.sitespi.LruCache

/** Album detail loading plus multi-page merge for CosersLove. */
internal class CosersloveGallerySource(
    private val http: CosersloveHttp,
    private val routes: CosersloveRoutes,
    private val descriptor: com.raven.app.core.model.SiteDescriptor,
    private val siteId: SiteId,
) : GallerySource {

    private val detailCache = LruCache<String, GalleryDetail>(maxEntries = DETAIL_CACHE_CAPACITY)

    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val (albumId, canonicalUrl) = routes.parseAlbumReference(url)
            ?: throw SiteException.ParseError("无法识别 Cosers爱 图集地址", siteId)
        val (firstDoc, _) = http.fetchDocument(canonicalUrl)
        val parsed = CosersloveAlbumParser.parseAlbumDetailPage(
            document = firstDoc,
            albumId = albumId,
            canonicalUrl = canonicalUrl,
            descriptor = descriptor,
        )
        val finalDetail = mergeExtraPages(parsed, albumId, canonicalUrl)
        val unlocked = GalleryUnlockCache.take(siteId, albumId)
        val merged = if (unlocked != null && unlocked.imageUrls.size > finalDetail.pageCount) {
            withUnlockedImages(finalDetail, unlocked.imageUrls, unlocked.originalUrls, canonicalUrl)
        } else {
            finalDetail
        }
        detailCache.put(canonicalUrl, merged)
        return merged
    }

    /** Rebuilds the detail from a user-unlocked full image list (ordered standard + original URLs). */
    private fun withUnlockedImages(
        detail: GalleryDetail,
        imageUrls: List<String>,
        originalUrls: List<String?>,
        canonicalUrl: String,
    ): GalleryDetail {
        val pages = imageUrls.mapIndexed { idx, url ->
            val pageNum = idx + 1
            GalleryPage(
                index = pageNum,
                pageUrl = "$canonicalUrl#p=$pageNum",
                imageUrl = url,
                thumbUrl = originalUrls.getOrNull(idx)?.takeIf { it.isNotBlank() } ?: url,
                originalImageUrl = originalUrls.getOrNull(idx)?.takeIf { it.isNotBlank() },
            )
        }
        return detail.copy(
            item = detail.item.copy(pageCount = pages.size, coverUrl = detail.item.coverUrl.ifBlank { pages.first().imageUrl }),
            pageCount = pages.size,
            pages = pages,
            previewPageSize = pages.size,
        )
    }

    private suspend fun mergeExtraPages(
        parsed: ParsedAlbumPage,
        albumId: String,
        canonicalUrl: String,
    ): GalleryDetail {
        if (parsed.extraPageUrls.isEmpty()) return parsed.detail
        val urls = parsed.extraPageUrls.toSortedMap()
        val imagesByPage = sortedMapOf<Int, List<ParsedAlbumImage>>()
        while (true) {
            if (urls.lastKey() > MAX_ALBUM_CONTENT_PAGES) {
                throw SiteException.ParseError("图集超过 $MAX_ALBUM_CONTENT_PAGES 个内容分页", siteId)
            }
            val (number, url) = urls.entries.firstOrNull { it.key !in imagesByPage } ?: break
            val (doc, _) = http.fetchDocument(url)
            val images = CosersloveAlbumParser.extractAlbumImagesFromPage(doc, albumId)
            if (images.isEmpty()) throw SiteException.ParseError("图集第 $number 个内容分页没有图片", siteId)
            imagesByPage[number] = images
            for ((linkedPage, linkedUrl) in CosersloveAlbumParser.extractAdditionalAlbumPageUrls(doc, albumId)) {
                urls.putIfAbsent(linkedPage, linkedUrl)
            }
        }
        // Missing holes (a page whose Next/Last anchors were stripped by the CDN) are tolerated;
        // the reader still gets every image we did fetch, in page order.
        // Every reader page repeats the album cover (og:image + island props), so dedupe by the
        // image UUID segment of `/pic/{album}/{uuid}/{variant}.ext` — variants differ per source.
        fun imageKey(page: GalleryPage): String =
            page.imageUrl.substringBeforeLast('/').substringAfterLast('/')
        val merged = LinkedHashMap<String, GalleryPage>()
        parsed.detail.pages.forEach { page -> merged.putIfAbsent(imageKey(page), page) }
        for (extraImages in imagesByPage.values) {
            for (img in extraImages) {
                val page = GalleryPage(
                    index = merged.size + 1,
                    pageUrl = "$canonicalUrl#p=${merged.size + 1}",
                    imageUrl = img.imageUrl,
                    thumbUrl = img.thumbUrl,
                    originalImageUrl = img.originalImageUrl,
                )
                merged.putIfAbsent(imageKey(page), page)
            }
        }
        val reindexed = merged.values.mapIndexed { idx, page ->
            val pageNum = idx + 1
            page.copy(index = pageNum, pageUrl = "$canonicalUrl#p=$pageNum")
        }
        return parsed.detail.copy(
            item = parsed.detail.item.copy(pageCount = reindexed.size),
            pageCount = reindexed.size,
            pages = reindexed,
        )
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (pageIndex < 1) throw SiteException.ParseError("图集页码无效：$pageIndex", siteId)
        if (!forceReload) {
            detail.pages.getOrNull(pageIndex - 1)?.takeIf { it.imageUrl.isNotBlank() }?.let { return it }
        }
        val fresh = loadGalleryDetail(detail.item.url)
        return fresh.pages.getOrNull(pageIndex - 1)
            ?: throw SiteException.ParseError("图集第 $pageIndex 页不存在", siteId)
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val uri = GalleryUrlUtils.parseUri(pageUrl)
            ?: throw SiteException.ParseError("无法识别 Cosers爱 图页地址", siteId)
        val (_, canonicalUrl) = routes.parseAlbumReference(pageUrl)
            ?: throw SiteException.ParseError("无法识别 Cosers爱 图集地址", siteId)
        val pageIndex = CosersloveSite.parsePageFragment(uri.rawFragment) ?: 1
        val detail = if (forceReload) loadGalleryDetail(canonicalUrl)
        else detailCache.get(canonicalUrl) ?: loadGalleryDetail(canonicalUrl)
        return detail.pages.getOrNull(pageIndex - 1)
            ?: throw SiteException.ParseError("图集第 $pageIndex 页不存在", siteId)
    }

    private companion object {
        const val DETAIL_CACHE_CAPACITY = 16
        const val MAX_ALBUM_CONTENT_PAGES = 60
    }
}
