package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import java.util.Locale
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * E-Hentai/ExHentai gallery-listing parser split out of [EhHtmlParser].
 */
internal fun EhHtmlParser.ehParseFeed(
    body: String,
    baseUrl: String,
    page: Int,
    clientLanguage: ComicLanguage,
    heading: String,
): FeedPage {
    val doc = Jsoup.parse(body, baseUrl)
    checkAccess(body, doc)
    val target = ComicUrl.parseStrictHttps(baseUrl)
    val personal = target?.isEhWatched == true || target?.encodedPath == "/favorites.php"
    if (personal) validateAccountAccess(doc)
    val rows = (doc.select("table.itg tr") + doc.select(".itg .gl1t")).distinct()
    val records = publicListings(rows)
    if (records.isEmpty()) validateEmptyFeed(doc)
    val languages = clientLanguage.languageKeys()
    val native = if (personal || records.isEmpty()) null else nativeListings(records, languages, baseUrl)
    val filteredItems = native ?: kotlinListings(records, languages, baseUrl)

    val nextCursor = ehExtractNextCursor(doc, baseUrl, descriptor)
    if (personal && nextCursor != null) {
        val section = if (target.isEhWatched == true) "watched" else "favorites"
        if (ComicUrl.parseStrictHttps(nextCursor)?.matchesEhFeed(descriptor, section) != true) {
            throw SiteException.ParseError("原站列表翻页地址异常", siteId)
        }
    }

    return FeedPage(
        items = filteredItems,
        nextPage = if (nextCursor != null) page + 1 else null,
        nextCursor = nextCursor,
        hasMore = nextCursor != null,
        title = heading,
    )
}

internal class EhListing(
    val row: Element,
    val image: Element?,
    val gid: String,
    val canonical: String,
    val title: String,
    val category: String,
)

internal fun EhHtmlParser.publicListings(rows: List<Element>): List<EhListing> =
    rows.mapNotNull { row ->
        val anchor = row.selectFirst(".glname a[href*=/g/], a[href*=/g/]") ?: return@mapNotNull null
        val canonical = ehCanonicalGalleryUrl(anchor.absUrl("href"), descriptor) ?: return@mapNotNull null
        val gid = EhSharedEngine.GALLERY_PATH_REGEX.find(ComicUrl.requireParse(canonical, siteId).encodedPath)
            ?.groupValues?.get(1) ?: return@mapNotNull null
        val title = HtmlUrlCleaner.cleanText(
            row.selectFirst(".glink")?.text().orEmpty()
                .ifBlank { anchor.attr("title") }
                .ifBlank { anchor.text() },
        )
        if (title.isBlank()) return@mapNotNull null

        val imageEl = row.selectFirst(".glthumb img, .gl3t img, img")
        val category = HtmlUrlCleaner.cleanText(row.selectFirst(".cn, .cs")?.text().orEmpty())
        EhListing(row, imageEl, gid, canonical, title, category)
    }

// Only public, visible listing fields cross JNI. Keep URLs and site-specific
// tokens on the host, and exclude account lists from this path.
internal fun EhHtmlParser.nativeListings(
    records: List<EhListing>,
    languages: List<String>,
    baseUrl: String,
): List<MediaItem>? {
    if (!RustParsers.available || records.any { row ->
            val style = row.image?.attr("style").orEmpty()
            style.contains("url", ignoreCase = true) || style.contains("://")
        }
    ) return null
    return RustParsers.request(373, {
        strings(languages)
        int(records.size)
        records.forEach { entry ->
            text(entry.gid)
            text(entry.image?.attr("width").orEmpty())
            text(entry.image?.attr("height").orEmpty())
            text(entry.image?.attr("style").orEmpty())
            text(entry.row.text())
            text(entry.category)
            strings(entry.row.select("[title^=language:]").map { it.attr("title") })
            strings(entry.row.select(".gt[title], .gtl[title]").map { it.attr("title") })
        }
    }) {
        buildList<MediaItem> {
            while (hasRemaining()) {
                val record = records[int().also { require(it in records.indices) }]
                val width = int()
                val height = int()
                val pages = int().takeIf { it >= 0 }
                val language = text().ifEmpty { null }
                val tags = buildList<TagRef> {
                    repeat(int().also { require(it >= 0) }) {
                        val ns = text()
                        val label = text()
                        val slug = if (ns.isEmpty()) label else "$ns:$label"
                        add(TagRef(slug = slug, label = label, namespace = ns))
                    }
                    if (flag()) add(categoryTag(record.category))
                }
                add(listingItem(record, baseUrl, width, height, pages, language, tags))
            }
        }
    }
}

internal fun EhHtmlParser.kotlinListings(
    records: List<EhListing>,
    languages: List<String>,
    baseUrl: String,
): List<MediaItem> = records.distinctBy { it.gid }.mapNotNull { record ->
    val imageEl = record.image
    val row = record.row
    val categoryText = record.category
    val width = extractImageDimension(imageEl, "width")
    val height = extractImageDimension(imageEl, "height")
    val pageCount = PAGES_COUNT_REGEX.find(row.text())
        ?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
    val languageTags = row.select("[title^=language:]")
        .map { it.attr("title").substringAfter(':').trim().lowercase() }
        .filter { it.isNotEmpty() && it != "translated" }
    val listingTags = parseListingTags(row, categoryText)
    if (languages.isNotEmpty() && languageTags.none(languages::contains)) return@mapNotNull null
    listingItem(record, baseUrl, width, height, pageCount, languageTags.firstOrNull(), listingTags)
}

