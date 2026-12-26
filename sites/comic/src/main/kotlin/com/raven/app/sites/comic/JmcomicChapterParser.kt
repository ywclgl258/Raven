package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.SitePageParser
import org.jsoup.nodes.Document

/** Chapter (reader) parsing extracted from [JmcomicHtmlParser]. */
internal val jmChapterParser = SitePageParser(395, large = true) { int(-2) }

internal class JmcomicChapterParser(
    private val parseIdentity: (ComicUrl) -> JmcomicSitePlugin.ResourceIdentity?,
    private val validateMediaUrl: (ComicUrl, String) -> ComicUrl?,
    private val canonicalResourceUrl: (JmcomicSitePlugin.ResourceIdentity) -> String,
    private val buildPageUrl: (String, Int) -> String,
) {

    private data class ChapterImage(val index: Int?, val original: String, val containerId: String?)

    private fun chapterBase(location: String, chapterId: String): ComicUrl {
        val base = ComicUrl.requireParse(location, SiteId.JMCOMIC)
        if (parseIdentity(base) != JmcomicSitePlugin.ResourceIdentity("photo", chapterId)) {
            throw SiteException.ParseError("禁漫天堂返回了其他章节", siteId = SiteId.JMCOMIC)
        }
        return base
    }

    fun nativeChapter(page: JmPublicPage, chapterId: String, strict: Boolean): JmcomicSitePlugin.ParsedChapter? {
        val base = chapterBase(page.location, chapterId)
        return jmChapterParser.decode(page.body, page.parsedFrame) {
            val title = text()
            val aid = if (flag()) text() else null
            val speed = flag()
            val displayId = text().toLongOrNull()
            val images = buildList<ChapterImage> {
                while (hasRemaining()) add(ChapterImage(text().toIntOrNull(), text(), if (flag()) text() else null))
            }
            if (images.isEmpty() && strict) checkPaymentNotice(page, base)
            if (!strict && (title.isBlank() || images.isEmpty() || images.any { (it.index ?: -1) < 0 })) {
                return@decode null
            }
            assemble(base, chapterId, title, aid, speed, displayId, images)
        }
    }

    private fun checkPaymentNotice(page: JmPublicPage, base: ComicUrl) {
        RustParsers.largeRequest(395, {
            int(-1)
            text(page.body)
        }) {
            while (hasRemaining()) checkNoticeLink(base, text())
        }
    }

    private fun checkNoticeLink(base: ComicUrl, href: String) {
        val target = base.resolve(href)
        if (target?.host == base.host && target.isDefaultHttpsPort && target.encodedPath == "/payment") {
            throw SiteException.Unsupported("原站仅返回付费提示，未提供公开阅读页", SiteId.JMCOMIC)
        }
    }

    fun parseChapter(doc: Document, chapterId: String): JmcomicSitePlugin.ParsedChapter {
        val base = chapterBase(doc.location(), chapterId)
        val title = HtmlUrlCleaner.cleanText(doc.selectFirst("h1.pull-left")?.text().orEmpty())
        val images = doc.select("img[id^=album_photo]")
        if (images.isEmpty()) {
            doc.select(".scramble-page.thewayhome a[href]").forEach { checkNoticeLink(base, it.attr("href")) }
        }

        val vars = HashMap<String, String>()
        doc.select("script:not([src])").forEach { scriptEl ->
            JM_SCRIPT_VAR_REGEX.findAll(scriptEl.data()).forEach { m ->
                vars[m.groupValues[1]] = m.groupValues[3]
            }
        }
        val rows = images.map { image ->
            val container = image.parent()?.takeIf { it.hasClass("scramble-page") }
            ChapterImage(image.attr("data-page").toIntOrNull(), image.attr("data-original"), container?.id())
        }
        return assemble(base, chapterId, title, vars["aid"], vars["speed"] == "1", vars["scramble_id"]?.toLongOrNull(), rows)
    }

    private fun assemble(
        base: ComicUrl,
        chapterId: String,
        title: String,
        aid: String?,
        speed: Boolean,
        displayId: Long?,
        images: List<ChapterImage>,
    ): JmcomicSitePlugin.ParsedChapter {
        if (title.isBlank() || images.isEmpty()) {
            throw SiteException.ParseError("禁漫天堂未返回可识别的公开图页", siteId = SiteId.JMCOMIC)
        }
        if (aid != null && aid != chapterId) {
            throw SiteException.ParseError("禁漫天堂返回了其他章节脚本参数", siteId = SiteId.JMCOMIC)
        }

        fun page(img: ChapterImage): JmcomicSitePlugin.ParsedPage {
            val pageIdx = img.index?.takeIf { it >= 0 }
                ?: throw SiteException.ParseError("禁漫天堂图页编号无效", siteId = SiteId.JMCOMIC)
            val mediaUrl = validateMediaUrl(base, img.original)
                ?: throw SiteException.ParseError("JMComic 第 ${pageIdx + 1} 页返回未知图源", siteId = SiteId.JMCOMIC)
            val segments = mediaUrl.pathSegments
            if (segments.size != 4 ||
                segments.take(3) != listOf("media", "photos", chapterId) ||
                !JM_MEDIA_FILE_REGEX.matches(segments.last())
            ) {
                throw SiteException.ParseError(
                    "JMComic 第 ${pageIdx + 1} 页的图片路径与当前章节不匹配",
                    siteId = SiteId.JMCOMIC,
                )
            }

            val filename = segments.last()
            val (strips, seed) = if (img.containerId == null || speed || filename.endsWith(".gif", ignoreCase = true)) {
                0 to null
            } else {
                val scrambleId = displayId
                    ?: throw SiteException.ParseError("禁漫天堂图页缺少公开显示参数", siteId = SiteId.JMCOMIC)
                if (aid != chapterId || img.containerId != filename) {
                    throw SiteException.ParseError("禁漫天堂图页显示参数与图片地址不符", siteId = SiteId.JMCOMIC)
                }
                val filenameStem = filename.substringBefore('.')
                val computedStrips = JmcomicStripMath.computeStripCount(
                    chapterId = chapterId.toLong(),
                    scrambleId = scrambleId,
                    filenameStem = filenameStem,
                )
                val seedValue = if (computedStrips > 0) "$chapterId:$scrambleId:$filenameStem" else null
                computedStrips to seedValue
            }

            return JmcomicSitePlugin.ParsedPage(
                imageUrl = mediaUrl.toString(),
                stripCount = strips,
                unscrambleSeed = seed,
            )
        }

        val pages = if (images.indices.all { images[it].index == it }) {
            images.map(::page)
        } else {
            val indexed = images.map { it.index to page(it) }.distinct().sortedBy { it.first }
            if (!indexed.indices.all { indexed[it].first == it }) {
                throw SiteException.ParseError("禁漫天堂图页列表不完整或编号重复", siteId = SiteId.JMCOMIC)
            }
            indexed.map { it.second }
        }

        return JmcomicSitePlugin.ParsedChapter(
            id = chapterId,
            title = title,
            referer = base.toString(),
            pages = pages,
        )
    }

    fun buildGalleryDetail(
        album: JmcomicSitePlugin.ParsedAlbum?,
        chapter: JmcomicSitePlugin.ParsedChapter,
    ): GalleryDetail {
        val count = chapter.pages.size
        val baseItem = album?.item ?: buildJmMediaItem(
            identity = JmcomicSitePlugin.ResourceIdentity("photo", chapter.id),
            title = chapter.title,
            coverUrl = "",
            canonicalResourceUrl = canonicalResourceUrl,
        )
        val pages = chapter.pages.mapIndexed { idx, p ->
            val pageNum = idx + 1
            GalleryPage(
                index = pageNum,
                pageUrl = buildPageUrl(chapter.id, pageNum),
                imageUrl = p.imageUrl,
                stripCount = p.stripCount,
                unscrambleSeed = p.unscrambleSeed,
            )
        }
        val chaptersUrl = if (album != null && album.episodes.size > 1) {
            "${album.item.url}#${JmcomicSitePlugin.CHAPTERS_FRAGMENT}"
        } else {
            null
        }
        return GalleryDetail(
            item = baseItem.copy(
                pageCount = count,
                extra = baseItem.extra + buildMap {
                    if (album != null) put("comicId", album.item.id)
                    put("chapterId", chapter.id)
                    put("imageReferer", chapter.referer)
                },
            ),
            description = album?.description.orEmpty(),
            tags = album?.tags.orEmpty(),
            authors = album?.authors.orEmpty(),
            characters = album?.characters.orEmpty(),
            comments = album?.comments.orEmpty(),
            related = album?.related.orEmpty(),
            pageCount = count,
            pages = pages,
            chaptersUrl = chaptersUrl,
        )
    }

    private companion object {
        private val JM_MEDIA_FILE_REGEX =
            Regex("""^[0-9]+\.(?:jpe?g|png|gif|webp|avif)$""", RegexOption.IGNORE_CASE)
        private val JM_SCRIPT_VAR_REGEX =
            Regex("""(?:^|(?<=[;\r\n]))\s*(?:var|let|const)\s+(scramble_id|aid|speed)\s*=\s*(['"]?)([0-9]*)\2\s*;""")
    }
}
