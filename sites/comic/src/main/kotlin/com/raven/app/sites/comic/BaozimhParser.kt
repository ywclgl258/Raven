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
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safePrimitiveContent
import com.raven.app.core.sitespi.safeString
import java.util.Optional
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.jsoup.nodes.Document

/**
 * Pure HTML & JSON parsers for [BaozimhSitePlugin] (AMP listings, cards, comic detail,
 * related recommendations, chapter lists, and chapter sub-page images).
 */
internal class BaozimhParser(
    private val descriptor: SiteDescriptor,
    @Suppress("UNUSED_PARAMETER") json: Json,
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

    fun parseCardElements(html: String, host: String, frame: ByteArray? = null): List<MediaItem> =
        nativeCards(html, host, frame) ?: throw SiteException.ParseError("未能识别漫画列表", SiteId.BAOZIMH)

    fun nativeCards(html: String, host: String, frame: ByteArray? = null): List<MediaItem>? =
        SitePageParser(358).decode(html, frame) { readCards(host) }

    private fun RustParsers.Frame.readCards(host: String): List<MediaItem> = buildList {
        val seen = hashSetOf<String>()
        while (hasRemaining()) {
            val href = text()
            val title = HtmlUrlCleaner.cleanText(text())
            val cover = normalizeCoverUrl(text())
            val tags = buildList {
                repeat(int()) {
                    val label = HtmlUrlCleaner.cleanText(text())
                    if (label.isNotBlank()) add(BaozimhFilters.tag(label, descriptor.baseUrl))
                }
            }
            val id = href.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?.let(extractComicId) ?: extractComicId("https://$host$href") ?: continue
            if (seen.add(id)) add(MediaItem(
                siteId = SiteId.BAOZIMH, id = id, url = "${descriptor.baseUrl}/comic/$id",
                kind = MediaKind.SERIAL_COMIC, title = title, coverUrl = cover, tags = tags,
            ))
        }
    }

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

    fun rustAmpFeed(body: String, page: Int, title: String): FeedPage? =
        RustParsers.parseText(357, body, read = ampFeedReader(page, title))

    fun decodeAmpFeedFrame(frame: ByteArray, page: Int, title: String): FeedPage? =
        RustParsers.decodeFrame(357, frame, read = ampFeedReader(page, title))

    private fun ampFeedReader(page: Int, title: String): RustParsers.Frame.() -> FeedPage = {
        val next = int()
        val items = buildList {
            while (hasRemaining()) {
                val id = text()
                val name = text()
                val cover = ampCover(text())
                val author = text().takeIf { it.isNotBlank() }?.let { AuthorRef(it, HtmlUrlCleaner.cleanText(it)) }
                val date = text().ifEmpty { null }
                val region = text()
                val tags = buildList {
                    repeat(int()) {
                        val label = text()
                        if (label.isNotEmpty()) add(BaozimhFilters.tag(HtmlUrlCleaner.cleanText(label), descriptor.baseUrl))
                    }
                }
                add(MediaItem(
                    siteId = SiteId.BAOZIMH, id = id, url = "${descriptor.baseUrl}/comic/$id",
                    kind = MediaKind.SERIAL_COMIC, title = HtmlUrlCleaner.cleanText(name), coverUrl = cover,
                    dateLabel = date, author = author, tags = tags,
                    extra = if (region.isEmpty()) emptyMap() else mapOf("filter.地区" to region),
                ))
            }
        }
        val more = items.isNotEmpty() && (next == 1 || (next == -1 && items.size >= BaozimhSitePlugin.PAGE_SIZE))
        FeedPage(items = items, nextPage = if (more) page + 1 else null, hasMore = more, title = title)
    }

    private fun ampCover(topicImg: String): String = when {
        topicImg.isBlank() -> ""
        topicImg.startsWith("http", ignoreCase = true) -> normalizeCoverUrl(topicImg)
        else -> "$COVER_STATIC_BASE/${topicImg.trimStart('/')}"
    }

    fun parseAmpComic(obj: JsonObject): MediaItem? {
        val comicId = obj.safeString("comic_id").takeIf { it.isNotBlank() } ?: return null
        val name = obj.safeString("name").takeIf { it.isNotBlank() } ?: return null
        val topicImg = obj.safeString("topic_img")
        val coverUrl = ampCover(topicImg)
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

    fun nativeDetail(html: String, comicId: String, host: String, frame: ByteArray? = null): ParsedComicDetail? =
        SitePageParser(359).decode(html, frame) {
            if (!flag()) return@decode Optional.empty<ParsedComicDetail>()
            val heading = HtmlUrlCleaner.cleanText(text())
            val fallback = HtmlUrlCleaner.cleanText(text())
            val title = heading.ifBlank { fallback }.ifBlank { comicId }
            val cover = text()
            val names = text()
            val labels = List(count(Int.SIZE_BYTES)) { HtmlUrlCleaner.cleanText(text()) }
            val date = text().ifEmpty { null }
            val brief = HtmlUrlCleaner.cleanText(text())
            val chapters = buildList<ChapterEntry> {
                repeat(int()) {
                    val slot = text()
                    add(ChapterEntry(slot, HtmlUrlCleaner.cleanText(text()).ifEmpty { slot }))
                }
            }
            val related = readCards(host).filterNot { it.id == comicId }
            Optional.of(comicDetail(comicId, title, cover, names, labels, date, brief, chapters, related))
        }?.orElse(null)

    fun parseComicDetail(html: String, comicId: String, host: String, frame: ByteArray? = null): ParsedComicDetail =
        nativeDetail(html, comicId, host, frame)
            ?: throw SiteException.ParseError("未能识别章节目录，请刷新作品详情", siteId = SiteId.BAOZIMH)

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
        val names = doc.select("h2.comics-detail__author").text()
        val rawTags = doc.select("div.tag-list > span.tag").map { HtmlUrlCleaner.cleanText(it.text()) }
        val dateLabel = doc.select(".comics-detail__info em, .comics-detail__info span, .supporting-text em")
            .firstNotNullOfOrNull { el -> DATE_REGEX.find(el.text())?.groupValues?.get(1) }
        val brief = HtmlUrlCleaner.cleanText(doc.selectFirst("p.comics-detail__desc")?.text().orEmpty())
        val mainList = doc.select("#chapter-items .comics-chapters, #chapters_other_list .comics-chapters")
        val chapters = parseChapterList(mainList.ifEmpty { doc.select(".comics-chapters") }, host)
        val related = parseCardElements(doc, host).filterNot { it.id == comicId }
        return comicDetail(comicId, title, rawCover, names, rawTags, dateLabel, brief, chapters, related)
    }

    private fun comicDetail(
        comicId: String,
        title: String,
        rawCover: String,
        names: String,
        rawTags: List<String>,
        dateLabel: String?,
        brief: String,
        chapters: List<ChapterEntry>,
        related: List<MediaItem>,
    ): ParsedComicDetail {
        val authors = names
            .split(',', '、', '/')
            .map { HtmlUrlCleaner.cleanText(it) }
            .filter { it.isNotBlank() }
            .map { AuthorRef(id = it, name = it) }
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
        val description = buildString {
            if (!statusLabel.isNullOrBlank()) append(statusLabel)
            if (brief.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append(brief)
            }
        }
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

    private fun parseChapterList(elements: List<org.jsoup.nodes.Element>, host: String): List<ChapterEntry> {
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
        // Op 305 accepts ASCII slots only. Kotlin also orders decimal digits in other scripts.
        if (parsed.keys.any { slot -> slot.any { it.code > 127 } }) {
            return parsed.values.sortedWith(
                compareBy<ChapterEntry>(
                    { it.slot.substringBefore('_').toIntOrNull() ?: Int.MAX_VALUE },
                    { it.slot.substringAfter('_', "").toIntOrNull() ?: Int.MAX_VALUE },
                ),
            )
        }
        return checkNotNull(
            RustParsers.request(305, { strings(parsed.keys) }) {
                val chapters = parsed.values.toList()
                indices(chapters.size).also { require(it.size == chapters.size) }.map(chapters::get)
            }
        ) { "Rust op 305 unavailable" }
    }

    data class ChapterPage(val images: List<String>, val nextHref: String?)

    fun nativeChapterPage(html: String, frame: ByteArray? = null): ChapterPage? =
        SitePageParser(360).decode(html, frame) {
            val next = if (int() == 1) text() else null
            val images = buildList<String> {
                while (hasRemaining()) add(text().also { require(isValidChapterImageUrl(it)) })
            }
            ChapterPage(images, next)
        }

    @Suppress("UNUSED_PARAMETER")
    fun parseChapterPage(html: String, url: String, frame: ByteArray? = null): ChapterPage =
        nativeChapterPage(html, frame) ?: throw SiteException.ParseError("未能识别章节图片", SiteId.BAOZIMH)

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
