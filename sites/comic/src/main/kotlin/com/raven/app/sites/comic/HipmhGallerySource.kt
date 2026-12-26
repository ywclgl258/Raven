package com.raven.app.sites.comic

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GallerySource

/**
 * Gallery detail, paging, and page-image resolution for the 嬉皮漫畫 plugin.
 */
internal class HipmhGallerySource(
    private val site: HipmhSitePlugin,
) : GallerySource {

    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        parseChapterHid(url)?.let { hid -> return site.loadChapterDetail(hid, altLine = isAltLine(url)) }
        val mid = extractWorkSlug(url)
            ?: throw SiteException.ParseError("无法识别嬉皮漫畫地址：$url", siteId = SiteId.HIPMH)
        val canonical = "${site.descriptor.baseUrl}/works/$mid"
        val page = site.fetchHtml(canonical, site.parser.detailParser(canonical, mid))
        val parsedWork = site.parser.parseWorkDetail(page.response.bodyText(), canonical, mid, page.parsedFrame)

        val chapters = site.loadChapters(mid = mid, configMid = parsedWork.configMid, throwOnError = false)
        val firstHid = chapters.firstOrNull()?.hid
        val pages = if (firstHid != null) {
            site.loadChapterPages(firstHid, forceReload = false, altLine = false)
        } else {
            emptyList()
        }
        return GalleryDetail(
            item = MediaItem(
                siteId = SiteId.HIPMH,
                id = mid,
                url = canonical,
                kind = MediaKind.SERIAL_COMIC,
                title = parsedWork.title,
                coverUrl = parsedWork.coverUrl,
                pageCount = pages.size,
                author = parsedWork.authors.firstOrNull(),
                tags = parsedWork.tags,
                extra = buildMap {
                    put("comicId", mid)
                    put("chapterHid", firstHid.orEmpty())
                    if (parsedWork.configMid != null) put("shortMid", parsedWork.configMid)
                    parsedWork.statusLabel?.let { put("status", it) }
                },
            ),
            description = parsedWork.description,
            pageCount = pages.size.coerceAtLeast(1),
            pages = pages,
            tags = parsedWork.tags,
            authors = parsedWork.authors,
            categories = parsedWork.categories,
            related = parsedWork.related,
            chaptersUrl = if (chapters.size > 1) "$canonical#chapters" else null,
        )
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (pageIndex !in 1..detail.pageCount) {
            throw SiteException.NotFound("页码超出范围：$pageIndex / ${detail.pageCount}", siteId = SiteId.HIPMH)
        }
        if (!forceReload) {
            detail.pages.firstOrNull { it.index == pageIndex && it.imageUrl.isNotBlank() }?.let { return it }
        }
        val hid = detail.item.extra["chapterHid"].orEmpty().ifBlank {
            detail.pages.firstOrNull { it.index == pageIndex }?.pageUrl
                ?.let { ComicUrl.parse(it)?.pathSegments?.lastOrNull() }
                .orEmpty()
        }
        if (hid.isBlank()) {
            throw SiteException.ParseError("嬉皮漫畫章节信息缺失", siteId = SiteId.HIPMH)
        }
        val pages = site.loadChapterPages(hid, forceReload = forceReload, altLine = false)
        return pages.firstOrNull { it.index == pageIndex }
            ?: throw SiteException.NotFound("页码超出范围：$pageIndex / ${pages.size}", siteId = SiteId.HIPMH)
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val parsed = ComicUrl.parse(pageUrl)
            ?: throw SiteException.ParseError("无法识别嬉皮漫畫图页地址", siteId = SiteId.HIPMH)
        val hid = parseChapterHid(pageUrl)
            ?: throw SiteException.ParseError("无法识别嬉皮漫畫章节编号", siteId = SiteId.HIPMH)
        val pageIndex = parsed.fragment?.toIntOrNull()?.takeIf { it > 0 } ?: 1
        val altLine = isAltLine(pageUrl)
        val pages = site.loadChapterPages(hid, forceReload = forceReload, altLine = altLine)
        return pages.firstOrNull { it.index == pageIndex }
            ?: throw SiteException.NotFound("页码超出范围：$pageIndex / ${pages.size}", siteId = SiteId.HIPMH)
    }

    override fun reloadUrlOnError(cause: SiteException, page: GalleryPage): String? {
        if (cause is SiteException.AuthRequired) return null
        val parsed = ComicUrl.parse(page.pageUrl) ?: return null
        if (parsed.queryParameter("altLine") == "1") return null
        return parsed.setQueryParameter("altLine", "1").toString()
    }
}
