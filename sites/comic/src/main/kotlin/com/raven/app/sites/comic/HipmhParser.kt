package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.safeLong
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.jsoup.nodes.Document

/**
 * Pure JSON and HTML parsers for [HipmhSitePlugin]. Obfuscated image-list decoding lives in
 * [HipmhImageCodec.kt].
 */
internal class HipmhParser(
    private val descriptor: SiteDescriptor,
    internal val json: Json,
) {

    data class ParsedWorkDetail(
        val title: String,
        val coverUrl: String,
        val authors: List<AuthorRef>,
        val tags: List<TagRef>,
        val categories: List<TagRef>,
        val statusLabel: String?,
        val description: String,
        val configMid: String?,
        val related: List<MediaItem>,
    )

    enum class Listing(val operation: Int) {
        CATALOG(354), SEARCH(355), KEYWORD(356),
    }

    /** Decode a complete page before committing it. Missing fields or a mismatched page
     * use the existing parser so the endpoint's precise errors stay intact. */
    fun rustListing(body: String, page: Int, title: String, source: Listing): FeedPage? =
        RustParsers.parseText(source.operation, body) {
            val reportedPage = int()
            val totalPages = int().takeIf { it >= 0 } ?: page.takeUnless { source == Listing.SEARCH }
            val total = int().takeIf { it >= 0 }
            val hasMore = int().takeIf { it >= 0 }?.let { it == 1 }
            val rawCount = int()
            val items = buildList {
                while (hasRemaining()) {
                    val mid = text()
                    val name = text()
                    val cover = text()
                    val date = text().ifEmpty { null }
                    val views = long().takeIf { it > 0 }
                    val likes = long().takeIf { it > 0 }
                    var author: AuthorRef? = null
                    repeat(int()) {
                        val candidate = HtmlUrlCleaner.cleanText(text())
                        if (author == null && candidate.isNotBlank()) author = AuthorRef(id = candidate, name = candidate)
                    }
                    val tags = buildList {
                        val seen = hashSetOf<String>()
                        repeat(int()) {
                            val slug = text()
                            val label = HtmlUrlCleaner.cleanText(text())
                            if (label.isNotEmpty() && seen.add(slug.lowercase())) add(TagRef(slug, label))
                        }
                    }
                    if (validHipSlug(mid)) add(MediaItem(
                        siteId = SiteId.HIPMH,
                        id = mid,
                        url = "${descriptor.baseUrl}/works/$mid",
                        kind = MediaKind.SERIAL_COMIC,
                        title = HtmlUrlCleaner.cleanText(name),
                        coverUrl = normalizeCoverUrl(cover),
                        dateLabel = date,
                        views = views,
                        likes = likes,
                        author = author,
                        tags = tags,
                    ))
                }
            }
            if (source == Listing.CATALOG) {
                if (reportedPage >= 0 && reportedPage != page) {
                    throw SiteException.ParseError("嬉皮漫畫返回的页码不符", SiteId.HIPMH)
                }
                if (rawCount == 0) return@parseText FeedPage(emptyList(), title = title)
                if (items.isEmpty()) throw SiteException.ParseError("嬉皮漫畫列表结构不可识别", SiteId.HIPMH)
            }
            val more = when {
                source == Listing.KEYWORD && items.isEmpty() -> false
                totalPages != null -> page < totalPages
                hasMore != null -> hasMore
                else -> items.size >= HipmhSitePlugin.SEARCH_PAGE_SIZE
            }
            FeedPage(
                items = items,
                nextPage = if (more) page + 1 else null,
                hasMore = more,
                totalCount = total,
                totalPages = totalPages,
                title = title,
            )
        }

    fun parseMangaSummary(obj: JsonObject) = summary(obj, obj.safeString("mid"))

    fun parseSearchMangaSummary(obj: JsonObject) = summary(obj, obj.safeString("id").ifBlank { obj.safeString("mid") })

    private fun summary(obj: JsonObject, mid: String): MediaItem? {
        if (!validHipSlug(mid)) return null
        val stats = obj.safeObject("stats")
        val title = obj.safeString("title").takeIf { it.isNotBlank() } ?: return null
        val coverPath = obj.safeString("vertical_image_url")
            .ifBlank { obj.safeString("cover_image_url") }
            .ifBlank { obj.safeString("cover_url") }
        return MediaItem(
            siteId = SiteId.HIPMH,
            id = mid,
            url = "${descriptor.baseUrl}/works/$mid",
            kind = MediaKind.SERIAL_COMIC,
            title = HtmlUrlCleaner.cleanText(title),
            coverUrl = normalizeCoverUrl(coverPath),
            views = (obj.safeLong("views") ?: stats?.safeLong("views"))?.takeIf { it > 0L },
            likes = stats?.safeLong("likes")?.takeIf { it > 0L },
            dateLabel = obj.safeString("updated_at").ifBlank { obj.safeString("last_update") }.ifBlank { null },
            author = parseListingAuthor(obj),
            tags = parseListingTags(obj),
        )
    }

    fun parseWorkDetail(html: String, canonical: String, mid: String): ParsedWorkDetail =
        RustParsers.parseText(371, html) {
            val title = text()
            val cover = normalizeCoverUrl(text())
            val status = text().ifBlank { null }
            val configMid = text().ifBlank { null }
            val anchor = org.jsoup.nodes.Element("a").apply { setBaseUri(canonical) }
            fun href(raw: String): String = ComicUrl.parseStrictHttps(anchor.attr("href", raw).absUrl("href"))
                ?.takeIf { descriptor.matchesHost(it.host) }?.toString().orEmpty()
            fun sizeField(): Int = int().also { require(it in 0..html.length) }
            val authors = buildList<AuthorRef> {
                repeat(sizeField()) {
                    val name = HtmlUrlCleaner.cleanText(text())
                    val url = href(text())
                    if (name.isNotBlank()) add(AuthorRef(id = name, name = name, url = url))
                }
            }.distinctBy { it.name }
            val tags = buildList<TagRef> {
                repeat(sizeField()) {
                    val label = HtmlUrlCleaner.cleanText(text()).removePrefix("#").trim()
                    val url = href(text())
                    if (label.isNotBlank()) add(TagRef(slug = label, label = label, url = url))
                }
            }.distinctBy { it.label }
            fun textList() = buildList<String> {
                repeat(sizeField()) { HtmlUrlCleaner.cleanText(text()).takeIf { it.isNotBlank() }?.let(::add) }
            }
            val aliases = textList()
            val info = textList().joinToString("\n\n")
            val related = readRelated(mid)
            workDetail(title, cover, authors, tags, aliases, status, info, configMid, related)
        } ?: parseWorkDetail(org.jsoup.Jsoup.parse(html, canonical), mid)

    fun parseWorkDetail(doc: Document, mid: String): ParsedWorkDetail {
        val title = doc.selectFirst("meta[property=og:title]")?.attr("content")
            ?.takeIf { it.isNotBlank() }
            ?: doc.selectFirst("h1")?.text()?.takeIf { it.isNotBlank() }
            ?: doc.title().substringBefore(" - ").ifBlank { "作品 $mid" }
        val rawCover = doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty().trim()
            .ifBlank { doc.selectFirst("[data-cover]")?.attr("data-cover").orEmpty().trim() }
        val cover = normalizeCoverUrl(rawCover)

        val authors = doc.select("a[href^=/author/]").mapNotNull { el ->
            val name = HtmlUrlCleaner.cleanText(el.text())
            if (name.isBlank()) return@mapNotNull null
            val safeUrl = ComicUrl.parseStrictHttps(el.absUrl("href"))
                ?.takeIf { descriptor.matchesHost(it.host) }
                ?.toString()
                .orEmpty()
            AuthorRef(id = name, name = name, url = safeUrl)
        }.distinctBy { it.name }
        val tags = doc.select("#d-tab-info a[href^=/tag/], #d-tab-info a[href^=/genre/]").mapNotNull { el ->
            val label = HtmlUrlCleaner.cleanText(el.text()).removePrefix("#").trim()
            if (label.isBlank()) return@mapNotNull null
            val safeUrl = ComicUrl.parseStrictHttps(el.absUrl("href"))
                ?.takeIf { descriptor.matchesHost(it.host) }
                ?.toString()
                .orEmpty()
            TagRef(slug = label, label = label, url = safeUrl)
        }.distinctBy { it.label }
        val altTitles = doc.select("[data-alt-title-list] > [title]").mapNotNull { el ->
            HtmlUrlCleaner.cleanText(el.attr("title")).takeIf { it.isNotBlank() }
        }
        val statusLabel = when {
            doc.select("a[href=/ongoing][title=連載中], a[href=/status/ongoing][title=連載中]").isNotEmpty() -> "連載中"
            doc.select("a[href=/completed][title=完結], a[href=/status/completed][title=完結]").isNotEmpty() -> "已完結"
            else -> null
        }
        val infoText = doc.select("#d-info-content p")
            .map { HtmlUrlCleaner.cleanText(it.text()) }
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
        val configMid = doc.selectFirst("#chapters-config[data-mid]")?.attr("data-mid")
            ?.trim()?.takeIf { it.isNotBlank() }
        val related = parseRelatedWorks(doc, mid)
        return workDetail(title, cover, authors, tags, altTitles, statusLabel, infoText, configMid, related)
    }

    private fun workDetail(
        title: String, cover: String, authors: List<AuthorRef>, tags: List<TagRef>, altTitles: List<String>,
        statusLabel: String?, infoText: String, configMid: String?, related: List<MediaItem>,
    ): ParsedWorkDetail {
        val categories = if (!statusLabel.isNullOrBlank()) {
            val state = if (statusLabel == "連載中") "ongoing" else "completed"
            listOf(TagRef(statusLabel, statusLabel, "status", "${descriptor.baseUrl}/status/$state"))
        } else {
            emptyList()
        }
        val description = buildString {
            if (!statusLabel.isNullOrBlank()) append(statusLabel)
            if (altTitles.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append("別名：").append(altTitles.joinToString(" / "))
            }
            if (infoText.isNotBlank()) {
                if (isNotEmpty()) append("\n\n")
                append(infoText)
            }
        }
        return ParsedWorkDetail(
            title = HtmlUrlCleaner.cleanText(title),
            coverUrl = cover,
            authors = authors,
            tags = tags,
            categories = categories,
            statusLabel = statusLabel,
            description = description,
            configMid = configMid,
            related = related,
        )
    }

    private fun RustParsers.Frame.readRelated(mid: String) = buildList<MediaItem> {
        while (hasRemaining()) relatedItem(mid, text(), text(), text())?.let(::add)
    }.distinctBy { it.id }

    sealed interface Archive {
        data class Api(val id: Int, val title: String) : Archive
        data class Author(val items: List<MediaItem>, val links: List<String>) : Archive
    }

    fun parseArchive(html: String, url: String, kind: String, page: Int): Archive {
        RustParsers.request<Archive>(391, {
            text(kind)
            text(html)
        }) {
            val id = int()
            if (id > 0) return@request Archive.Api(id, text())
            require(kind == "author" && id == 0)
            val anchor = org.jsoup.nodes.Element("a").apply { setBaseUri(url) }
            val links = buildList {
                repeat(int().also { require(it >= 0) }) {
                    add(anchor.attr("href", text()).absUrl("href"))
                }
            }
            Archive.Author(readRelated("").also { require(it.isNotEmpty()) }, links)
        }?.let { return it }
        val doc = org.jsoup.Jsoup.parse(html, url)
        val container = doc.selectFirst("#manga-list-container")
        if (kind == "author" && container == null) {
            val items = parseRelatedWorks(doc, "", authorPage = true)
            if (items.isEmpty() && (page != 1 || !looksLikeArchiveEmpty(doc))) {
                throw SiteException.ParseError("未找到作者作品列表", descriptor.id)
            }
            return Archive.Author(items, doc.select("a[href*='page=']").map { it.absUrl("href") })
        }
        val id = container?.attr("data-$kind-id")?.toIntOrNull()?.takeIf { it > 0 }
            ?: throw SiteException.ParseError("嬉皮漫畫页面缺少对应的分类编号", descriptor.id)
        return Archive.Api(id, container.attr("data-page-title"))
    }

    /** Author archives with no works render an empty list container / "暫無作品" copy. */
    fun looksLikeArchiveEmpty(doc: Document): Boolean {
        if (doc.select("#manga-list-container .manga-item, #manga-list-container a[href*=/works/]").isNotEmpty()) {
            return false
        }
        val text = doc.text()
        return text.contains("暫無", ignoreCase = true) ||
            text.contains("暂无", ignoreCase = true) ||
            text.contains("沒有", ignoreCase = true) ||
            text.contains("没有", ignoreCase = true) ||
            text.contains("no results", ignoreCase = true)
    }

    fun parseRelatedWorks(doc: Document, selfMid: String, authorPage: Boolean = false): List<MediaItem> {
        val selector = if (authorPage) "a.manga-card-link[href^=/works/]" else "a[href^=/works/]"
        return doc.select(selector).mapNotNull { anchor ->
            val href = anchor.attr("href").trim()
            val container = anchor.closest("a.manga-card-link, article, li, .comic-card, .manga-item, .work-card, div") ?: anchor
            val title = anchor.attr("title")
                .ifBlank { container.selectFirst("h3, h4, .title, .name")?.text().orEmpty() }
                .ifBlank { anchor.text() }
            val rawCover = container.selectFirst("img")?.let { img ->
                img.attr("data-src").ifBlank { img.attr("src") }
            }.orEmpty()
            relatedItem(selfMid, href, title, rawCover)
        }.distinctBy { it.id }
    }

    private fun relatedItem(selfMid: String, href: String, name: String, rawCover: String): MediaItem? {
        val slug = href.trim().removePrefix("/works/").substringBefore('?').substringBefore('#').trim('/')
        if (!validHipSlug(HtmlUrlCleaner.decodePathSegment(slug)) || slug == selfMid) return null
        val title = HtmlUrlCleaner.cleanText(name).ifBlank { return null }
        return MediaItem(
            siteId = SiteId.HIPMH,
            id = slug,
            url = "${descriptor.baseUrl}/works/$slug",
            kind = MediaKind.SERIAL_COMIC,
            title = title,
            coverUrl = normalizeCoverUrl(rawCover),
        )
    }

    fun normalizeCoverUrl(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.isBlank() -> ""
            trimmed.startsWith("http", ignoreCase = true) -> trimmed
            else -> "${HipmhSitePlugin.COVER_BASE}/${trimmed.trimStart('/')}"
        }
    }

    private fun parseListingAuthor(obj: JsonObject): AuthorRef? {
        val raw = obj["author"] ?: obj["authors"] ?: obj["author_names"] ?: return null
        val name = when (raw) {
            is JsonPrimitive -> HtmlUrlCleaner.cleanText(raw.contentOrNull.orEmpty())
            is JsonObject -> HtmlUrlCleaner.cleanText(raw.safeString("name"))
            is JsonArray -> raw.firstNotNullOfOrNull { el ->
                when (el) {
                    is JsonPrimitive -> HtmlUrlCleaner.cleanText(el.contentOrNull.orEmpty()).takeIf { it.isNotBlank() }
                    is JsonObject -> HtmlUrlCleaner.cleanText(el.safeString("name")).takeIf { it.isNotBlank() }
                    else -> null
                }
            }.orEmpty()
        }
        return name.takeIf { it.isNotBlank() }?.let { AuthorRef(id = it, name = it) }
    }

    private fun parseListingTags(obj: JsonObject): List<TagRef> {
        val result = ArrayList<TagRef>()
        val seen = HashSet<String>()
        fun addTag(rawSlug: String, rawLabel: String) {
            val label = HtmlUrlCleaner.cleanText(rawLabel).trim()
            val slug = rawSlug.trim().ifEmpty { label }
            if (label.isEmpty() || slug.isEmpty()) return
            if (seen.add(slug.lowercase())) {
                result.add(TagRef(slug = slug, label = label))
            }
        }
        for (field in listOf("tags", "genres", "categories", "category", "themes")) {
            val el = obj[field] ?: continue
            when (el) {
                is JsonArray -> {
                    for (entry in el) {
                        when (entry) {
                            is JsonPrimitive -> {
                                val text = entry.contentOrNull.orEmpty().trim()
                                if (text.isNotEmpty()) addTag(text, text)
                            }
                            is JsonObject -> {
                                val name = entry.safeString("name")
                                    .ifBlank { entry.safeString("title") }
                                    .ifBlank { entry.safeString("label") }
                                val slug = entry.safeString("slug")
                                    .ifBlank { entry.safeString("path_word") }
                                    .ifBlank { name }
                                if (name.isNotEmpty()) addTag(slug, name)
                            }
                            else -> Unit
                        }
                    }
                }
                is JsonPrimitive -> {
                    el.contentOrNull.orEmpty()
                        .split(',', '，', '/', '|')
                        .map(String::trim)
                        .filter(String::isNotEmpty)
                        .forEach { addTag(it, it) }
                }
                else -> Unit
            }
        }
        return result
    }
}
