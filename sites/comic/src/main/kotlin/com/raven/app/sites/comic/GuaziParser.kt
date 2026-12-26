package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.safeBoolOrNull
import com.raven.app.core.sitespi.safePrimitiveContent
import com.raven.app.core.sitespi.safeString
import java.util.Optional
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.jsoup.nodes.Document

/**
 * DOM and JSON-LD parsing for the 瓜子漫画 plugin.
 */
internal class GuaziParser(
    private val descriptor: SiteDescriptor,
) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class Listing(val items: List<MediaItem>, val links: List<String>)

    fun listingParser(url: String, rank: Boolean) = SitePageParser(363, suffix = { text(url) }) {
        flag(rank)
        strings(guaziEmptyStateMarkers)
    }

    fun parseListing(html: String, url: String, rank: Boolean, frame: ByteArray? = null): Listing? =
        listingParser(url, rank).decode(html, frame) {
            if (!flag()) return@decode Optional.empty<Listing>()
            val hasRows = hasRemaining()
            Optional.ofNullable(readListing(url).takeIf { !hasRows || it.items.isNotEmpty() })
        }?.orElse(null)

    private fun RustParsers.Frame.readListing(url: String): Listing {
        // Use Jsoup's URL resolution for query-only and scheme-relative hrefs.
        val anchor = org.jsoup.nodes.Element("a").apply { setBaseUri(url) }
        val links = mutableListOf<String>()
        val rows = buildList<MediaItem> {
            while (hasRemaining()) {
                val isCard = flag()
                val href = anchor.attr("href", text()).absUrl("href")
                if (!isCard) {
                    links.add(href)
                    continue
                }
                val name = text()
                val images = sequenceOf(text(), text(), text()).guaziImageCandidates()
                val author = text()
                val status = text()
                val score = text()
                val topics = buildList<String> {
                    repeat(int().also { require(it >= 0) }) { add(text()) }
                }
                comicCard(href, name, images, author, topics, status, score)?.let(::add)
            }
        }
        return Listing(rows.distinctBy { it.id }, links)
    }

    data class Detail(
        val title: String,
        val rawCover: String,
        val metadata: GuaziMeta,
        val chapters: List<ChapterEntry>,
        val related: List<MediaItem>,
    )

    fun parseDetail(html: String, url: String, frame: ByteArray? = null): Detail =
        nativeDetail(html, url, frame)
            ?: throw SiteException.ParseError("瓜子漫画详情结构不可识别（$url）", siteId = descriptor.id)

    fun detailParser(url: String) = SitePageParser(387, suffix = { text(url) })

    fun nativeDetail(html: String, url: String, frame: ByteArray? = null): Detail? = detailParser(url).decode(html, frame) {
        val title = text()
        val cover = text()
        val status = text().ifEmpty { null }
        val date = text().ifEmpty { null }
        val brief = text()
        val anchor = org.jsoup.nodes.Element("a").apply { setBaseUri(url) }
        val authors = linkedMapOf<String, AuthorRef>()
        repeat(int().also { require(it >= 0) }) {
            val name = text()
            val href = text()
            val absolute = if (href.isBlank()) "" else anchor.attr("href", href).absUrl("href")
            authors.putIfAbsent(name, linkedAuthor(name, absolute))
        }
        val tags = linkedMapOf<String, TagRef>()
        repeat(int().also { require(it >= 0) }) {
            val label = text()
            val href = text()
            if (href.isEmpty()) {
                tags.putIfAbsent(label, TagRef(label, label))
            } else {
                linkedCategory(label, anchor.attr("href", href).absUrl("href"))?.let { tags[label] = it }
            }
        }
        val chapters = buildList<ChapterEntry> {
            repeat(int().also { require(it >= 0) }) {
                add(readChapter(size + 1))
            }
        }
        Detail(title, cover, metadata(authors, tags, status, date, brief), chapters, readListing(url).items)
    }

    fun parseComicCards(doc: Document, rank: Boolean = false): List<MediaItem> {
        val selector = if (rank) ".mobile-rank-card a.mobile-rank-cover" else "a[href*='comic.php?id=']"
        return doc.select(selector).mapNotNull { anchor ->
            val card = anchor.closest(".mobile-rank-card, .card, li, .comic-card, .item, article, .book-item") ?: anchor
            val image = card.selectFirst("img")
            val name = card.selectFirst(".title, .comic-title, h2, h3, h4")?.text().orEmpty()
                .ifBlank { anchor.attr("title") }.ifBlank { image?.attr("alt").orEmpty() }.ifBlank { anchor.text() }
            val meta = card.selectFirst(".meta")?.text().orEmpty().split('·').map(String::trim).filter(String::isNotEmpty)
            val labels = if (rank) {
                card.selectFirst(".mobile-rank-card p")?.text().orEmpty().split('/').map(String::trim)
                    .filter(String::isNotEmpty).distinct()
            } else {
                meta.drop(1).distinct()
            }
            comicCard(
                anchor.absUrl("href"), name, image?.guaziImageCandidates() ?: emptySequence(),
                meta.firstOrNull().orEmpty(), labels, card.selectFirst(".genre")?.text().orEmpty().trim(),
                card.selectFirst(".score")?.text().orEmpty(),
            )
        }.distinctBy { it.id }
    }

    private fun comicCard(
        href: String, name: String, images: Sequence<String>, author: String, topics: List<String>,
        status: String, score: String,
    ): MediaItem? {
        val url = ComicUrl.parseStrictHttps(href) ?: return null
        if (!descriptor.matchesHost(url.host) || url.encodedPath != "/comic.php") return null
        val id = url.queryParameter("id")?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
        val title = HtmlUrlCleaner.cleanText(name).ifBlank { return null }
        return MediaItem(
            siteId = descriptor.id, id = id, url = "${descriptor.baseUrl}/comic.php?id=$id",
            kind = MediaKind.SERIAL_COMIC, title = title,
            coverUrl = images.firstOrNull { candidate ->
                ComicUrl.parseStrictHttps(candidate)?.let { descriptor.matchesMediaHost(it.host) || descriptor.matchesHost(it.host) } == true
            }.orEmpty(),
            author = author.takeIf { it.isNotEmpty() }?.let { AuthorRef(it, it) },
            tags = topics.map(::topic),
            rating = score.toFloatOrNull()?.takeIf { it in 0f..10f }?.div(2f),
            extra = if (status.isBlank()) emptyMap() else mapOf("status" to status),
        )
    }

    private fun topic(label: String): TagRef {
        val category = descriptor.sections.firstOrNull { it.groupTitle == "题材" && it.title == label }
        val url = category?.let { "${descriptor.baseUrl}/category.php?cid=${it.id.removePrefix("cid_")}" }
        return TagRef(category?.id ?: label, label, url = url.orEmpty())
    }

    fun parseChapterEntries(html: String, canonical: String, strict: Boolean, frame: ByteArray? = null): List<ChapterEntry> =
        nativeChapterEntries(html, strict, frame)
            ?: throw SiteException.ParseError("瓜子漫画章节目录不可识别（$canonical）", siteId = descriptor.id)

    fun nativeChapterEntries(html: String, strict: Boolean, frame: ByteArray? = null): List<ChapterEntry>? =
        SitePageParser(364).decode(html, frame) {
            checkCatalog(strict, flag())
            buildList<ChapterEntry> {
                while (hasRemaining()) {
                    add(readChapter(size + 1))
                }
            }
        }

    private fun RustParsers.Frame.readChapter(position: Int): ChapterEntry {
        val id = text().also { require(it.isNotEmpty() && it.all(Char::isDigit)) }
        return ChapterEntry(id, text().ifBlank { "第 $position 话" }, flag())
    }

    private fun checkCatalog(strict: Boolean, truncated: Boolean) {
        if (strict && truncated) {
            throw SiteException.TruncatedCatalog("瓜子漫画两个章节目录不一致，请重试", siteId = SiteId.GUAZIMANHUA)
        }
    }

    fun parseChapterEntries(doc: Document, strict: Boolean = false): List<ChapterEntry> {
        val nodes = doc.select("script[type=application/ld+json]").flatMap { script ->
            val root = runCatching { json.parseToJsonElement(script.data()) }.getOrNull()
            root?.let(::collectChapterNodes).orEmpty()
        }
        val total = nodes.filter { it.safeString("@type") == "ItemList" }
            .mapNotNull { it.safeString("numberOfItems").toIntOrNull() }.maxOrNull()
        val structured = nodes.mapNotNull { node ->
            if (!node.safeString("url").contains("chapter.php?id=")) return@mapNotNull null
            val id = chapterId(node.safeString("url")) ?: return@mapNotNull null
            ChapterEntry(id, node.safeString("name"), node.safeBoolOrNull("isAccessibleForFree") == false)
        }
        fun entry(anchor: org.jsoup.nodes.Element): ChapterEntry? {
            val id = chapterId(anchor.attr("href")) ?: return null
            val name = HtmlUrlCleaner.cleanText(anchor.attr("title").ifBlank { anchor.text() })
            val locked = anchor.hasClass("locked") || anchor.attr("data-locked") in setOf("1", "true") ||
                name.contains("已锁定") || name.contains("已鎖定")
            return ChapterEntry(id, name, locked)
        }
        val visible = doc.select("a[href*='chapter.php?id=']").mapNotNull(::entry)
        val grid = doc.select("[data-chapter-list] > a[href], [data-mobile-chapter-list] > a[href]")
            .filter { it.attr("href").startsWith("/chapter.php?id=") }.mapNotNull(::entry).distinctBy { it.id }
        val gridIds = grid.mapTo(hashSetOf()) { it.id }
        val entries = when {
            structured.isEmpty() -> visible
            total == grid.size && structured.all { it.id in gridIds } -> structured + grid
            else -> structured
        }
        // Op 304 rejects non-ASCII digits. Keep distinct IDs even when their numeric values match.
        val byId = if (entries.any { entry -> entry.id.any { it.code > 127 } }) {
            entries.distinctBy { it.id }.sortedBy { it.id.toLongOrNull() ?: Long.MAX_VALUE }
        } else {
            checkNotNull(
                RustParsers.request(304, {
                    int(entries.size)
                    entries.forEach { text(it.id) }
                }) {
                    indices(entries.size).map(entries::get)
                }
            ) { "Rust op 304 unavailable" }
        }
        val ids = byId.mapTo(hashSetOf()) { it.id }
        checkCatalog(strict, (total != null && ids.size != total) || visible.any { it.id !in ids })
        val restricted = (structured + visible).filter { it.locked }.mapTo(hashSetOf()) { it.id }
        return byId.mapIndexed { index, chapter ->
            chapter.copy(title = chapter.title.ifBlank { "第 ${index + 1} 话" }, locked = chapter.id in restricted)
        }
    }

    private fun chapterId(href: String): String? = href.substringAfter("id=", "").substringBefore("&")
        .substringBefore('#').takeIf { it.isNotEmpty() && it.all(Char::isDigit) }

    fun parseComicMetadata(doc: Document): GuaziMeta {
        val authors = LinkedHashMap<String, AuthorRef>()
        val tags = LinkedHashMap<String, TagRef>()
        var jsonDesc = ""
        var dateLabel: String? = null

        doc.select("script[type=application/ld+json]").forEach { script ->
            val root = runCatching { json.parseToJsonElement(script.data()) }.getOrNull() ?: return@forEach
            collectCreativeWorkNodes(root).forEach { node ->
                if (jsonDesc.isBlank()) {
                    jsonDesc = HtmlUrlCleaner.cleanText(node.safeString("description"))
                }
                if (dateLabel == null) {
                    dateLabel = node.safeString("dateModified").ifBlank { node.safeString("datePublished") }
                        .takeIf { it.isNotBlank() }
                }
                mergeGuaziJsonLdAuthors(node["author"], authors)
                mergeGuaziJsonLdGenres(node["genre"], tags)
            }
        }

        doc.select("a[href*='category.php?cid='], a[href*='category.php?tid=']").forEach { anchor ->
            val label = HtmlUrlCleaner.cleanText(anchor.text()).ifBlank { return@forEach }
            linkedCategory(label, anchor.absUrl("href"))?.let { tags[label] = it }
        }
        doc.select(".mobile-comic-tags").map { it.text() }.firstOrNull { it.startsWith("作者：") }
            ?.removePrefix("作者：")?.trim()?.takeIf(String::isNotBlank)?.let { name ->
                authors.putIfAbsent(name, AuthorRef(name, name))
            }
        doc.select(".comic-author a, .author a, a[href*='author']").forEach { anchor ->
            val name = HtmlUrlCleaner.cleanText(anchor.text())
            if (name.isNotBlank()) {
                authors.putIfAbsent(name, linkedAuthor(name, anchor.absUrl("href")))
            }
        }
        val infoText = doc.select(".comic-info, .detail-info, .comic-meta, .cinema-info .meta, .mobile-comic-hero-info").text()
        val statusLabel = when {
            infoText.contains("已完结") || infoText.contains("已完結") -> "已完结"
            infoText.contains("连载中") || infoText.contains("連載中") -> "连载中"
            else -> null
        }
        val domDesc = HtmlUrlCleaner.cleanText(
            doc.selectFirst(".comic-intro, .intro, .comic-desc, .summary, p.description")?.text().orEmpty()
                .ifBlank { doc.selectFirst("meta[name=description]")?.attr("content").orEmpty() },
        )
        return metadata(authors, tags, statusLabel, dateLabel, jsonDesc.ifBlank { domDesc })
    }

    private fun linkedCategory(label: String, href: String): TagRef? {
        val url = ComicUrl.parseStrictHttps(href) ?: return null
        if (!descriptor.matchesHost(url.host) || url.encodedPath != "/category.php") return null
        val (key, value) = url.queryParams.singleOrNull() ?: return null
        if (key !in setOf("cid", "tid") || value.isEmpty() || !value.all(Char::isDigit)) return null
        return TagRef("${key}_$value", label, url = url.toString())
    }

    private fun linkedAuthor(name: String, href: String): AuthorRef {
        val safeUrl = ComicUrl.parseStrictHttps(href)
            ?.takeIf { descriptor.matchesHost(it.host) }
            ?.toString()
            .orEmpty()
        return AuthorRef(id = name, name = name, url = safeUrl)
    }

    private fun metadata(
        authors: Map<String, AuthorRef>,
        tags: Map<String, TagRef>,
        statusLabel: String?,
        dateLabel: String?,
        brief: String,
    ): GuaziMeta {
        val description = buildString {
            if (!statusLabel.isNullOrBlank()) append(statusLabel)
            if (brief.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append(brief)
            }
        }
        val categories = if (!statusLabel.isNullOrBlank()) {
            val value = if (statusLabel == "已完结") 1 else 2
            listOf(TagRef(statusLabel, statusLabel, "status", "${descriptor.baseUrl}/category.php?is_end=$value"))
        } else {
            emptyList()
        }
        return GuaziMeta(
            authors = authors.values.toList(),
            tags = tags.values.map { if (it.url.isBlank()) topic(it.label) else it },
            categories = categories,
            statusLabel = statusLabel,
            dateLabel = dateLabel,
            description = description,
        )
    }

    private fun collectCreativeWorkNodes(element: kotlinx.serialization.json.JsonElement): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        when (element) {
            is JsonArray -> element.forEach { out += collectCreativeWorkNodes(it) }
            is JsonObject -> {
                val type = element.safeString("@type")
                if (type.equals("ComicStory", ignoreCase = true) ||
                    type.equals("Book", ignoreCase = true) ||
                    type.equals("CreativeWork", ignoreCase = true) ||
                    type.equals("ComicSeries", ignoreCase = true)
                ) {
                    out += element
                }
                element.values.forEach { out += collectCreativeWorkNodes(it) }
            }
            else -> Unit
        }
        return out
    }

    private fun collectChapterNodes(element: kotlinx.serialization.json.JsonElement): List<JsonObject> =
        when (element) {
            is JsonArray -> element.flatMap(::collectChapterNodes)
            is JsonObject -> buildList {
                val children = element.values.flatMap(::collectChapterNodes)
                if (element.safeString("url").contains("chapter.php?id=") ||
                    (element.safeString("@type") == "ItemList" && children.isNotEmpty())
                ) add(element)
                addAll(children)
            }
            else -> emptyList()
        }

    data class ChapterEntry(val id: String, val title: String, val locked: Boolean)

    data class GuaziMeta(
        val authors: List<AuthorRef>,
        val tags: List<TagRef>,
        val categories: List<TagRef>,
        val statusLabel: String?,
        val dateLabel: String?,
        val description: String,
    )
}

