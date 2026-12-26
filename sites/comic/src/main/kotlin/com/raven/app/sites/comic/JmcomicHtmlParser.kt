package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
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
import com.raven.app.core.sitespi.SitePageParser
import org.jsoup.nodes.Document

/** DOM reference for JVM parity tests only. Network paths consume the raw page. */
internal fun JmPublicPage.document(): Document = org.jsoup.parser.Parser.parse(body, location)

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

    fun feedParser(search: Boolean) = SitePageParser(372, large = true) {
        strings(if (search) EMPTY_SEARCH_MARKERS else emptyList())
    }

    fun albumParser(expectedId: String) = SitePageParser(396, large = true) { text(expectedId) }

    fun nativeFeed(page: JmPublicPage, request: FeedRequest, heading: String): FeedPage? {
        val base = ComicUrl.requireParse(page.location, SiteId.JMCOMIC)
        val search = base.encodedPath == SEARCH_PATH
        return feedParser(search).decode(page.body, page.parsedFrame) {
            if (!hasRemaining()) return@decode ComicResponse.rejected(372)
            val links = List(count(4)) { text() }
            val cards = readCards(base)
            ComicResponse(assembleFeed(base, request, heading, cards, search && cards.isEmpty(), links.asSequence()))
        }?.value
    }

    private fun RustParsers.Frame.readCards(base: ComicUrl): List<Card> = buildList<Card> {
        while (hasRemaining()) {
            val identity = base.resolve(text())?.let(parseIdentity)
            val title = HtmlUrlCleaner.cleanText(text())
            val cover = jmCoverUrl(base, listOf(text(), text(), text()), validateMediaUrl)
            val author = jmAuthor(descriptor, text())
            val likes = parseJmCompactCount(text())
            val tags = buildList<TagRef> {
                repeat(count(4)) { add(jmTag(descriptor, HtmlUrlCleaner.cleanText(text()))) }
            }
            if (identity?.kind == "album" && title.isNotBlank()) {
                add(Card(identity, title, cover, author, tags, likes))
            }
        }
    }

    fun parseFeed(doc: Document, request: FeedRequest, heading: String): FeedPage {
        val base = ComicUrl.requireParse(doc.location(), SiteId.JMCOMIC)
        val cards = parseCards(doc)
        val isEmptySearch = base.encodedPath.trimEnd('/') == SEARCH_PATH &&
            (cards.isEmpty() || hasEmptySearchMarker(doc))

        val links = doc.select(".pagination a[href], .pagination option[value]").asSequence().map { el ->
            el.attr(if (el.tagName().equals("option", ignoreCase = true)) "value" else "href")
        }
        return assembleFeed(base, request, heading, cards, isEmptySearch, links)
    }

    private fun assembleFeed(
        base: ComicUrl, request: FeedRequest, heading: String, cards: List<Card>,
        isEmptySearch: Boolean, links: Sequence<String>,
    ): FeedPage {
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

        val activeFeed = parseFeedLink(base)
        if (entries.isEmpty() && (!isEmptySearch || activeFeed == null)) {
            throw SiteException.Network("禁漫天堂未返回可识别的漫画列表", siteId = SiteId.JMCOMIC)
        }

        if (activeFeed == null) {
            throw SiteException.ParseError("无法识别禁漫天堂列表地址：$base", siteId = SiteId.JMCOMIC)
        }
        val nextPage = if (request.page < Int.MAX_VALUE) request.page + 1 else null
        val hasNext = entries.isNotEmpty() && nextPage != null &&
            links.any { href ->
                val target = base.resolve(href) ?: return@any false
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

    data class AlbumFields(
        val episodes: List<JmcomicSitePlugin.Episode>,
        val tags: List<TagRef>,
        val authors: List<AuthorRef>,
        val characters: List<TagRef>,
    )

    fun nativeAlbumFields(
        rows: List<JmcomicSitePlugin.Episode>, tags: List<String>, authors: List<String>, characters: List<String>,
    ): AlbumFields? = RustParsers.request(378, {
        int(rows.size)
        rows.forEach {
            text(it.id)
            text(it.title)
        }
        strings(tags)
        strings(authors)
        strings(characters)
    }) {
        fun count(limit: Int) = int().also { require(it in 0..limit) }
        val episodes = buildList<JmcomicSitePlugin.Episode> {
            repeat(count(rows.size)) {
                val id = text().also { require(it.isNotBlank() && it.all(Char::isDigit)) }
                add(JmcomicSitePlugin.Episode(id, text()))
            }
        }
        val topics = buildList<TagRef> { repeat(count(tags.size)) { add(jmTag(descriptor, text())) } }
        val artists = buildList<AuthorRef> {
            repeat(count(authors.size)) { jmAuthor(descriptor, text())?.let(::add) }
        }
        val actors = buildList<TagRef> {
            repeat(count(characters.size)) { add(jmTag(descriptor, text(), namespace = "character", mainTag = "0")) }
        }
        AlbumFields(episodes, topics, artists, actors)
    }

    fun parseAlbum(doc: Document, expectedId: String): JmcomicSitePlugin.ParsedAlbum {
        val base = ComicUrl.requireParse(doc.location(), SiteId.JMCOMIC)
        val title = HtmlUrlCleaner.cleanText(doc.selectFirst("#book-name")?.text().orEmpty())
        val expectedIdentity = JmcomicSitePlugin.ResourceIdentity("album", expectedId)
        validateAlbum(base, expectedIdentity, title)

        val episodeRows = doc.select("#episode-block .episode a[href]").mapNotNull { anchor ->
            val chapterId = extractJmChapterId(base, anchor, parseIdentity) ?: return@mapNotNull null
            JmcomicSitePlugin.Episode(chapterId, HtmlUrlCleaner.cleanText(anchor.text()))
        }
        val tagLinks = doc.select(
            "span[data-type=tags] a, #intro-block .tag-block a, .tag-block a[href*='/search/photos'], .tags a",
        )
        val authorLinks = doc.select("span[data-type=author] a, #intro-block .author-block a")
        val characterLinks = doc.select("span[data-type=actor] a, span[data-type=works] a")
        val fields = if (RustParsers.available) {
            nativeAlbumFields(
                episodeRows, tagLinks.map { HtmlUrlCleaner.cleanText(it.text()) },
                authorLinks.map { HtmlUrlCleaner.cleanText(it.text()) },
                characterLinks.map { HtmlUrlCleaner.cleanText(it.text()) },
            )
        } else null
        val episodes = fields?.episodes ?: episodeRows.distinctBy { it.id }.map {
            if (it.title.isBlank()) it.copy(title = "章节 ${it.id}") else it
        }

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

        val detailTags = fields?.tags ?: parseJmTagAnchors(descriptor, tagLinks)
        val detailAuthors = fields?.authors ?: authorLinks.mapNotNull { parseJmAuthorAnchor(descriptor, it) }.distinctBy { it.id }
        val detailCharacters = fields?.characters ?: parseJmTagAnchors(
            descriptor, characterLinks, namespace = "character", mainTag = "0",
        )
        val likes = doc.selectFirst("#albim_likes_$expectedId, span[id^=albim_likes_]")
            ?.text()?.let(::parseJmCompactCount)
        val views = doc.selectFirst("span[itemprop=interactionCount]")
            ?.text()?.let(::parseJmCompactCount)
        val dateLabel = HtmlUrlCleaner.cleanText(
            doc.selectFirst("span[itemprop=dateModified]")?.text().orEmpty()
                .ifBlank { doc.selectFirst("span[itemprop=datePublished]")?.text().orEmpty() },
        ).ifBlank { null }

        val recommendations = parseCards(
            doc,
            "#related-block .list-col, .related-albums .list-col, .owl-carousel .list-col, #related_list .list-col",
        )
        return assembleAlbum(
            expectedIdentity, title, coverUrl, likes, views, dateLabel, readingId, description,
            AlbumFields(episodes, detailTags, detailAuthors, detailCharacters), recommendations, parseJmComments(doc),
        )
    }

    private fun validateAlbum(base: ComicUrl, identity: JmcomicSitePlugin.ResourceIdentity, title: String) {
        if (title.isBlank()) {
            throw SiteException.Network("禁漫天堂未返回可识别的漫画详情", siteId = SiteId.JMCOMIC)
        }
        if (parseIdentity(base) != identity) {
            throw SiteException.ParseError("禁漫天堂返回了其他漫画", siteId = SiteId.JMCOMIC)
        }
    }

    fun nativeAlbum(page: JmPublicPage, expectedId: String, strict: Boolean = false): JmcomicSitePlugin.ParsedAlbum? {
        val base = ComicUrl.requireParse(page.location, SiteId.JMCOMIC)
        val identity = JmcomicSitePlugin.ResourceIdentity("album", expectedId)
        fun chapter(href: String): String? =
            base.resolve(href)?.let(parseIdentity)?.takeIf { it.kind == "photo" }?.id

        return albumParser(expectedId).decode(page.body, page.parsedFrame) {
            val title = text()
            if (strict) validateAlbum(base, identity, title)
            val description = text()
            val likes = parseJmCompactCount(text())
            val views = parseJmCompactCount(text())
            val date = text().ifBlank { null }
            var cover = ""
            repeat(count(12)) {
                val urls = listOf(text(), text(), text())
                if (cover.isEmpty()) cover = jmCoverUrl(base, urls, validateMediaUrl)
            }
            val episodes = buildList<JmcomicSitePlugin.Episode> {
                val seen = hashSetOf<String>()
                repeat(count(8)) {
                    val id = chapter(text())
                    val label = text()
                    if (id != null && seen.add(id)) {
                        add(JmcomicSitePlugin.Episode(id, label.ifBlank { "章节 $id" }))
                    }
                }
            }
            val direct = List(count(4)) { text() }
            val menu = List(count(4)) { text() }
            val readingId = direct.firstNotNullOfOrNull(::chapter)
                ?: episodes.firstOrNull()?.id
                ?: menu.firstNotNullOfOrNull { chapter(it)?.takeIf { id -> id == expectedId } }
            val tags = List(count(4)) { jmTag(descriptor, text()) }
            val authors = List(count(4)) { jmAuthor(descriptor, text()) }.filterNotNull()
            val characters = List(count(4)) { jmTag(descriptor, text(), namespace = "character", mainTag = "0") }
            val comments = List(count(16)) { CommentItem(text(), text(), text(), text()) }
            val related = readCards(base)
            if (!strict && (title.isBlank() || parseIdentity(base) != identity)) return@decode null
            if (readingId == null) {
                if (!strict) return@decode null
                throw SiteException.ParseError("禁漫天堂未提供公开阅读入口", siteId = SiteId.JMCOMIC)
            }
            assembleAlbum(
                identity, title, cover, likes, views, date, readingId, description,
                AlbumFields(episodes, tags, authors, characters), related, comments,
            )
        }
    }

    private fun assembleAlbum(
        expectedIdentity: JmcomicSitePlugin.ResourceIdentity,
        title: String,
        coverUrl: String,
        likes: Long?,
        views: Long?,
        dateLabel: String?,
        readingId: String,
        description: String,
        fields: AlbumFields,
        recommendations: List<Card>,
        comments: List<CommentItem>,
    ): JmcomicSitePlugin.ParsedAlbum {
        val related = recommendations.filterNot { it.identity.id == expectedIdentity.id }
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

        return JmcomicSitePlugin.ParsedAlbum(
            item = buildJmMediaItem(
                identity = expectedIdentity,
                title = title,
                coverUrl = coverUrl,
                canonicalResourceUrl = canonicalResourceUrl,
                author = fields.authors.firstOrNull(),
                tags = fields.tags,
                likes = likes,
                views = views,
                dateLabel = dateLabel,
            ),
            readingId = readingId,
            episodes = fields.episodes,
            description = description,
            tags = fields.tags,
            authors = fields.authors,
            characters = fields.characters,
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

    fun nativeChapter(page: JmPublicPage, chapterId: String, strict: Boolean = false): JmcomicSitePlugin.ParsedChapter? =
        chapterParser.nativeChapter(page, chapterId, strict)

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
