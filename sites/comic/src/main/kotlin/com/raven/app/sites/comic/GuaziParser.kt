package com.raven.app.sites.comic

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.safeBoolOrNull
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.jsoup.nodes.Document
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safePrimitiveContent

/**
 * DOM and JSON-LD parsing for the 瓜子漫画 plugin.
 */
internal class GuaziParser(
    private val descriptor: SiteDescriptor,
) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseComicCards(doc: Document): List<MediaItem> {
        val seen = LinkedHashMap<String, MediaItem>()
        doc.select("a[href*='comic.php?id=']").forEach { anchor ->
            val href = anchor.attr("href")
            val id = href.substringAfter("id=", "").substringBefore("&").takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
                ?: return@forEach
            val container = anchor.closest("li, .comic-card, .item, article, .book-item") ?: anchor
            val title = HtmlUrlCleaner.cleanText(
                container.selectFirst(".title, .comic-title, h3, h4")?.text()
                    ?.takeIf { it.isNotBlank() }
                    ?: anchor.attr("title").ifBlank { anchor.text() },
            )
            if (title.isBlank()) return@forEach
            val cover = container.selectFirst("img")?.guaziImageCandidates()?.firstOrNull().orEmpty()
            seen.putIfAbsent(
                id,
                MediaItem(
                    siteId = SiteId.GUAZIMANHUA,
                    id = id,
                    url = "${descriptor.baseUrl}/comic.php?id=$id",
                    kind = MediaKind.SERIAL_COMIC,
                    title = title,
                    coverUrl = cover,
                ),
            )
        }
        return seen.values.toList()
    }

    fun parseChapterEntries(doc: Document, strict: Boolean = false): List<ChapterEntry> {
        val structured = doc.select("script[type=application/ld+json]").flatMap { script ->
            val root = runCatching { json.parseToJsonElement(script.data()) }.getOrNull()
            root?.let(::collectChapterNodes).orEmpty()
        }.mapNotNull { node ->
            val id = chapterId(node.safeString("url")) ?: return@mapNotNull null
            ChapterEntry(id, node.safeString("name"), node.safeBoolOrNull("isAccessibleForFree") == false)
        }
        val visible = doc.select("a[href*='chapter.php?id=']").mapNotNull { anchor ->
            val id = chapterId(anchor.attr("href")) ?: return@mapNotNull null
            val name = HtmlUrlCleaner.cleanText(anchor.attr("title").ifBlank { anchor.text() })
            val locked = anchor.hasClass("locked") || anchor.attr("data-locked") in setOf("1", "true") ||
                name.contains("已锁定") || name.contains("已鎖定")
            ChapterEntry(id, name, locked)
        }
        // JSON-LD owns the directory. A stray visible chapter must never silently extend a follow baseline.
        val entries = structured.ifEmpty { visible }
        val byId = entries.distinctBy { it.id }
        val ids = byId.mapTo(hashSetOf()) { it.id }
        if (strict && visible.any { it.id !in ids }) {
            throw SiteException.TruncatedCatalog("瓜子漫画两个章节目录不一致，请重试", siteId = SiteId.GUAZIMANHUA)
        }
        val restricted = (structured + visible).filter { it.locked }.mapTo(hashSetOf()) { it.id }
        return byId.sortedBy { it.id.toLongOrNull() ?: Long.MAX_VALUE }.mapIndexed { index, chapter ->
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

        doc.select("a[href*='category.php?cid=']").forEach { anchor ->
            val label = HtmlUrlCleaner.cleanText(anchor.text())
            val cid = anchor.attr("href").substringAfter("cid=", "").substringBefore("&")
                .takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
            if (label.isNotBlank()) {
                val slug = cid?.let { "cid_$it" } ?: label
                tags.putIfAbsent(label, TagRef(slug = slug, label = label, url = anchor.absUrl("href")))
            }
        }
        doc.select(".comic-author a, .author a, a[href*='author']").forEach { anchor ->
            val name = HtmlUrlCleaner.cleanText(anchor.text())
            if (name.isNotBlank()) authors.putIfAbsent(name, AuthorRef(id = name, name = name, url = anchor.absUrl("href")))
        }
        val infoText = doc.select(".comic-info, .detail-info, .comic-meta, .meta").text()
        val statusLabel = when {
            infoText.contains("已完结") || infoText.contains("已完結") -> "已完结"
            infoText.contains("连载中") || infoText.contains("連載中") -> "连载中"
            else -> null
        }
        val domDesc = HtmlUrlCleaner.cleanText(
            doc.selectFirst(".comic-intro, .intro, .comic-desc, .summary, p.description")?.text().orEmpty()
                .ifBlank { doc.selectFirst("meta[name=description]")?.attr("content").orEmpty() },
        )
        val brief = jsonDesc.ifBlank { domDesc }
        val description = buildString {
            if (!statusLabel.isNullOrBlank()) append(statusLabel)
            if (brief.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append(brief)
            }
        }
        val categories = if (!statusLabel.isNullOrBlank()) {
            listOf(TagRef(slug = statusLabel, label = statusLabel, namespace = "status"))
        } else {
            emptyList()
        }
        return GuaziMeta(
            authors = authors.values.toList(),
            tags = tags.values.toList(),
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

    private fun collectChapterNodes(element: kotlinx.serialization.json.JsonElement): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        when (element) {
            is JsonArray -> element.forEach { out += collectChapterNodes(it) }
            is JsonObject -> {
                if (element.safeString("url").contains("chapter.php?id=")) {
                    out += element
                }
                // JSON-LD 允许任意嵌套（@graph / itemListElement / mainEntity 等），统一递归。
                element.values.forEach { out += collectChapterNodes(it) }
            }
            else -> Unit
        }
        return out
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
