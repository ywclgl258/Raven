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

/** Gallery reader for Coser.tv posts, surfacing embedded video choices alongside photos/stills. */
internal class CoserTvGallerySource(
    private val http: HttpClientAdapter,
    private val descriptor: SiteDescriptor,
) : GallerySource {

    private val imageCache = LruCache<String, List<String>>(maxEntries = 8)
    private val id = descriptor.id

    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val canonical = canonicalize(url)
            ?: throw SiteException.ParseError("无法识别 Coser.tv 图集地址", id)
        val (doc, _) = fetchGalleryDocument(http, descriptor, canonical)
        val data = CoserTvParsers.parseDetail(doc, descriptor)
        if (data.images.isEmpty()) {
            throw SiteException.ParseError("Coser.tv 未找到可浏览的图片内容", siteId = id)
        }
        val postId = CoserTvParsers.postId(canonical, descriptor).orEmpty()
        imageCache.put(canonical, data.images)
        return GalleryDetail(
            item = MediaItem(
                siteId = id,
                id = postId,
                url = canonical,
                kind = MediaKind.PHOTO,
                title = data.title,
                coverUrl = data.coverUrl,
                pageCount = data.images.size,
                tags = data.tags,
            ),
            description = if (data.previewOnly) {
                "视频帖仅提供剧照预览，共 ${data.images.size} 张"
            } else {
                "共 ${data.images.size} 张图片"
            },
            pageCount = data.images.size,
            pages = DirectImageGallery.pages(canonical, data.images, data.thumbs),
            tags = data.tags,
            embeddedVideos = data.videos.map { choice ->
                MediaItem(
                    siteId = id,
                    id = "$postId#video-${choice.index}",
                    url = "$canonical#video-${choice.index}",
                    kind = MediaKind.VIDEO,
                    title = "${choice.label} · ${data.title}",
                    coverUrl = choice.thumbUrl.ifBlank { data.coverUrl },
                    durationSeconds = choice.durationSeconds,
                    tags = data.tags,
                )
            },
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
            ?: throw SiteException.ParseError("无法识别 Coser.tv 图集地址", id)
        return resolvePageImage(DirectImageGallery.pageUrl(canonical, pageIndex), forceReload = forceReload)
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val (canonical, pageIndex) = DirectImageGallery.decodePageUrl(pageUrl)
            ?: throw SiteException.ParseError("无法识别 Coser.tv 图片页地址", id)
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
        CoserTvParsers.postId(url, descriptor)?.let { "${CoserTvParsers.BASE_URL}/post/$it/" }

    private suspend fun fetchImages(canonical: String): List<String> {
        val (doc, _) = fetchGalleryDocument(http, descriptor, canonical)
        return CoserTvParsers.parseDetail(doc, descriptor).images
    }
}
