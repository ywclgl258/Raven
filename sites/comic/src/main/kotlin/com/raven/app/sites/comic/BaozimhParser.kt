package com.raven.app.sites.comic

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.jsoup.nodes.Document
import com.raven.app.core.sitespi.safeString
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safePrimitiveContent

/**
 * Pure HTML & JSON parsers for [BaozimhSitePlugin] (AMP listings, cards, comic detail,
 * related recommendations, chapter lists, and chapter sub-page images).
 */
internal class BaozimhParser(
    private val descriptor: SiteDescriptor,
    private val json: Json,
    private val extractComicId: (String) -> String?,
    private val parseChapterIdentity: (String) -> Pair<String, String>?,
) {

    data class ChapterEntry(val slot: String, val name: String)

    data class ParsedComicDetail(
        val comicId: String,
        val title: String,
        val coverUrl: String,
        val authors: List<AuthorRef>,
        val tags: List<TagRef>,
        val categories: List<TagRef>,
        val statusLabel: String?,
        val dateLabel: String?,
        val description: String,
        val chapters: List<ChapterEntry>,
        val related: List<MediaItem>,
    )

    fun parseCardElements(doc: Document, host: String): List<MediaItem> =
        doc.select("div.comics-card").mapNotNull { card ->
            val title = card.selectFirst(".comics-card__title")?.text()
                ?.takeUnless { it.isBlank() || it.contains("{{") }
                ?.let { HtmlUrlCleaner.cleanText(it) }
                ?: return@mapNotNull null
            val poster = card.selectFirst("a.comics-card__poster, .comics-card__poster") ?: return@mapNotNull null
            val href = poster.attr("href").takeIf { it.isNotBlank() }
                ?: COMIC_ONCLICK_REGEX.find(poster.attr("onclick"))?.let { "/comic/${it.groupValues[1]}" }
                ?: return@mapNotNull null
            val comicId = (href.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?.let { extractComicId(it) }
                ?: extractComicId("https://$host$href")) ?: return@mapNotNull null
            val rawCover = card.selectFirst("amp-img, img")?.let { img ->
                listOf("data-src", "src").firstNotNullOfOrNull { attr ->
                    img.attr(attr).takeIf { it.isNotBlank() }
                }
            }.orEmpty()
            val tags = card.select("small.tags, .tags span").mapNotNull { el ->
                val t = HtmlUrlCleaner.cleanText(el.text())
                if (t.isBlank()) null else BaozimhFilters.tag(t, descriptor.baseUrl)
            }
            MediaItem(
                siteId = SiteId.BAOZIMH,
                id = comicId,
                url = "${descriptor.baseUrl}/comic/$comicId",
                kind = MediaKind.SERIAL_COMIC,
                title = title,
                coverUrl = normalizeCoverUrl(rawCover),
                tags = tags,
            )
        }.distinctBy { it.id }

    fun parseAmpComic(obj: JsonObject): MediaItem? {
        val comicId = obj.safeString("comic_id").takeIf { it.isNotBlank() } ?: return null
        val name = obj.safeString("name").takeIf { it.isNotBlank() } ?: return null
        val topicImg = obj.safeString("topic_img")
        val coverUrl = when {
            topicImg.isBlank() -> ""
            topicImg.startsWith("http", ignoreCase = true) -> normalizeCoverUrl(topicImg)
            else -> "$COVER_STATIC_BASE/${topicImg.trimStart('/')}"
        }
        val author = obj.safeString("author").takeIf { it.isNotBlank() }?.let {
            AuthorRef(id = it, name = HtmlUrlCleaner.cleanText(it))
        }
        val tags = obj.safeArray("type_names").orEmpty().mapNotNull { el ->
            val t = el.safePrimitiveContent()?.trim()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            BaozimhFilters.tag(HtmlUrlCleaner.cleanText(t), descriptor.baseUrl)
        }
        val dateLabel = obj.safeString("update_time").ifBlank { obj.safeString("updated_at") }.ifBlank { null }
        return MediaItem(
            siteId = SiteId.BAOZIMH,
            id = comicId,
            url = "${descriptor.baseUrl}/comic/$comicId",
            kind = MediaKind.SERIAL_COMIC,
            title = HtmlUrlCleaner.cleanText(name),
            coverUrl = coverUrl,
            dateLabel = dateLabel,
            extra = obj.safeString("region_name").takeIf(String::isNotBlank)
                ?.let { mapOf("filter.地区" to it) }.orEmpty(),
            author = author,
            tags = tags,
        )
    }

    fun parseComicDetail(doc: Document, comicId: String, host: String): ParsedComicDetail {
        val title = doc.selectFirst("h1.comics-detail__title")?.text()
            ?.let { HtmlUrlCleaner.cleanText(it) }
            ?.takeIf { it.isNotBlank() }
            ?: doc.selectFirst("meta[property=og:title]")?.attr("content")
                ?.let { HtmlUrlCleaner.cleanText(it) }
                ?.takeIf { it.isNotBlank() }
            ?: comicId
        val rawCover = doc.selectFirst("div.pure-g div > amp-img[src], .comics-detail__info amp-img[src], .comics-detail__info img[src]")
            ?.attr("src")
            ?: doc.selectFirst("meta[property=og:image]")?.attr("content")
            .orEmpty()
        val authors = doc.select("h2.comics-detail__author").text()
            .split(',', '、', '/')
            .map { HtmlUrlCleaner.cleanText(it) }
            .filter { it.isNotBlank() }
            .map { AuthorRef(id = it, name = it) }
        val rawTags = doc.select("div.tag-list > span.tag").map { HtmlUrlCleaner.cleanText(it.text()) }
        val statusLabel = rawTags.firstOrNull {
            it == "连载中" || it == "連載中" || it == "已完结" || it == "已完結"
        }
        val tags = rawTags.filterNot { it == statusLabel }
            .filter { it.isNotBlank() }
            .map { BaozimhFilters.tag(it, descriptor.baseUrl) }
        val categories = if (!statusLabel.isNullOrBlank()) {
            listOf(BaozimhFilters.tag(statusLabel, descriptor.baseUrl, "status"))
        } else {
            emptyList()
        }
        val dateLabel = doc.select(".comics-detail__info em, .comics-detail__info span, .supporting-text em")
            .firstNotNullOfOrNull { el -> DATE_REGEX.find(el.text())?.groupValues?.get(1) }
        val brief = HtmlUrlCleaner.cleanText(doc.selectFirst("p.comics-detail__desc")?.text().orEmpty())
        val description = buildString {
            if (!statusLabel.isNullOrBlank()) append(statusLabel)
            if (brief.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append(brief)
            }
        }
        val chapters = parseChapterList(doc, host)
        val related = parseCardElements(doc, host).filterNot { it.id == comicId }
        return ParsedComicDetail(
            comicId = comicId,
            title = title,
            coverUrl = normalizeCoverUrl(rawCover),
            authors = authors,
            tags = tags,
            categories = categories,
            statusLabel = statusLabel,
            dateLabel = dateLabel,
            description = description,
            chapters = chapters,
            related = related,
        )
    }

    fun parseChapterList(doc: Document, host: String): List<ChapterEntry> {
        val mainList = doc.select("#chapter-items .comics-chapters, #chapters_other_list .comics-chapters")
        val elements = if (mainList.isNotEmpty()) {
            mainList
        } else {
            doc.select(".comics-chapters")
        }
        val base = ComicUrl.parse("https://$host")
        val parsed = LinkedHashMap<String, ChapterEntry>()
        elements.forEach { el ->
            val anchor = el.selectFirst("a[href]")
            val href = anchor?.attr("href")?.takeIf { it.isNotBlank() }
            val slot = when {
                href != null -> {
                    val abs = if (href.startsWith("/")) {
                        "https://$host$href"
                    } else {
                        base?.resolve(href)?.toString() ?: href
                    }
                    parseChapterIdentity(abs)?.second
                }
                else -> {
                    val onclick = el.selectFirst("[onclick]")?.attr("onclick").orEmpty()
                    CHAPTER_ONCLICK_REGEX.find(onclick)?.let { match ->
                        "${match.groupValues[2]}_${match.groupValues[3]}"
                    }
                }
            } ?: return@forEach
            val name = HtmlUrlCleaner.cleanText(anchor?.text() ?: el.text()).ifBlank { slot }
            parsed.putIfAbsent(slot, ChapterEntry(slot = slot, name = name))
        }
        return parsed.values.sortedWith(
            compareBy<ChapterEntry>(
                { it.slot.substringBefore('_').toIntOrNull() ?: Int.MAX_VALUE },
                { it.slot.substringAfter('_', "").toIntOrNull() ?: Int.MAX_VALUE },
            ),
        )
    }

    fun extractImagesFromChapterDoc(doc: Document): List<String> {
        val urls = LinkedHashSet<String>()
        doc.select("amp-state[id^=chapter][id$=Src] > script[type=application/json]").forEach { script ->
            val rawJson = script.data().trim()
            if (rawJson.isNotBlank()) {
                val obj = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull()
                val u = obj?.safeString("url")?.let(::upgradeHttps)?.takeIf(::isValidChapterImageUrl)
                if (u != null) urls.add(u)
            }
        }
        doc.select("div.chapter-img img.comic-contain__item, .comic-contain img, amp-img.comic-contain__item")
            .forEach { el ->
                val raw = upgradeHttps(el.attr("data-src").ifBlank { el.attr("src") }.trim())
                if (isValidChapterImageUrl(raw)) {
                    urls.add(raw)
                }
            }
        return urls.toList()
    }

    fun normalizeCoverUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        val nested = NESTED_COVER_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
        if (!nested.isNullOrBlank()) return upgradeHttps(nested)
        return if (trimmed.startsWith("/")) "$COVER_STATIC_BASE/${trimmed.trimStart('/')}" else upgradeHttps(trimmed)
    }

    private fun upgradeHttps(url: String): String =
        if (url.startsWith("http://", ignoreCase = true)) "https://${url.substring(7)}" else url

    private fun isValidChapterImageUrl(raw: String): Boolean {
        if (raw.isBlank() || !raw.startsWith("http", ignoreCase = true)) return false
        if (raw.endsWith("/cover/404.jpg", ignoreCase = true)) return false
        return true
    }

    private companion object {
        private const val COVER_STATIC_BASE: String = "https://static-tw.baozimh.com/cover"
        private val COMIC_ONCLICK_REGEX = Regex("""\['comic',\s*'([^']+)'""")
        private val CHAPTER_ONCLICK_REGEX = Regex("""send_app_msg\('call_page',\s*\['chapter',\s*'([^']+)',\s*(\d+),\s*(\d+)\]\)""")
        private val NESTED_COVER_REGEX = Regex("""/cover/(https?://[^?]+)""")
        private val DATE_REGEX = Regex("""(\d{4}[-/]\d{1,2}[-/]\d{1,2})""")
    }
}
