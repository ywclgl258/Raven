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
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeLong
import com.raven.app.core.sitespi.safeString
import kotlinx.serialization.json.JsonArray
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

    fun parseCateHtml(html: String, host: String, page: Int): Pair<List<MediaItem>, Boolean> =
        RustParsers.request(392, {
            int(page)
            text(html)
        }) {
            val more = flag()
            val cards = buildList<MediaItem> {
                while (hasRemaining()) htmlCard(host, text(), text(), text())?.let(::add)
            }.distinctBy { it.id }
            cards to more
        } ?: org.jsoup.Jsoup.parse(html, "https://$host").let { doc ->
            val more = doc.select("a[href*=\"page=${page + 1}\"], li.next:not(.disabled)").isNotEmpty()
            parseCateHtmlCards(doc, host) to more
        }

    fun parseCateHtmlCards(doc: Document, host: String): List<MediaItem> =
        doc.select("a[href*=/comic/]").mapNotNull { anchor ->
            val img = anchor.selectFirst("img") ?: anchor.parent()?.selectFirst("img")
            val rawCover = img?.attr("data-src")?.takeIf { it.isNotBlank() }
                ?: img?.attr("data-original")?.takeIf { it.isNotBlank() }
                ?: img?.attr("src").orEmpty()
            val title = anchor.attr("title").ifBlank {
                anchor.selectFirst("h3, h4, p, .title, .name")?.text() ?: anchor.text()
            }
            htmlCard(host, anchor.attr("href"), title, rawCover)
        }.distinctBy { it.id }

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

    fun rustFeed(body: String, page: Int, heading: String, search: Boolean): FeedPage? =
        RustParsers.parseText(if (search) 352 else 351, body) {
            val reported = int()
            val items = readCards(search)
            val total = reported.takeIf { it >= 0 } ?: items.size
            val pageSize = if (search) Manwa2SitePlugin.SEARCH_PAGE_SIZE else Manwa2SitePlugin.PAGE_SIZE
            val more = page * pageSize < total && items.isNotEmpty()
            FeedPage(items = items, hasMore = more, nextPage = if (more) page + 1 else null, totalCount = total, title = heading)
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

    fun rustComicMeta(body: String, comicId: String): ComicMeta? = RustParsers.parseText(385, body) {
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
        ComicMeta(title, cover, authors, tags, statusCategory(status), status, date, description, views, likes, related)
    }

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

    fun parseChapters(data: JsonElement): List<ChapterEntry> {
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
        }?.let { return it }
        val arr = when (data) {
            is JsonArray -> data
            is JsonObject -> data.safeArray("list") ?: data.safeArray("chapters") ?: JsonArray(emptyList())
            else -> JsonArray(emptyList())
        }
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.safeInt("id")?.toString() ?: obj.safeString("id").takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val title = obj.safeString("title").ifBlank { obj.safeString("name") }.ifBlank { "章节 $id" }
            val sortId = obj.safeString("sortId").toDoubleOrNull() ?: Double.MAX_VALUE
            val date = obj.safeString("createTime")
                .ifBlank { obj.safeString("updateTime") }
                .ifBlank { obj.safeString("updatedAt") }
                .ifBlank { null }
            ChapterEntry(id = id, title = HtmlUrlCleaner.cleanText(title), sortId = sortId, dateLabel = date)
        }.sortedBy { it.sortId }.distinctBy { it.id }
    }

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
