package com.raven.app.sites.comic

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.nodes.Document

/**
 * Pure HTML parsers for [JmcomicSitePlugin] (catalogue cards, album details, chapters,
 * scrambled reader pages, related recommendations, and comments).
 *
 * Reader/chapter parsing lives in [JmcomicChapterParser]; shared anchor/count helpers live in
 * `JmcomicHtmlSupport.kt`.
 */
internal class JmcomicHtmlParser(
    private val descriptor: SiteDescriptor,
    private val parseIdentity: (ComicUrl) -> JmcomicSitePlugin.ResourceIdentity?,
    private val parseFeedLink: (ComicUrl) -> FeedRequest?,
    private val validateMediaUrl: (ComicUrl, String) -> ComicUrl?,
    private val canonicalResourceUrl: (JmcomicSitePlugin.ResourceIdentity) -> String,
    private val buildPageUrl: (String, Int) -> String,
) {

    private val chapterParser = JmcomicChapterParser(parseIdentity, validateMediaUrl, canonicalResourceUrl, buildPageUrl)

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
        val cards = parseCards(doc)
        val isEmptySearch = base.encodedPath.trimEnd('/') == SEARCH_PATH &&
            (cards.isEmpty() || hasEmptySearchMarker(doc))

        val entries = if (isEmptySearch) {
            emptyList()
        } else {
            cards.map { card ->
                buildJmMediaItem(
                    identity = card.identity,
                    title = card.title,
                    coverUrl = card.coverUrl,
                    canonicalResourceUrl = canonicalResourceUrl,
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
                val targetFeed = parseFeedLink(target) ?: return@any false
                sameJmPaginationFeed(targetFeed, activeFeed.copy(page = nextPage))
            }

        return FeedPage(
            items = entries,
            nextPage = if (hasNext) nextPage else null,
            hasMore = hasNext,
            title = heading,
        )
    }

    fun hasCards(doc: Document): Boolean = parseCards(doc).isNotEmpty()

    private fun hasEmptySearchMarker(doc: Document): Boolean =
        EMPTY_SEARCH_MARKERS.any { marker ->
            doc.getElementsContainingOwnText(marker).any { it.closest(".list-col") == null }
        }

    private fun sameJmPaginationFeed(target: FeedRequest, expected: FeedRequest): Boolean {
        if (target == expected) return true
        val relevanceAlias =
            (target.sort == FeedSort.RELEVANCE && expected.sort == FeedSort.NEWEST) ||
                (target.sort == FeedSort.NEWEST && expected.sort == FeedSort.RELEVANCE)
        return relevanceAlias && target.copy(sort = expected.sort) == expected
    }

    private fun parseCards(doc: Document, containerSelector: String = ".list-col"): List<Card> {
        val base = ComicUrl.parse(doc.location()) ?: return emptyList()
        return doc.select(containerSelector).mapNotNull { card ->
            val overlay = card.selectFirst(".thumb-overlay-albums, .thumb-overlay") ?: return@mapNotNull null
            val link = overlay.selectFirst("a[href]") ?: return@mapNotNull null
            val resolved = base.resolve(link.attr("href")) ?: return@mapNotNull null
            val identity = parseIdentity(resolved)?.takeIf { it.kind == "album" } ?: return@mapNotNull null
            val title = HtmlUrlCleaner.cleanText(card.selectFirst(".video-title")?.text().orEmpty())
            if (title.isBlank()) return@mapNotNull null
            val tags = parseJmTagAnchors(descriptor, card.select(".tags a, .label-tags a"))
            val author = parseJmAuthorAnchor(
                descriptor,
                card.selectFirst(".title-truncate a[href*='/search/photos'], .author a, a[data-type=author]"),
            )
            val likes = card.selectFirst(".label-loveicon span, .love-count, span[id^=albim_likes_]")
                ?.text()?.let(::parseJmCompactCount)
            Card(
                identity = identity,
                title = title,
                coverUrl = extractJmCoverUrl(base, overlay.selectFirst("img"), validateMediaUrl),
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
            val chapterId = extractJmChapterId(base, anchor, parseIdentity) ?: return@mapNotNull null
            val label = HtmlUrlCleaner.cleanText(anchor.text()).ifBlank { "章节 $chapterId" }
            JmcomicSitePlugin.Episode(chapterId, label)
        }.distinctBy { it.id }

        val readingId = doc.select("a.reading[href]")
            .firstNotNullOfOrNull { extractJmChapterId(base, it, parseIdentity) }
            ?: episodes.firstOrNull()?.id
            ?: doc.selectFirst(".read-block .reading[data-aid=$expectedId]")?.let {
                doc.select(".thumb-overlay > a[href]").mapNotNull { link ->
                    extractJmChapterId(base, link, parseIdentity)
                }.firstOrNull { it == expectedId }
            }
            ?: throw SiteException.ParseError("禁漫天堂未提供公开阅读入口", siteId = SiteId.JMCOMIC)

        val coverUrl = doc.select("img[itemprop=image]")
            .asSequence()
            .map { extractJmCoverUrl(base, it, validateMediaUrl) }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()

        val description = HtmlUrlCleaner.cleanText(
            doc.selectFirst("meta[name=description]")?.attr("content").orEmpty(),
        )

        val detailTags = parseJmTagAnchors(
            descriptor,
            doc.select(
                "span[data-type=tags] a, #intro-block .tag-block a, .tag-block a[href*='/search/photos'], .tags a",
            ),
        )
        val detailAuthors = doc.select("span[data-type=author] a, #intro-block .author-block a")
            .mapNotNull { parseJmAuthorAnchor(descriptor, it) }
            .distinctBy { it.id }
        val detailCharacters = parseJmTagAnchors(
            descriptor,
            doc.select("span[data-type=actor] a, span[data-type=works] a"),
            namespace = "character",
            mainTag = "0",
        )
        val likes = doc.selectFirst("#albim_likes_$expectedId, span[id^=albim_likes_]")
            ?.text()?.let(::parseJmCompactCount)
        val views = doc.selectFirst("span[itemprop=interactionCount]")
            ?.text()?.let(::parseJmCompactCount)
        val dateLabel = HtmlUrlCleaner.cleanText(
            doc.selectFirst("span[itemprop=dateModified]")?.text().orEmpty()
                .ifBlank { doc.selectFirst("span[itemprop=datePublished]")?.text().orEmpty() },
        ).ifBlank { null }

        val related = parseCards(
            doc,
            "#related-block .list-col, .related-albums .list-col, .owl-carousel .list-col, #related_list .list-col",
        ).filterNot { it.identity.id == expectedId }
            .map { card ->
                buildJmMediaItem(
                    identity = card.identity,
                    title = card.title,
                    coverUrl = card.coverUrl,
                    canonicalResourceUrl = canonicalResourceUrl,
                    author = card.author,
                    tags = card.tags,
                    likes = card.likes,
                )
            }.distinctBy { it.id }

        val comments = parseJmComments(doc)

        return JmcomicSitePlugin.ParsedAlbum(
            item = buildJmMediaItem(
                identity = expectedIdentity,
                title = title,
                coverUrl = coverUrl,
                canonicalResourceUrl = canonicalResourceUrl,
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

    fun parseComments(doc: Document): List<CommentItem> = parseJmComments(doc)

    fun buildChapterFeed(album: JmcomicSitePlugin.ParsedAlbum): FeedPage {
        val items = album.episodes.map { episode ->
            val item = buildJmMediaItem(
                identity = JmcomicSitePlugin.ResourceIdentity("photo", episode.id),
                title = "${album.item.title} · ${episode.title}",
                coverUrl = album.item.coverUrl,
                canonicalResourceUrl = canonicalResourceUrl,
            )
            item.inJmAlbum(album.item.id, episode.id, item.url)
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

    fun parseChapter(doc: Document, chapterId: String): JmcomicSitePlugin.ParsedChapter =
        chapterParser.parseChapter(doc, chapterId)

    fun buildGalleryDetail(
        album: JmcomicSitePlugin.ParsedAlbum?,
        chapter: JmcomicSitePlugin.ParsedChapter,
    ): GalleryDetail = chapterParser.buildGalleryDetail(album, chapter)

    private companion object {
        private const val SEARCH_PATH = "/search/photos"
        private val EMPTY_SEARCH_MARKERS = listOf(
            "查无A漫", "查無A漫", "找不到", "没有找到", "沒有找到", "暂无", "暫無",
        )
    }
}
