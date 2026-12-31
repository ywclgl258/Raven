package com.raven.app.sites.comic

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SeriesSource

internal fun wnacgSeriesSource(plugin: WnacgSitePlugin): SeriesSource = object : SeriesSource {
    override suspend fun loadChapters(seriesId: String): List<MediaItem> {
        if (seriesId.toLongOrNull()?.let { it > 0 && it.toString() == seriesId } != true) {
            throw SiteException.ParseError("WNACG 作品编号无效", SiteId.WNACG)
        }
        val canonical = "${plugin.descriptor.baseUrl}/photos-index-aid-$seriesId.html"
        return plugin.fetchMetadata(canonical).chapters
    }
}

internal fun wnacgGallerySource(plugin: WnacgSitePlugin): GallerySource = object : GallerySource {
    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        val target = url.takeIf { it.startsWith("https://") }?.let { WN_CHAPTER.matchEntire(it.substringBefore('#')) }
        val canonical = target?.let { "${plugin.descriptor.baseUrl}/photos-index-aid-${it.groupValues[2]}.html" }
            ?: plugin.canonicalGalleryUrl(url)
            ?: throw SiteException.ParseError("无法识别 WNACG 画廊地址：$url", siteId = SiteId.WNACG)
        val metadata = plugin.fetchMetadata(canonical)
        val chapter = if (target == null) metadata.chapters.firstOrNull() else {
            metadata.chapters.firstOrNull { it.extra["chapterId"] == target.groupValues[1] }
                ?: throw SiteException.ParseError("WNACG 章节与当前作品不匹配", SiteId.WNACG)
        }
        val address = chapter?.url ?: canonical
        val imageUrls = plugin.loadGalleryImageUrls(
            address,
            forceReload = false,
            slides = chapter != null || metadata.useSlides,
            expectedCount = metadata.declaredCount,
        )
        return plugin.parseGalleryDetail(metadata, canonical, imageUrls, chapter, target != null).also {
            plugin.imageListCache.put(address, imageUrls)
        }
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (pageIndex !in 1..detail.pageCount) {
            throw SiteException.NotFound("页码超出范围：$pageIndex / ${detail.pageCount}", siteId = SiteId.WNACG)
        }
        if (!forceReload) {
            detail.pages.firstOrNull { it.index == pageIndex && it.imageUrl.isNotBlank() }?.let { return it }
        }
        val address = detail.pages.firstOrNull { it.index == pageIndex }?.pageUrl
            ?: plugin.canonicalGalleryUrl(detail.item.url)?.let { "$it#$pageIndex" }
            ?: throw SiteException.ParseError("无法识别 WNACG 画廊地址：${detail.item.url}", siteId = SiteId.WNACG)
        return resolvePageImage(address, preferOriginal = false, forceReload = forceReload)
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val identity = plugin.parsePageIdentity(pageUrl)
            ?: throw SiteException.ParseError("无法识别 WNACG 图页地址：$pageUrl", siteId = SiteId.WNACG)
        val cdnOffset = ComicUrl.parse(pageUrl)?.queryParameter("cdn")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val urls = plugin.imageListCache.getOrPutSuspend(identity.canonical, forceReload) {
            plugin.loadGalleryImageUrls(identity.canonical, forceReload)
        }
        return plugin.buildGalleryPage(identity, urls, cdnOffset)
    }

    override fun reloadUrlOnError(cause: SiteException, page: GalleryPage): String? {
        if (cause is SiteException.NotFound || cause is SiteException.AuthRequired) return null
        if (cause is SiteException.Forbidden && cause.isChallenge) return null
        val parsed = ComicUrl.parseStrictHttps(page.pageUrl) ?: return null
        if (!plugin.isSiteUrl(parsed)) return null
        val currentCdn = parsed.queryParameter("cdn")?.toIntOrNull() ?: 0
        val nextCdn = currentCdn + 1
        if (nextCdn >= WnacgSitePlugin.IMAGE_HOST_LIST.size) return null
        return parsed.setQueryParameter("cdn", nextCdn.toString()).toString()
    }
}

internal fun wnacgLinkResolver(plugin: WnacgSitePlugin): LinkResolver = object : LinkResolver {
    override fun canHandle(url: String): Boolean {
        val parsed = ComicUrl.parse(url) ?: return false
        return plugin.isSiteUrl(parsed)
    }

    override fun canonicalize(url: String): String? {
        val parsed = ComicUrl.parse(url)?.takeIf { plugin.isSiteUrl(it) } ?: return null
        plugin.canonicalGalleryUrl(url)?.let { canonical ->
            val pageFrag = parsed.fragment?.toIntOrNull()?.takeIf { it > 0 && it.toString() == parsed.fragment }
            return if (pageFrag != null) "$canonical#$pageFrag" else canonical
        }
        return ComicUrl.parseStrictHttps("${plugin.descriptor.baseUrl}${parsed.encodedPath}")
            ?.withQuery(parsed.queryParams)
            ?.withFragment(null)
            ?.toString()
    }

    override fun resolve(url: String): ResolvedLink? {
        val parsed = ComicUrl.parse(url)?.takeIf { plugin.isSiteUrl(it) } ?: return null
        plugin.canonicalGalleryUrl(url)?.let { canonical ->
            val pageFrag = parsed.fragment?.toIntOrNull()?.takeIf { it > 0 && it.toString() == parsed.fragment }
            return ResolvedLink.Gallery(
                siteId = SiteId.WNACG,
                id = plugin.extractGalleryId(canonical),
                canonicalUrl = if (pageFrag != null) "$canonical#$pageFrag" else canonical,
                pageIndex = pageFrag,
            )
        }
        plugin.parseFeedLink(url)?.let { return ResolvedLink.Feed(it) }
        return null
    }
}