private fun EhHtmlParser.listingItem(
    record: EhListing, baseUrl: String, width: Int, height: Int, pages: Int?,
    language: String?, tags: List<TagRef>,
): MediaItem {
    val row = record.row
    val categoryText = record.category
    val thumb = record.image?.let { img ->
        ehNormalizeThumbUrl(img.attr("data-src").ifBlank { img.attr("src") }, baseUrl)
    }.orEmpty()
    val dateLabel = HtmlUrlCleaner.cleanText(
        row.selectFirst("div[id^=posted_]")?.text().orEmpty(),
    ).ifBlank { null }
    val uploaderAnchor = row.selectFirst("a[href*=/uploader/]")
    val uploaderName = HtmlUrlCleaner.cleanText(uploaderAnchor?.text().orEmpty())
    val author = if (uploaderName.isNotEmpty()) {
        val uploaderUrl = ComicUrl.requireParse(descriptor.baseUrl, siteId)
            .setQueryParameter("f_search", "uploader:\"$uploaderName\"")
            .toString()
        AuthorRef(id = uploaderName, name = uploaderName, role = "uploader", url = uploaderUrl)
    } else {
        null
    }
    val extra = buildMap {
        if (categoryText.isNotEmpty()) put("category", categoryText)
    }

    return MediaItem(
        siteId = siteId,
        id = record.gid,
        url = record.canonical,
        kind = MediaKind.COMIC,
        title = record.title,
        coverUrl = thumb,
        coverAspectRatio = if (width > 0 && height > 0) width.toFloat() / height.toFloat() else null,
        pageCount = pages,
        dateLabel = dateLabel,
        author = author,
        language = language,
        tags = tags,
        extra = extra,
    )
}

private fun categoryTag(category: String): TagRef {
    val label = EhSharedEngine.CATEGORIES[EhSharedEngine.resolveCategoryKey(category).orEmpty()] ?: category
    return TagRef(slug = category.lowercase(), label = label, namespace = "category")
}

internal fun EhHtmlParser.validateAccountAccess(doc: Document) {
    if (doc.selectFirst("#cf-challenge, #challenge-form, script[src*=/cdn-cgi/challenge-platform/]") != null ||
        doc.title().startsWith("Just a moment", ignoreCase = true) ||
        doc.body().select(":containsOwn(Checking your browser), :containsOwn(DDoS-Guard)")
            .any { it.closest(".itg") == null }
    ) {
        throw SiteException.Forbidden(true, "原站要求完成浏览器验证", siteId = siteId)
    }
    if (doc.selectFirst("form[action*=act=Login], input[type=password], a[href*=act=Login]") != null) {
        throw SiteException.AuthRequired("请重新登录后查看原站列表", siteId = siteId)
    }
}

private fun EhHtmlParser.validateEmptyFeed(doc: Document) {
    val visibleText = doc.body().text()
    val searchNotices = doc.select(".searchtext").map { it.text().trim() }
    val emptyNotice = isEhEmptyNotice(visibleText) ||
        searchNotices.any { it.isEmpty() || isEhEmptyNotice(it) }
    if (emptyNotice) return
    if (requiresAuthGate) {
        throw SiteException.AuthRequired("ExHentai 未返回画廊，请检查本站会话和账号权限", siteId = siteId)
    }
    throw SiteException.ParseError("原站未返回可识别的画廊列表，请稍后重试", siteId = siteId)
}

private val EH_EMPTY_NOTICE_MARKERS = listOf(
    "No hits found",
    "No unfiltered results",
    "You do not have any favorites",
    "No results found",
    "Nothing found",
    "Found 0 results",
)

private fun isEhEmptyNotice(text: String): Boolean =
    EH_EMPTY_NOTICE_MARKERS.any { text.contains(it, ignoreCase = true) }

private fun parseListingTags(row: Element, categoryText: String): List<TagRef> {
    val result = ArrayList<TagRef>()
    val seen = HashSet<String>()
    for (el in row.select(".gt[title], .gtl[title]")) {
        val raw = el.attr("title").trim()
        if (raw.isEmpty()) continue
        val colonIdx = raw.indexOf(':')
        val namespace = if (colonIdx > 0) raw.substring(0, colonIdx).trim().lowercase() else ""
        val label = if (colonIdx > 0) raw.substring(colonIdx + 1).trim() else raw
        if (label.isEmpty()) continue
        val slug = if (namespace.isNotEmpty()) "$namespace:$label" else label
        if (seen.add(slug.lowercase())) {
            result.add(TagRef(slug = slug, label = label, namespace = namespace))
        }
    }
    if (categoryText.isNotEmpty()) {
        val catSlug = categoryText.lowercase()
        if (seen.add("category:$catSlug")) {
            result.add(categoryTag(categoryText))
        }
    }
    return result
}

private fun extractImageDimension(element: Element?, attr: String): Int {
    if (element == null) return 0
    element.attr(attr).toIntOrNull()?.takeIf { it > 0 }?.let { return it }
    val style = element.attr("style")
    if (style.isNotBlank()) {
        val regex = when (attr.lowercase(Locale.ROOT)) {
            "width" -> EhSharedEngine.STYLE_WIDTH_REGEX
            "height" -> EhSharedEngine.STYLE_HEIGHT_REGEX
            else -> return 0
        }
        regex.find(style)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
    }
    return 0
}

private val PAGES_COUNT_REGEX = Regex("""([\d,]+)\s+pages?""", RegexOption.IGNORE_CASE)
