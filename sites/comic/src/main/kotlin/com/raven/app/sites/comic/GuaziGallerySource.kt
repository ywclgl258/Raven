package com.raven.app.sites.comic

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.GallerySource
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.Jsoup

/**
 * Gallery detail, paging, and page-image resolution for the 瓜子漫画 plugin.
 */
internal class GuaziGallerySource(
    private val descriptor: SiteDescriptor,
    private val api: GuaziApi,
    private val parser: GuaziParser,
    private val routing: GuaziRouting,
) : GallerySource {

    override suspend fun loadGalleryDetail(url: String): GalleryDetail {
        if (routing.isChapterUrl(url)) {
            return api.loadChapterDetail(url)
        }
        val comicId = routing.extractComicId(url)
            ?: throw SiteException.ParseError("无法识别瓜子漫画地址：$url", siteId = SiteId.GUAZIMANHUA)
        val canonical = "${descriptor.baseUrl}/comic.php?id=$comicId"
        val html = api.fetchHtml(canonical)
        val doc = Jsoup.parse(html, canonical)
        val title = HtmlUrlCleaner.cleanText(doc.selectFirst("h1")?.text().orEmpty())
            .ifBlank { "漫画 $comicId" }
        val rawCover = doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty().trim()
            .let { if (it.startsWith("//")) "https:$it" else it }
        val coverUrl = ComicUrl.parseStrictHttps(rawCover)
            ?.takeIf { descriptor.matchesMediaHost(it.host) || descriptor.matchesHost(it.host) }
            ?.toString()
            .orEmpty()
        val meta = parser.parseComicMetadata(doc)
        val chapters = parser.parseChapterEntries(doc)
        val firstChapter = chapters.firstOrNull()
        val pages = if (firstChapter != null && !firstChapter.locked) {
            api.loadChapterPages(firstChapter.id, allowEmpty = true)
        } else {
            emptyList()
        }
        val related = parser.parseComicCards(doc).filterNot { it.id == comicId }
        return GalleryDetail(
            item = MediaItem(
                siteId = SiteId.GUAZIMANHUA,
                id = comicId,
                url = canonical,
                kind = MediaKind.SERIAL_COMIC,
                title = title,
                coverUrl = coverUrl,
                pageCount = pages.size,
                dateLabel = meta.dateLabel,
                author = meta.authors.firstOrNull(),
                tags = meta.tags,
                extra = buildMap {
                    put("comicId", comicId)
                    put("chapterId", firstChapter?.id.orEmpty())
                    put("chapterTitle", firstChapter?.title.orEmpty())
                    if (firstChapter?.locked == true) markRestrictedChapter()
                    meta.statusLabel?.let { put("status", it) }
                },
            ),
            description = meta.description,
            pageCount = pages.size,
            pages = pages,
            tags = meta.tags,
            authors = meta.authors,
            categories = meta.categories,
            related = related,
            chaptersUrl = if (chapters.size > 1) "$canonical#${GuazimanhuaSitePlugin.CHAPTERS_FRAGMENT}" else null,
        )
    }

    override suspend fun loadGalleryPage(
        detail: GalleryDetail,
        pageIndex: Int,
        forceReload: Boolean,
    ): GalleryPage {
        if (pageIndex !in 1..detail.pageCount) {
            throw SiteException.NotFound("页码超出范围：$pageIndex / ${detail.pageCount}", siteId = SiteId.GUAZIMANHUA)
        }
        if (!forceReload) {
            detail.pages.firstOrNull { it.index == pageIndex && it.imageUrl.isNotBlank() }?.let { return it }
        }
        val chapterId = detail.item.extra["chapterId"].orEmpty().ifBlank {
            detail.pages.firstOrNull { it.index == pageIndex }?.pageUrl
                ?.let { ComicUrl.parse(it)?.queryParameter("id") }
                .orEmpty()
        }
        if (chapterId.isBlank()) {
            throw SiteException.ParseError("瓜子漫画章节信息缺失", siteId = SiteId.GUAZIMANHUA)
        }
        val pages = api.loadChapterPages(chapterId, allowCache = !forceReload)
        return pages.firstOrNull { it.index == pageIndex }
            ?: throw SiteException.NotFound("页码超出范围：$pageIndex / ${pages.size}", siteId = SiteId.GUAZIMANHUA)
    }

    override suspend fun resolvePageImage(
        pageUrl: String,
        preferOriginal: Boolean,
        forceReload: Boolean,
    ): GalleryPage {
        val identity = routing.parseChapterPageIdentity(pageUrl)
            ?: throw SiteException.ParseError("无法识别瓜子漫画图页地址：$pageUrl", siteId = SiteId.GUAZIMANHUA)
        val pages = api.loadChapterPages(identity.chapterId, allowCache = !forceReload)
        return pages.firstOrNull { it.index == identity.pageIndex }
            ?: throw SiteException.NotFound("页码超出范围：${identity.pageIndex} / ${pages.size}", siteId = SiteId.GUAZIMANHUA)
    }
}
