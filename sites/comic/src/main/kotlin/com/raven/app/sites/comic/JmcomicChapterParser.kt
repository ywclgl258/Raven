package com.raven.app.sites.comic

import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.nodes.Document

/** Chapter (reader) parsing extracted from [JmcomicHtmlParser]. */
internal class JmcomicChapterParser(
    private val parseIdentity: (ComicUrl) -> JmcomicSitePlugin.ResourceIdentity?,
    private val validateMediaUrl: (ComicUrl, String) -> ComicUrl?,
    private val canonicalResourceUrl: (JmcomicSitePlugin.ResourceIdentity) -> String,
    private val buildPageUrl: (String, Int) -> String,
) {

    fun parseChapter(doc: Document, chapterId: String): JmcomicSitePlugin.ParsedChapter {
        val base = ComicUrl.requireParse(doc.location(), SiteId.JMCOMIC)
        if (parseIdentity(base) != JmcomicSitePlugin.ResourceIdentity("photo", chapterId)) {
            throw SiteException.ParseError("禁漫天堂返回了其他章节", siteId = SiteId.JMCOMIC)
        }
        val title = HtmlUrlCleaner.cleanText(doc.selectFirst("h1.pull-left")?.text().orEmpty())
        val images = doc.select("img[id^=album_photo]")
        if (images.isEmpty() && doc.select(".scramble-page.thewayhome a[href]").any { link ->
                val target = base.resolve(link.attr("href"))
                target?.host == base.host && target.isDefaultHttpsPort && target.encodedPath == "/payment"
            }
        ) {
            throw SiteException.Unsupported("原站仅返回付费提示，未提供公开阅读页", SiteId.JMCOMIC)
        }
        if (title.isBlank() || images.isEmpty()) {
            throw SiteException.ParseError("禁漫天堂未返回可识别的公开图页", siteId = SiteId.JMCOMIC)
        }

        val vars = HashMap<String, String>()
        doc.select("script:not([src])").forEach { scriptEl ->
            JM_SCRIPT_VAR_REGEX.findAll(scriptEl.data()).forEach { m ->
                vars[m.groupValues[1]] = m.groupValues[3]
            }
        }
        if (vars["aid"] != null && vars["aid"] != chapterId) {
            throw SiteException.ParseError("禁漫天堂返回了其他章节脚本参数", siteId = SiteId.JMCOMIC)
        }

        val indexedPages = images.map { img ->
            val pageIdx = img.attr("data-page").toIntOrNull()?.takeIf { it >= 0 }
                ?: throw SiteException.ParseError("禁漫天堂图页编号无效", siteId = SiteId.JMCOMIC)
            val rawOriginal = img.attr("data-original")
            val mediaUrl = validateMediaUrl(base, rawOriginal)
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
            val container = img.parent()?.takeIf { it.hasClass("scramble-page") }
            val (strips, seed) = if (container == null || vars["speed"] == "1" || filename.endsWith(".gif", ignoreCase = true)) {
                0 to null
            } else {
                val scrambleId = vars["scramble_id"]?.toLongOrNull()
                    ?: throw SiteException.ParseError("禁漫天堂图页缺少公开显示参数", siteId = SiteId.JMCOMIC)
                if (vars["aid"] != chapterId || container.id() != filename) {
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

            pageIdx to JmcomicSitePlugin.ParsedPage(
                imageUrl = mediaUrl.toString(),
                stripCount = strips,
                unscrambleSeed = seed,
            )
        }.distinct().sortedBy { it.first }

        if (!indexedPages.withIndex().all { it.index == it.value.first }) {
            throw SiteException.ParseError("禁漫天堂图页列表不完整或编号重复", siteId = SiteId.JMCOMIC)
        }

        return JmcomicSitePlugin.ParsedChapter(
            id = chapterId,
            title = title,
            referer = base.toString(),
            pages = indexedPages.map { it.second },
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
