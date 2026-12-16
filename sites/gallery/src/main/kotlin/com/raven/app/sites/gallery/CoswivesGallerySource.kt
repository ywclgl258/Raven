package com.raven.app.sites.gallery

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.LruCache
import org.jsoup.nodes.Document

/** Gallery reader for CosWives, reading the full RSC `imagesArray`. */
internal class CoswivesGallerySource(
    private val http: HttpClientAdapter,
    private val descriptor: SiteDescriptor,
) : GallerySource {

    private val imageCache = LruCache<String, List<String>>(maxEntries = 8)
    private val id = descriptor.id

    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val canonical = canonicalize(url)
            ?: throw SiteException.ParseError("无法识别 CosWives 图集地址", id)
        val doc = loadPost(canonical)
        val data = CoswivesParsers.parseDetail(doc, descriptor)
        if (data.images.isEmpty()) {
            throw SiteException.ParseError("CosWives 未找到可浏览的图片内容", siteId = id)
        }
        imageCache.put(canonical, data.images)
        return GalleryDetail(
            item = MediaItem(
                siteId = id,
                id = CoswivesParsers.postId(canonical, descriptor).orEmpty(),
                url = canonical,
                kind = MediaKind.PHOTO,
                title = data.title,
                coverUrl = data.coverUrl,
                pageCount = data.images.size,
                author = data.authors.firstOrNull(),
                tags = data.tags,
                extra = mapOf("tagLinksOnly" to "true"),
            ),
            description = "共 ${data.images.size} 张图片",
            pageCount = data.images.size,
            pages = DirectImageGallery.pages(canonical, data.images),
            tags = data.tags,
            authors = data.authors,
            categories = data.categories,
            characters = data.characters,
            related = CoswivesParsers.parseCards(doc, descriptor).filterNot { it.url == canonical }.take(24),
            previewPageSize = data.images.size,
        )
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (pageIndex < 1) throw SiteException.ParseError("图集页码无效：$pageIndex", id)
        detail.pages.firstOrNull { it.index == pageIndex }?.let { return it }
        val canonical = canonicalize(detail.item.url)
            ?: throw SiteException.ParseError("无法识别 CosWives 图集地址", id)
        return resolvePageImage(DirectImageGallery.pageUrl(canonical, pageIndex), forceReload = forceReload)
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val (canonical, pageIndex) = DirectImageGallery.decodePageUrl(pageUrl)
            ?: throw SiteException.ParseError("无法识别 CosWives 图片页地址", id)
        val cached = if (!forceReload) imageCache.get(canonical) else null
        val images = cached ?: fetchImages(canonical).also { if (it.isNotEmpty()) imageCache.put(canonical, it) }
        val imageUrl = images.getOrNull(pageIndex - 1)
            ?: throw SiteException.ParseError("页码超出图集可加载范围（第 $pageIndex 页）", id)
        return GalleryPage(
            index = pageIndex,
            pageUrl = DirectImageGallery.pageUrl(canonical, pageIndex),
            imageUrl = imageUrl,
        )
    }

    private fun canonicalize(url: String): String? =
        CoswivesParsers.postId(url, descriptor)?.let { "${CoswivesParsers.BASE_URL}/post/$it" }

    private suspend fun fetchImages(canonical: String): List<String> =
        CoswivesParsers.extractImages(loadPost(canonical))

    private suspend fun loadPost(canonical: String): Document {
        val (doc, _) = fetchGalleryDocument(http, descriptor, canonical)
        if (canonicalize(doc.location()) != canonical) throw SiteException.ParseError("CosWives 返回了其他作品", id)
        return doc
    }
}
