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
        val pages = first?.let { plugin.loadChapterPages(comicId, it.slot, cdnIdx) }.orEmpty()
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
                    if (first == null) markRestrictedChapter("原站暂未提供可读章节")
                    put("chapterSlot", first?.slot.orEmpty())
                    put("chapterName", first?.name.orEmpty())
                    parsedDetail.statusLabel?.let { put("status", it) }
                },
            ),
            description = parsedDetail.description,
            pageCount = pages.size,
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
        val page = detail.pages.firstOrNull { it.index == pageIndex }
        if (page != null && !forceReload && page.imageUrl.isNotBlank()) return page
        if (page != null && page.pageUrl.isNotBlank()) return plugin.resolveChapterPage(page.pageUrl, forceReload)

        val comicId = detail.item.extra["comicId"].orEmpty()
            .ifBlank { plugin.extractComicId(detail.item.url).orEmpty() }
            .ifBlank { detail.item.id.substringBefore(':') }
        val slot = detail.item.extra["chapterSlot"].orEmpty()
            .ifBlank { plugin.parseChapterIdentity(detail.item.url)?.second.orEmpty() }
        if (comicId.isBlank() || slot.isBlank()) {
            throw SiteException.ParseError("包子漫畫章节信息缺失", siteId = SiteId.BAOZIMH)
        }
        val cdn = plugin.parseCdnIndex(detail.item.url)
        return plugin.resolveChapterPage(plugin.pageAddress(comicId, slot, pageIndex, cdn), forceReload)
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage = plugin.resolveChapterPage(pageUrl, forceReload)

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
        if (parsed.encodedPath == "/classify") {
            BaozimhFilters.resolve(parsed) ?: return null
            return parsed.withHost(plugin.descriptor.defaultHost).toString()
        }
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
        if (parsed.encodedPath == "/classify") return BaozimhFilters.resolve(parsed)?.let { ResolvedLink.Feed(it) }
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
