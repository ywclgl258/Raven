package com.raven.app.sites.gallery

import com.raven.app.core.common.log.LogRedactor
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteException

/** Flat gallery page loading and stateless page-image resolution for [WordPressPhotoEngine]. */

internal suspend fun WordPressPhotoEngine.loadGalleryPageImpl(
    detail: GalleryDetail,
    pageIndex: Int,
    forceReload: Boolean,
): GalleryPage {
    if (pageIndex < 1) {
        throw SiteException.ParseError("图集页码无效：$pageIndex", descriptor.id)
    }
    val existing = detail.pages.firstOrNull { it.index == pageIndex }
    if (existing != null) {
        if (!forceReload && existing.imageUrl.isNotBlank()) return existing
        return resolvePageImageImpl(existing.pageUrl, false, forceReload, indexes.indexFor(detail))
    }

    // Sparse detail fallback: resolve deterministically by walking content pages.
    val canonical = canonicalizePostUrl(detail.item.url) ?: run {
        RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} unrecognized gallery URL=${LogRedactor.redactUrl(detail.item.url)}")
        throw SiteException.ParseError("无法识别 ${descriptor.displayName} 图集地址", descriptor.id)
    }
    var remaining = pageIndex - 1
    var contentPage = 1
    repeat(MAX_SPARSE_WALK_PAGES) {
        val extracted = this.loadAndCacheContentPage(canonical, contentPage, forceReload = forceReload)
        if (extracted.images.isEmpty()) {
            throw SiteException.ParseError(
                message = "${descriptor.displayName} 第 $contentPage 分页未找到图片",
                siteId = descriptor.id,
            )
        }
        if (remaining < extracted.images.size) {
            val basePageUrl = config.postUrlRule.contentPageUrlBuilder(canonical, contentPage)
            val encodedUrl = PhotoPageAddress.encode(basePageUrl, pageIndex, contentPage, remaining)
            val imageUrl = extracted.images[remaining]
            val thumb = extracted.thumbs.getOrNull(remaining)?.takeIf { it.isNotBlank() && it != imageUrl }
            return GalleryPage(
                index = pageIndex,
                pageUrl = encodedUrl,
                imageUrl = imageUrl,
                thumbUrl = thumb,
            )
        }
        remaining -= extracted.images.size
        contentPage++
    }
    RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} pageIndex=$pageIndex exceeded max walkable pages url=${LogRedactor.redactUrl(canonical)}")
    throw SiteException.ParseError(
        message = "页码超出图集可加载范围（第 $pageIndex 页）",
        siteId = descriptor.id,
    )
}

internal suspend fun WordPressPhotoEngine.resolvePageImageImpl(
    pageUrl: String,
    preferOriginal: Boolean,
    forceReload: Boolean,
    index: AlbumIndexes.AlbumIndex? = null,
): GalleryPage {
    val identity = decodePageIdentity(pageUrl) ?: run {
        RavenLog.w(PHOTO_ENGINE_LOG_TAG, "${descriptor.id.value} unrecognized page URL=${LogRedactor.redactUrl(pageUrl)}")
        throw SiteException.ParseError("无法识别 ${descriptor.displayName} 图片页地址", descriptor.id)
    }
    val album = index ?: indexes.activeIndex(identity.canonicalUrl)
    if (album != null) {
        val url = pageUrl.substringBefore('#')
        val images = album.images(url, forceReload) {
            val source = fetchPostPage(identity.canonicalUrl, identity.contentPage)
            detailParser.rustImages(source, identity.contentPage)?.let { return@images it.images }
            val doc = source.document()
            val spec = config.imageSpec as? ImageExtractionSpec.DomImages
                ?: throw SiteException.ParseError("图集分页方式已变化，请刷新图集", descriptor.id)
            val current = doc.select(spec.contentPageLinkSelector).singleOrNull { it.hasClass("current") }
            if (current?.text()?.trim()?.toIntOrNull() != identity.contentPage) {
                throw SiteException.ParseError("图集第 ${identity.contentPage} 页返回的页码不符，请重试", descriptor.id)
            }
            detailParser.extractImages(doc)
        }
        val image = images.getOrNull(identity.offset)
            ?: throw SiteException.ParseError("图集分页已变化，请刷新图集", descriptor.id)
        return GalleryPage(identity.flatIndex, pageUrl, image)
    }
    if (forceReload) {
        for (delta in 0 until PhotoPageAddress.MAX_DRIFT_PAGES) {
            contentPageCache.remove(this.cacheKey(identity.canonicalUrl, identity.contentPage + delta))
        }
    }
    return PhotoPageAddress.resolveImage(
        identity = identity,
        rawPageUrl = pageUrl,
        siteId = descriptor.id,
    ) { canonical, contentPage ->
        this.loadAndCacheContentPage(canonical, contentPage, forceReload = forceReload).images
    }
}

private const val MAX_SPARSE_WALK_PAGES = 64
