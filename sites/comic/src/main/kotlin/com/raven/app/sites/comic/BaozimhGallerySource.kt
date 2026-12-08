package com.raven.app.sites.comic

import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink

internal fun baozimhGallerySource(plugin: BaozimhSitePlugin): GallerySource = object : GallerySource {
    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        plugin.parseChapterIdentity(url)?.let { (comicId, slot) ->
            return plugin.loadChapterDetail(comicId, slot, url)
        }
        val comicId = plugin.extractComicId(url)
            ?: throw SiteException.ParseError("无法识别包子漫畫作品地址：$url", siteId = SiteId.BAOZIMH)
        val parsedDetail = plugin.fetchComicDetail(comicId)
        val first = parsedDetail.chapters.firstOrNull()
        val cdnIdx = plugin.parseCdnIndex(url)
        val pages = if (first != null) {
            plugin.loadChapterImages(comicId, first.slot, forceReload = false).mapIndexed { index, rawImg ->
                GalleryPage(
                    index = index + 1,
                    pageUrl = plugin.pageAddress(comicId, first.slot, index + 1, cdnIdx),
                    imageUrl = plugin.applyImageCdn(rawImg, cdnIdx),
                )
            }
        } else {
            emptyList()
        }
        return GalleryDetail(
            item = MediaItem(
                siteId = SiteId.BAOZIMH,
                id = comicId,
                url = "${plugin.descriptor.baseUrl}/comic/$comicId",
                kind = MediaKind.SERIAL_COMIC,
                title = parsedDetail.title,
                coverUrl = parsedDetail.coverUrl,
                pageCount = pages.size,
                dateLabel = parsedDetail.dateLabel,
                author = parsedDetail.authors.firstOrNull(),
                tags = parsedDetail.tags,
                extra = buildMap {
                    put("comicId", comicId)
                    put("chapterSlot", first?.slot.orEmpty())
                    put("chapterName", first?.name.orEmpty())
                    parsedDetail.statusLabel?.let { put("status", it) }
                },
            ),
            description = parsedDetail.description,
            pageCount = pages.size.coerceAtLeast(1),
            pages = pages,
            tags = parsedDetail.tags,
            authors = parsedDetail.authors,
            categories = parsedDetail.categories,
            related = parsedDetail.related,
            chaptersUrl = if (parsedDetail.chapters.size > 1) {
                "${plugin.descriptor.baseUrl}/comic/$comicId#chapters"
            } else {
                null
            },
        )
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (pageIndex !in 1..detail.pageCount) {
            throw SiteException.NotFound("页码超出范围：$pageIndex / ${detail.pageCount}", siteId = SiteId.BAOZIMH)
        }
        if (!forceReload) {
            detail.pages.firstOrNull { it.index == pageIndex && it.imageUrl.isNotBlank() }?.let { return it }
        }
        val comicId = detail.item.extra["comicId"].orEmpty()
            .ifBlank { plugin.extractComicId(detail.item.url).orEmpty() }
            .ifBlank { detail.item.id.substringBefore(':') }
        val slot = detail.item.extra["chapterSlot"].orEmpty().ifBlank {
            detail.pages.firstOrNull { it.index == pageIndex }?.pageUrl
                ?.let { plugin.parseChapterIdentity(it)?.second }
                .orEmpty()
        }
        if (comicId.isBlank() || slot.isBlank()) {
            throw SiteException.ParseError("包子漫畫章节信息缺失", siteId = SiteId.BAOZIMH)
        }
        val images = plugin.loadChapterImages(comicId, slot, forceReload = forceReload)
        val rawImg = images.getOrNull(pageIndex - 1)
            ?: throw SiteException.NotFound("页码超出范围：$pageIndex / ${images.size}", siteId = SiteId.BAOZIMH)
        return GalleryPage(
            index = pageIndex,
            pageUrl = plugin.pageAddress(comicId, slot, pageIndex, cdnIdx = 0),
            imageUrl = plugin.applyImageCdn(rawImg, 0),
        )
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val parsed = ComicUrl.parse(pageUrl)
            ?: throw SiteException.ParseError("无法识别包子漫畫图页地址", siteId = SiteId.BAOZIMH)
        val (comicId, slot) = plugin.parseChapterIdentity(pageUrl)
            ?: throw SiteException.ParseError("无法识别包子漫畫章节编号", siteId = SiteId.BAOZIMH)
        val pageIndex = parsed.fragment?.toIntOrNull()?.takeIf { it > 0 } ?: 1
        val cdnIdx = plugin.parseCdnIndex(pageUrl)
        val images = plugin.loadChapterImages(comicId, slot, forceReload = forceReload)
        val rawImg = images.getOrNull(pageIndex - 1)
            ?: throw SiteException.NotFound("页码超出范围：$pageIndex / ${images.size}", siteId = SiteId.BAOZIMH)
        return GalleryPage(
            index = pageIndex,
            pageUrl = plugin.pageAddress(comicId, slot, pageIndex, cdnIdx),
            imageUrl = plugin.applyImageCdn(rawImg, cdnIdx),
        )
    }

    override fun reloadUrlOnError(cause: SiteException, page: GalleryPage): String? {
        if (cause is SiteException.AuthRequired) return null
        val parsed = ComicUrl.parse(page.pageUrl) ?: return null
        val currentCdn = parsed.queryParameter("cdn")?.toIntOrNull() ?: 0
        val nextCdn = currentCdn + 1
        if (nextCdn >= BaozimhSitePlugin.IMAGE_CDN_MODES.size) return null
        return parsed.setQueryParameter("cdn", nextCdn.toString()).toString()
    }
}