private fun mergeGuaziJsonLdAuthors(
    authorEl: kotlinx.serialization.json.JsonElement?,
    authors: MutableMap<String, AuthorRef>,
) {
    when (authorEl) {
        is JsonObject -> {
            val name = HtmlUrlCleaner.cleanText(authorEl.safeString("name"))
            if (name.isNotBlank()) authors.putIfAbsent(name, AuthorRef(id = name, name = name))
        }
        is JsonArray -> authorEl.forEach { el ->
            val name = when (el) {
                is JsonObject -> HtmlUrlCleaner.cleanText(el.safeString("name"))
                else -> HtmlUrlCleaner.cleanText(el.safePrimitiveContent().orEmpty())
            }
            if (name.isNotBlank()) authors.putIfAbsent(name, AuthorRef(id = name, name = name))
        }
        else -> {
            val name = HtmlUrlCleaner.cleanText(authorEl.safePrimitiveContent().orEmpty())
            if (name.isNotBlank()) authors.putIfAbsent(name, AuthorRef(id = name, name = name))
        }
    }
}

private fun mergeGuaziJsonLdGenres(
    genreEl: kotlinx.serialization.json.JsonElement?,
    tags: MutableMap<String, TagRef>,
) {
    when (genreEl) {
        is JsonArray -> genreEl.forEach { el ->
            val g = HtmlUrlCleaner.cleanText(el.safePrimitiveContent().orEmpty())
            if (g.isNotBlank()) tags.putIfAbsent(g, TagRef(slug = g, label = g))
        }
        else -> {
            genreEl.safePrimitiveContent().orEmpty().split(',', '、', '/')
                .map { HtmlUrlCleaner.cleanText(it) }
                .filter { it.isNotBlank() }
                .forEach { g -> tags.putIfAbsent(g, TagRef(slug = g, label = g)) }
        }
    }
}
