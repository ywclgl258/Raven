package com.raven.app.sites.comic

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.JmcomicStripMath
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.select.Elements

/**
 * Pure HTML parsers for [JmcomicSitePlugin] (catalogue cards, album details, chapters,
 * scrambled reader pages, related recommendations, and comments).
 */
internal class JmcomicHtmlParser(
    private val descriptor: SiteDescriptor,
    private val parseIdentity: (ComicUrl) -> JmcomicSitePlugin.ResourceIdentity?,
    private val parseFeedLink: (ComicUrl) -> FeedRequest?,
    private val validateMediaUrl: (ComicUrl, String) -> ComicUrl?,
    private val canonicalResourceUrl: (JmcomicSitePlugin.ResourceIdentity) -> String,
    private val buildPageUrl: (String, Int) -> String,
) {

    private data class Card(
        val identity: JmcomicSitePlugin.ResourceIdentity,
        val title: String,
        val coverUrl: String,
        val author: AuthorRef? = null,
        val tags: List<TagRef> = emptyList(),
        val likes: Long? = null,
    )

    fun parseFeed(doc: Document, request: FeedRequest, heading: String): FeedPage {
        val base = ComicUrl.requireParse(doc.location(), SiteId.JMCOMIC)
        val isEmptySearch = base.encodedPath == SEARCH_PATH &&
            doc.select("span.text-danger").any { it.text().trim() == "查無A漫." } &&
            doc.select("h3").any { text ->
                val t = text.text().trim()
                t.startsWith("找不到和") && t.endsWith("相符的內容")
            }

        val entries = if (isEmptySearch) {
            emptyList()
        } else {
            parseCards(doc).map { card ->
                buildMediaItem(
                    identity = card.identity,
                    title = card.title,
                    coverUrl = card.coverUrl,
                    author = card.author,
                    tags = card.tags,
                    likes = card.likes,
                )
            }.distinctBy { it.id }
        }

        if (entries.isEmpty() && !isEmptySearch) {
            throw SiteException.Network("禁漫天堂未返回可识别的漫画列表", siteId = SiteId.JMCOMIC)
        }

        val activeFeed = parseFeedLink(base)
            ?: throw SiteException.ParseError("无法识别禁漫天堂列表地址：${doc.location()}", siteId = SiteId.JMCOMIC)
        val nextPage = if (request.page < Int.MAX_VALUE) request.page + 1 else null
        val hasNext = entries.isNotEmpty() && nextPage != null &&
            doc.select(".pagination a[href], .pagination option[value]").any { el ->
                val attr = if (el.tagName().equals("option", ignoreCase = true)) "value" else "href"
                val target = base.resolve(el.attr(attr)) ?: return@any false
                parseFeedLink(target) == activeFeed.copy(page = nextPage)
            }

        return FeedPage(
            items = entries,
            nextPage = if (hasNext) nextPage else null,
            hasMore = hasNext,
            title = heading,
        )
    }

    fun hasCards(doc: Document): Boolean = parseCards(doc).isNotEmpty()

    private fun parseCards(doc: Document, containerSelector: String = ".list-col"): List<Card> {
        val base = ComicUrl.parse(doc.location()) ?: return emptyList()
        return doc.select(containerSelector).mapNotNull { card ->
            val overlay = card.selectFirst(".thumb-overlay-albums, .thumb-overlay") ?: return@mapNotNull null
            val link = overlay.selectFirst("a[href]") ?: return@mapNotNull null
            val resolved = base.resolve(link.attr("href")) ?: return@mapNotNull null
            val identity = parseIdentity(resolved)?.takeIf { it.kind == "album" } ?: return@mapNotNull null
            val title = HtmlUrlCleaner.cleanText(card.selectFirst(".video-title")?.text().orEmpty())
            if (title.isBlank()) return@mapNotNull null
            val tags = parseTagAnchors(card.select(".tags a, .label-tags a"))
            val author = parseAuthorAnchor(
                card.selectFirst(".title-truncate a[href*='/search/photos'], .author a, a[data-type=author]"),
            )
            val likes = card.selectFirst(".label-loveicon span, .love-count, span[id^=albim_likes_]")
                ?.text()?.let(::parseCompactCount)
            Card(
                identity = identity,
                title = title,
                coverUrl = extractCoverUrl(base, overlay.selectFirst("img")),
                author = author,
                tags = tags,
                likes = likes,
            )
        }
    }

    fun parseAlbum(doc: Document, expectedId: String): JmcomicSitePlugin.ParsedAlbum {
        val base = ComicUrl.requireParse(doc.location(), SiteId.JMCOMIC)
        val title = HtmlUrlCleaner.cleanText(doc.selectFirst("#book-name")?.text().orEmpty())
        if (title.isBlank()) {
            throw SiteException.Network("禁漫天堂未返回可识别的漫画详情", siteId = SiteId.JMCOMIC)
        }
        val expectedIdentity = JmcomicSitePlugin.ResourceIdentity("album", expectedId)
        if (parseIdentity(base) != expectedIdentity) {
            throw SiteException.ParseError("禁漫天堂返回了其他漫画", siteId = SiteId.JMCOMIC)
        }

        val episodes = doc.select("#episode-block .episode a[href]").mapNotNull { anchor ->
            val chapterId = extractChapterId(base, anchor) ?: return@mapNotNull null
            val label = HtmlUrlCleaner.cleanText(anchor.text()).ifBlank { "章节 $chapterId" }
            JmcomicSitePlugin.Episode(chapterId, label)
        }.distinctBy { it.id }

        val readingId = doc.select("a.reading[href]")
            .firstNotNullOfOrNull { extractChapterId(base, it) }
            ?: episodes.firstOrNull()?.id
            ?: throw SiteException.ParseError("禁漫天堂未提供公开阅读入口", siteId = SiteId.JMCOMIC)

        val coverUrl = doc.select("img[itemprop=image]")
            .asSequence()
            .map { extractCoverUrl(base, it) }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()

        val description = HtmlUrlCleaner.cleanText(
            doc.selectFirst("meta[name=description]")?.attr("content").orEmpty(),
        )

        val detailTags = parseTagAnchors(
            doc.select(
                "span[data-type=tags] a, #intro-block .tag-block a, .tag-block a[href*='/search/photos'], .tags a",
            ),
        )
        val detailAuthors = doc.select("span[data-type=author] a, #intro-block .author-block a")
            .mapNotNull(::parseAuthorAnchor)
            .distinctBy { it.id }
        val detailCharacters = parseTagAnchors(
            doc.select("span[data-type=actor] a, span[data-type=works] a"),
            namespace = "character",
        )
        val likes = doc.selectFirst("#albim_likes_$expectedId, span[id^=albim_likes_]")
            ?.text()?.let(::parseCompactCount)
        val views = doc.selectFirst("span[itemprop=interactionCount]")
            ?.text()?.let(::parseCompactCount)
        val dateLabel = HtmlUrlCleaner.cleanText(
            doc.selectFirst("span[itemprop=dateModified]")?.text().orEmpty()
                .ifBlank { doc.selectFirst("span[itemprop=datePublished]")?.text().orEmpty() },
        ).ifBlank { null }

        val related = parseCards(
            doc,
            "#related-block .list-col, .related-albums .list-col, .owl-carousel .list-col, #related_list .list-col",
        ).filterNot { it.identity.id == expectedId }
            .map { card ->
                buildMediaItem(
                    identity = card.identity,
                    title = card.title,
                    coverUrl = card.coverUrl,
                    author = card.author,
                    tags = card.tags,
                    likes = card.likes,
                )
            }.distinctBy { it.id }

        val comments = parseComments(doc)

        return JmcomicSitePlugin.ParsedAlbum(
            item = buildMediaItem(
                identity = expectedIdentity,
                title = title,
                coverUrl = coverUrl,
                author = detailAuthors.firstOrNull(),
                tags = detailTags,
                likes = likes,
                views = views,
                dateLabel = dateLabel,
            ),
            readingId = readingId,
            episodes = episodes,
            description = description,
            tags = detailTags,
            authors = detailAuthors,
            characters = detailCharacters,
            related = related,
            comments = comments,
        )
    }

    fun parseComments(doc: Document): List<CommentItem> =
        doc.select("#comment-block .timeline-item, .panel-body .comment-item, .comment-list .comment-item")
            .mapIndexedNotNull { idx, item ->
                val body = HtmlUrlCleaner.cleanText(
                    item.selectFirst(".timeline-content, .comment-content, .comment-text, p")?.text().orEmpty(),
                )
                if (body.isBlank()) return@mapIndexedNotNull null
                val author = HtmlUrlCleaner.cleanText(
                    item.selectFirst(".timeline-username, .comment-author, .username, a")?.text().orEmpty(),
                ).ifBlank { "匿名" }
                val time = HtmlUrlCleaner.cleanText(
                    item.selectFirst(".timeline-date, .comment-time, time, .date")?.text().orEmpty(),
                )
                val id = item.attr("data-cid").ifBlank { item.id() }.ifBlank { "jm-c-${idx + 1}" }
                CommentItem(
                    id = id,
                    author = author,
                    body = body,
                    timestampLabel = time,
                )
            }

    fun buildChapterFeed(album: JmcomicSitePlugin.ParsedAlbum): FeedPage {
        val items = album.episodes.map { episode ->
            buildMediaItem(
                identity = JmcomicSitePlugin.ResourceIdentity("photo", episode.id),
                title = "${album.item.title} · ${episode.title}",
                coverUrl = album.item.coverUrl,
            )
        }
        return FeedPage(
            items = items,
            nextPage = null,
            hasMore = false,
            totalCount = items.size,
            totalPages = 1,
            title = "全部章节",
        )
    }

    fun parseChapter(doc: Document, chapterId: String): JmcomicSitePlugin.ParsedChapter {
        val base = ComicUrl.requireParse(doc.location(), SiteId.JMCOMIC)
        if (parseIdentity(base) != JmcomicSitePlugin.ResourceIdentity("photo", chapterId)) {
            throw SiteException.ParseError("禁漫天堂返回了其他章节", siteId = SiteId.JMCOMIC)
        }
        val title = HtmlUrlCleaner.cleanText(doc.selectFirst("h1.pull-left")?.text().orEmpty())
        val images = doc.select("img[id^=album_photo]")
        if (title.isBlank() || images.isEmpty()) {
            throw SiteException.ParseError("禁漫天堂未返回可识别的公开图页", siteId = SiteId.JMCOMIC)
        }

        val vars = HashMap<String, String>()
        doc.select("script:not([src])").forEach { scriptEl ->
            SCRIPT_VAR_REGEX.findAll(scriptEl.data()).forEach { m ->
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
                !MEDIA_FILE_REGEX.matches(segments.last())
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
        val baseItem = album?.item ?: buildMediaItem(
            identity = JmcomicSitePlugin.ResourceIdentity("photo", chapter.id),
            title = chapter.title,
            coverUrl = "",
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

    private fun parseTagAnchors(elements: Elements, namespace: String = ""): List<TagRef> {
        val result = ArrayList<TagRef>()
        val seen = HashSet<String>()
        for (anchor in elements) {
            val label = HtmlUrlCleaner.cleanText(anchor.text()).removePrefix("#").trim()
            if (label.isEmpty()) continue
            val key = label.lowercase()
            if (seen.add(key)) {
                val searchUrl = ComicUrl.requireParse(descriptor.baseUrl, SiteId.JMCOMIC)
                    .addPathSegments("search/photos")
                    .addQueryParameter("search_query", label)
                    .addQueryParameter("main_tag", "3")
                    .toString()
                result.add(TagRef(slug = label, label = label, namespace = namespace, url = searchUrl))
            }
        }
        return result
    }

    private fun parseAuthorAnchor(anchor: Element?): AuthorRef? {
        if (anchor == null) return null
        val name = HtmlUrlCleaner.cleanText(anchor.text()).trim()
        if (name.isEmpty()) return null
        val searchUrl = ComicUrl.requireParse(descriptor.baseUrl, SiteId.JMCOMIC)
            .addPathSegments("search/photos")
            .addQueryParameter("search_query", name)
            .addQueryParameter("main_tag", "2")
            .toString()
        return AuthorRef(id = name, name = name, role = "author", url = searchUrl)
    }

    private fun buildMediaItem(
        identity: JmcomicSitePlugin.ResourceIdentity,
        title: String,
        coverUrl: String,
        author: AuthorRef? = null,
        tags: List<TagRef> = emptyList(),
        likes: Long? = null,
        views: Long? = null,
        dateLabel: String? = null,
    ): MediaItem = MediaItem(
        siteId = SiteId.JMCOMIC,
        id = if (identity.kind == "album") identity.id else "chapter-${identity.id}",
        url = canonicalResourceUrl(identity),
        kind = MediaKind.COMIC,
        title = title,
        coverUrl = coverUrl,
        views = views,
        likes = likes,
        dateLabel = dateLabel,
        author = author,
        tags = tags,
    )

    private fun extractChapterId(base: ComicUrl, anchor: Element): String? =
        base.resolve(anchor.attr("href"))?.let(parseIdentity)?.takeIf { it.kind == "photo" }?.id

    private fun extractCoverUrl(base: ComicUrl, img: Element?): String {
        if (img == null) return ""
        for (attr in COVER_ATTRS) {
            val resolved = validateMediaUrl(base, img.attr(attr)) ?: continue
            val segs = resolved.pathSegments
            if (segs.size == 3 && segs.take(2) == listOf("media", "albums") && COVER_FILE_REGEX.matches(segs.last())) {
                return resolved.toString()
            }
        }
        return ""
    }

    private fun parseCompactCount(raw: String): Long? {
        val cleaned = raw.trim().replace(",", "").uppercase()
        if (cleaned.isEmpty()) return null
        val match = COMPACT_COUNT_REGEX.find(cleaned) ?: return null
        val num = match.groupValues[1].toDoubleOrNull() ?: return null
        val mult = when (match.groupValues[2]) {
            "K" -> 1_000.0
            "M" -> 1_000_000.0
            "W", "万", "萬" -> 10_000.0
            else -> 1.0
        }
        return (num * mult).toLong().takeIf { it > 0L }
    }

    private companion object {
        private const val SEARCH_PATH = "/search/photos"
        private val COVER_ATTRS: List<String> = listOf("data-original", "data-src", "src")
        private val MEDIA_FILE_REGEX = Regex("""^[0-9]+\.(?:jpe?g|png|gif|webp|avif)$""", RegexOption.IGNORE_CASE)
        private val COVER_FILE_REGEX =
            Regex("""^[0-9]+(?:_[0-9]+x[0-9]+)?\.(?:jpe?g|png|gif|webp|avif)$""", RegexOption.IGNORE_CASE)
        private val SCRIPT_VAR_REGEX =
            Regex("""(?:^|(?<=[;\r\n]))\s*(?:var|let|const)\s+(scramble_id|aid|speed)\s*=\s*(['"]?)([0-9]*)\2\s*;""")
        private val COMPACT_COUNT_REGEX = Regex("""(\d+(?:\.\d+)?)\s*([KMW万萬]?)""")
    }
}
