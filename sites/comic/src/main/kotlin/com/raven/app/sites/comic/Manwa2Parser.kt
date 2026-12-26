package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeLong
import com.raven.app.core.sitespi.safeString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.jsoup.nodes.Document

/**
 * Pure JSON and HTML parsers for [Manwa2SitePlugin] (category listings, search results,
 * HTML fallback cards, work metadata, chapters, and related comics).
 */
internal class Manwa2Parser(
    private val descriptor: SiteDescriptor,
    private val extractComicId: (String) -> String?,
    private val rewriteImageHost: (String, Int) -> String,
) {

    data class ChapterEntry(val id: String, val title: String, val sortId: Double, val dateLabel: String? = null)

    data class ComicMeta(
        val title: String,
        val coverUrl: String,
        val authors: List<AuthorRef>,
        val tags: List<TagRef>,
        val categories: List<TagRef>,
        val statusLabel: String?,
        val dateLabel: String?,
        val description: String,
        val views: Long?,
        val likes: Long?,
        val related: List<MediaItem>,
    )

    fun categoryParser(page: Int) = SitePageParser(392) { int(page) }

    fun parseCateHtml(html: String, host: String, page: Int, frame: ByteArray? = null): Pair<List<MediaItem>, Boolean> =
        checkNotNull(
            categoryParser(page).decode(html, frame) {
                val more = flag()
                val cards = buildList<MediaItem> {
                    while (hasRemaining()) htmlCard(host, text(), text(), text())?.let(::add)
                }.distinctBy { it.id }
                cards to more
            },
        ) { "Rust Manwa2 category HTML parser (op 392) unavailable" }

    fun parseCateHtmlCards(doc: Document, host: String): List<MediaItem> =
        parseCateHtml(doc.outerHtml(), host, page = 1).first

    private fun htmlCard(host: String, rawHref: String, name: String, cover: String): MediaItem? {
        val href = rawHref.trim()
        val id = href.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            ?.let(extractComicId) ?: extractComicId("https://$host$href") ?: return null
        val title = HtmlUrlCleaner.cleanText(name).ifBlank { return null }
        return MediaItem(
            siteId = SiteId.MANWA2,
            id = id,
            url = "${descriptor.baseUrl}/comic/$id",
            kind = MediaKind.SERIAL_COMIC,
            title = title,
            coverUrl = rewriteImageHost(cover, 0),
        )
    }

    private fun publicationStatus(obj: JsonObject) =
        when (obj.safeInt("status")) {
            1 -> "连载中"
            2 -> "已完结"
            else -> HtmlUrlCleaner.cleanText(obj.safeString("status")).takeIf { it.isNotBlank() }
        }

    fun rustFeed(body: String, page: Int, heading: String, search: Boolean, frame: ByteArray? = null): FeedPage? {
        val operation = if (search) 352 else 351
        return SitePageParser(operation).decode(body.ifEmpty { " " }, frame) {
            if (!hasRemaining()) return@decode ComicResponse.rejected(operation)
            val reported = int()
            val items = readCards(search)
            val total = reported.takeIf { it >= 0 } ?: items.size
            val pageSize = if (search) Manwa2SitePlugin.SEARCH_PAGE_SIZE else Manwa2SitePlugin.PAGE_SIZE
            val more = page * pageSize < total && items.isNotEmpty()
            val result = FeedPage(
                items = items, hasMore = more, nextPage = if (more) page + 1 else null,
                totalCount = total, title = heading,
            )
            ComicResponse(result)
        }?.value
    }

    private fun RustParsers.Frame.readCards(search: Boolean): List<MediaItem> = buildList {
        while (hasRemaining()) {
            val numericId = text()
            val path = text()
            val title = text()
            val cover = text()
            val author = text()
            val tags = text()
            val status = HtmlUrlCleaner.cleanText(text()).takeIf { it.isNotBlank() }
            val date = if (search) null else text().ifEmpty { null }
            val views = if (search) null else long().takeIf { it > 0 }
            val likes = if (search) null else long().takeIf { it > 0 }
            val id = numericId.takeIf { it.toIntOrNull() != null }
                ?: extractComicId("https://${descriptor.defaultHost}$path")
                ?: continue
            add(MediaItem(
                siteId = SiteId.MANWA2,
                id = id,
                url = "${descriptor.baseUrl}/comic/$id",
                kind = MediaKind.SERIAL_COMIC,
                title = HtmlUrlCleaner.cleanText(title),
                coverUrl = rewriteImageHost(cover, 0),
                views = views,
                likes = likes,
                dateLabel = date,
                author = author.takeIf { it.isNotEmpty() }?.let { AuthorRef(id = it, name = HtmlUrlCleaner.cleanText(it)) },
                tags = parseTags(tags),
                extra = status?.let { mapOf("status" to it) }.orEmpty(),
            ))
        }
    }

    fun rustComicMeta(body: String, comicId: String, frame: ByteArray? = null): ComicMeta? =
        SitePageParser(385).decode(body.ifEmpty { " " }, frame) {
            if (!hasRemaining()) return@decode ComicResponse.rejected(385)
            val title = HtmlUrlCleaner.cleanText(text().ifBlank { "漫画 $comicId" })
            val cover = rewriteImageHost(text(), 0)
            val status = text().ifBlank { null }
            val date = text().ifBlank { null }
            val description = text()
            val views = long().takeIf { it > 0L }
            val likes = long().takeIf { it > 0L }
            val authors = buildList {
                repeat(int().also { require(it >= 0) }) {
                    val name = text()
                    add(AuthorRef(id = name, name = name))
                }
            }
            val tags = buildList {
                repeat(int().also { require(it >= 0) }) {
                    val label = text()
                    add(TagRef(slug = label, label = label))
                }
            }
            val related = readCards(search = false).filterNot { it.id == comicId }.distinctBy { it.id }
            val meta = ComicMeta(title, cover, authors, tags, statusCategory(status), status, date, description, views, likes, related)
            ComicResponse(meta)
        }?.value

    private fun statusCategory(status: String?): List<TagRef> =
        if (status.isNullOrBlank()) emptyList() else listOf(TagRef(slug = status, label = status, namespace = "status"))

    fun parseCateComic(obj: JsonObject): MediaItem? {
        val urlPath = obj.safeString("url").takeIf { it.isNotBlank() }
        val comicId = obj.safeInt("id")?.toString()
            ?: urlPath?.let { extractComicId("https://${descriptor.defaultHost}$it") }
            ?: return null
        val title = obj.safeString("title").takeIf { it.isNotBlank() } ?: return null
        val rawCover = obj.safeString("pic").ifBlank { obj.safeString("cover") }
        val author = obj.safeString("author").takeIf { it.isNotBlank() }?.let {
            AuthorRef(id = it, name = HtmlUrlCleaner.cleanText(it))
        }
        val tags = parseTags(obj.safeString("tags"))
        val dateLabel = obj.safeString("updateTime")
            .ifBlank { obj.safeString("updatedAt") }
            .ifBlank { obj.safeString("lastUpdateTime") }
            .ifBlank { null }
        return MediaItem(
            siteId = SiteId.MANWA2,
            id = comicId,
            url = "${descriptor.baseUrl}/comic/$comicId",
            kind = MediaKind.SERIAL_COMIC,
            title = HtmlUrlCleaner.cleanText(title),
            coverUrl = rewriteImageHost(rawCover, 0),
            views = obj.safeLong("tHits")?.takeIf { it > 0L },
            likes = obj.safeLong("collection")?.takeIf { it > 0L },
            dateLabel = dateLabel,
            author = author,
            tags = tags,
            extra = publicationStatus(obj)?.let { mapOf("status" to it) }.orEmpty(),
        )
    }

    fun parseSearchComic(obj: JsonObject): MediaItem? {
        val urlPath = obj.safeString("url")
        val id = obj.safeInt("id")?.toString()
            ?: extractComicId("https://${descriptor.defaultHost}$urlPath")
            ?: return null
        val title = obj.safeString("title").takeIf { it.isNotBlank() } ?: return null
        val rawCover = obj.safeString("cover").ifBlank { obj.safeString("pic") }
        val author = obj.safeString("author").takeIf { it.isNotBlank() }?.let {
            AuthorRef(id = it, name = HtmlUrlCleaner.cleanText(it))
        }
        val tags = parseTags(obj.safeString("tags"))
        return MediaItem(
            siteId = SiteId.MANWA2,
            id = id,
            url = "${descriptor.baseUrl}/comic/$id",
            kind = MediaKind.SERIAL_COMIC,
            title = HtmlUrlCleaner.cleanText(title),
            coverUrl = rewriteImageHost(rawCover, 0),
            author = author,
            tags = tags,
            extra = publicationStatus(obj)?.let { mapOf("status" to it) }.orEmpty(),
        )
    }

    fun parseChapters(data: JsonElement): List<ChapterEntry> =
        checkNotNull(
            RustParsers.request(303, {
                text(data.toString())
            }) {
                buildList {
                    while (hasRemaining()) {
                        val id = text()
                        val title = text()
                        val sortId = Double.fromBits(long())
                        val date = text().ifEmpty { null }
                        add(ChapterEntry(id = id, title = title, sortId = sortId, dateLabel = date))
                    }
                }
            },
        ) { "Rust Manwa2 chapters parser (op 303) unavailable" }

    fun parseComicMeta(obj: JsonObject, comicId: String): ComicMeta {
        val title = obj.safeString("title").ifBlank { "漫画 $comicId" }.let { HtmlUrlCleaner.cleanText(it) }
        val cover = rewriteImageHost(obj.safeString("cover").ifBlank { obj.safeString("pic") }, 0)
        val authors = obj.safeString("author").split(',', '、', '/')
            .map { HtmlUrlCleaner.cleanText(it) }
            .filter { it.isNotBlank() }
            .map { AuthorRef(id = it, name = it) }
        val tags = parseTags(obj.safeString("tags"))
        val statusLabel = publicationStatus(obj)
        val categories = statusCategory(statusLabel)
        val views = obj.safeLong("tHits")?.takeIf { it > 0 }
        val likes = obj.safeLong("collection")?.takeIf { it > 0 }
        val dateLabel = obj.safeString("updateTime")
            .ifBlank { obj.safeString("updatedAt") }
            .ifBlank { obj.safeString("lastUpdateTime") }
            .ifBlank { null }
        val alias = HtmlUrlCleaner.cleanText(obj.safeString("alias"))
        val intro = HtmlUrlCleaner.cleanText(obj.safeString("intro").ifBlank { obj.safeString("description") })
        val description = buildString {
            val stats = listOfNotNull(
                statusLabel,
                views?.let { "阅读 $it" },
                likes?.let { "收藏 $it" },
            ).joinToString(" · ")
            if (stats.isNotEmpty()) append(stats)
            if (alias.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append("别名：").append(alias)
            }
            if (intro.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append(intro)
            }
        }
        val relatedArray = obj.safeArray("recommends")
            ?: obj.safeArray("related")
            ?: obj.safeArray("guessYouLike")
        val related = relatedArray.orEmpty().mapNotNull { el ->
            (el as? JsonObject)?.let(::parseCateComic)
        }.filterNot { it.id == comicId }.distinctBy { it.id }

        return ComicMeta(
            title = title,
            coverUrl = cover,
            authors = authors,
            tags = tags,
            categories = categories,
            statusLabel = statusLabel,
            dateLabel = dateLabel,
            description = description,
            views = views,
            likes = likes,
            related = related,
        )
    }

    private fun parseTags(raw: String): List<TagRef> =
        raw.split(',', '，', ' ')
            .map { HtmlUrlCleaner.cleanText(it) }
            .filter { it.isNotBlank() }
            .distinct()
            .map { TagRef(slug = it, label = it) }
}