internal fun baozimhLinkResolver(plugin: BaozimhSitePlugin): LinkResolver = object : LinkResolver {
    override fun canHandle(url: String): Boolean {
        val parsed = ComicUrl.parse(url) ?: return false
        return plugin.matchesContentHost(parsed.host)
    }

    override fun canonicalize(url: String): String? {
        val parsed = ComicUrl.parse(url)?.takeIf { plugin.matchesContentHost(it.host) } ?: return null
        plugin.parseChapterIdentity(parsed.toString())?.let { (comicId, slot) ->
            return "${plugin.descriptor.baseUrl}/comic/chapter/$comicId/$slot.html"
        }
        if (parsed.encodedPath == "/search") {
            val query = parsed.queryParameter("q")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return ComicUrl.parse("${plugin.descriptor.baseUrl}/search")?.addQueryParameter("q", query)?.toString()
        }
        val comicId = plugin.extractComicId(parsed.toString()) ?: return null
        val base = "${plugin.descriptor.baseUrl}/comic/$comicId"
        return if (parsed.fragment.equals("chapters", ignoreCase = true)) "$base#chapters" else base
    }

    override fun resolve(url: String): ResolvedLink? {
        val parsed = ComicUrl.parse(url)?.takeIf { plugin.matchesContentHost(it.host) } ?: return null
        plugin.parseChapterIdentity(parsed.toString())?.let { (comicId, slot) ->
            return ResolvedLink.Gallery(
                siteId = SiteId.BAOZIMH,
                id = "$comicId:$slot",
                canonicalUrl = "${plugin.descriptor.baseUrl}/comic/chapter/$comicId/$slot.html",
            )
        }
        if (parsed.encodedPath == "/search") {
            val query = parsed.queryParameter("q")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return ResolvedLink.Feed(FeedRequest(siteId = SiteId.BAOZIMH, query = query, scope = SearchScope.ALL))
        }
        val comicId = plugin.extractComicId(parsed.toString()) ?: return null
        if (parsed.fragment.equals("chapters", ignoreCase = true)) {
            return ResolvedLink.Feed(
                FeedRequest(
                    siteId = SiteId.BAOZIMH,
                    section = "chapters",
                    category = comicId,
                ),
            )
        }
        return ResolvedLink.Gallery(
            siteId = SiteId.BAOZIMH,
            id = comicId,
            canonicalUrl = "${plugin.descriptor.baseUrl}/comic/$comicId",
        )
    }
}
