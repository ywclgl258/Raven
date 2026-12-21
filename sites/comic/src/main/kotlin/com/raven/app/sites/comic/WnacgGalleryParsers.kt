package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import org.jsoup.Jsoup

internal class WnacgMetadata(
    val title: String,
    val uploader: String,
    val cover: String,
    val category: String,
    val date: String?,
    val description: String,
    val declaredCount: Int?,
    val useSlides: Boolean,
    val tags: List<Pair<String, String>>,
    val related: List<MediaItem>,
    val chapters: List<MediaItem>,
)

internal fun WnacgSitePlugin.nativeMetadata(body: String, canonical: String): WnacgMetadata? {
    val base = ComicUrl.requireParse(canonical, SiteId.WNACG)
    return RustParsers.parseText(369, body) {
        val title = HtmlUrlCleaner.cleanText(text())
        val uploader = HtmlUrlCleaner.cleanText(text())
        val cover = validateMediaUrl(base, text(), WnacgSitePlugin.COVER_HOSTS, WnacgSitePlugin.COVER_HOST_REGEX).orEmpty()
        val category = HtmlUrlCleaner.cleanText(text())
        val date = text().ifEmpty { null }
        val description = text()
        val declared = int().takeIf { it >= 0 }
        val anchor = org.jsoup.nodes.Element("a").apply { setBaseUri(canonical) }
        val links = buildList {
            repeat(int().also { require(it in 0..body.length) }) { add(text()) }
        }
        val useSlides = links.any { canonicalGalleryUrl(anchor.attr("href", it).absUrl("href")) == canonical }
        val chapters = buildList {
            repeat(count(3 * Int.SIZE_BYTES)) {
                chapterItem(canonical, text(), text(), text())?.let(::add)
            }
        }
        val tags = buildList {
            repeat(int().also { require(it in 0..body.length) }) { add(text() to text()) }
        }
        WnacgMetadata(title, uploader, cover, category, date, description, declared, useSlides, tags, readGalleryCards(this, base), chapters)
    }
}

internal fun WnacgSitePlugin.readMetadata(body: String, canonical: String): WnacgMetadata {
    nativeMetadata(body, canonical)?.let { return it }
    val base = ComicUrl.requireParse(canonical, SiteId.WNACG)
    val doc = Jsoup.parse(body, canonical)
    val title = HtmlUrlCleaner.cleanText(doc.selectFirst("h2")?.text().orEmpty())
    val infoLabels = doc.select(".uwconn label").map { HtmlUrlCleaner.cleanText(it.text()) }
    val declaredCount = infoLabels
        .firstOrNull { it.startsWith("頁數：") || it.startsWith("页数：") }
        ?.substringAfter('：')?.trim()
        ?.let { WnacgSitePlugin.DETAIL_COUNT_REGEX.find(it)?.value?.replace(",", "")?.toIntOrNull() }

    val categoryLabel = infoLabels
        .firstOrNull { it.startsWith("分類：") || it.startsWith("分类：") }
        ?.substringAfter('：')?.trim().orEmpty()
    val detailDate = infoLabels.firstNotNullOfOrNull { label ->
        WnacgSitePlugin.CARD_DATE_REGEX.find(label)?.groupValues?.get(1)
    } ?: doc.select(".uwconn p").firstNotNullOfOrNull { p ->
        WnacgSitePlugin.CARD_DATE_REGEX.find(p.text())?.groupValues?.get(1)
    }
    val description = doc.select(".uwconn p")
        .firstOrNull { text ->
            val t = text.text().trim()
            t.startsWith("簡介：") || t.startsWith("简介：")
        }
        ?.wholeText()?.trim()
        ?.removePrefix("簡介：")?.removePrefix("简介：")?.trim()
        .orEmpty()
    val uploader = HtmlUrlCleaner.cleanText(doc.selectFirst(".uwuinfo p")?.text().orEmpty())

    val tags = doc.select(".addtags a.tagshow[href]").map { it.text() to it.attr("href") }
    val slides = doc.select("a[href*=photos-slide-aid-]").any { canonicalGalleryUrl(it.absUrl("href")) == canonical }
    val chapters = doc.select(".sr_compact a.tagshow[data-chid][href]").mapNotNull { anchor ->
        val match = WN_CHAPTER.matchEntire(anchor.attr("href")) ?: return@mapNotNull null
        val aid = match.groupValues[1]
        if (anchor.attr("data-chid") != aid) return@mapNotNull null
        chapterItem(canonical, aid, match.groupValues[2], anchor.text().ifBlank { anchor.attr("title") })
    }.distinctBy { it.id }
    return WnacgMetadata(
        title, uploader, extractCoverUrl(base, doc.selectFirst(".uwthumb img")), categoryLabel, detailDate,
        description, declaredCount, slides, tags, parseGalleryCards(doc, base), chapters,
    )
}

internal val WN_CHAPTER =
    Regex("""^(?:https://(?:www\.)?wnacg\.com)?/photos-slide-aid-([1-9][0-9]*)-sid-([1-9][0-9]*)\.html$""")

private fun WnacgSitePlugin.chapterItem(canonical: String, aid: String, sid: String, name: String): MediaItem? {
    if (sid != extractGalleryId(canonical) || aid == sid || aid.toLongOrNull()?.let { it > 0 && it.toString() == aid } != true) {
        return null
    }
    val url = "${descriptor.baseUrl}/photos-slide-aid-$aid-sid-$sid.html"
    return MediaItem(
        siteId = id, id = "$sid:$aid", kind = MediaKind.SERIAL_COMIC, url = url,
        title = HtmlUrlCleaner.cleanText(name).ifBlank { aid },
        extra = mapOf(
            "comicId" to sid, "chapterId" to aid, "chapterMediaId" to "$sid:$aid",
            "chapterUrl" to url, "requireChapterMatch" to "true",
        ),
    )
}

internal fun WnacgSitePlugin.parseGalleryDetail(
    metadata: WnacgMetadata,
    canonical: String,
    imageUrls: List<String>,
    chapter: MediaItem?,
    selectedChapter: Boolean,
): GalleryDetail {
    val base = ComicUrl.requireParse(canonical, SiteId.WNACG)
    val title = metadata.title
    if (title.isBlank()) {
        throw SiteException.ParseError("WNACG 未返回画廊详情", siteId = SiteId.WNACG)
    }
    if (imageUrls.isEmpty() || (metadata.declaredCount != null && metadata.declaredCount != imageUrls.size)) {
        throw SiteException.ParseError("WNACG 图页数量不完整，请刷新画廊", siteId = SiteId.WNACG)
    }
    val categoryLabel = metadata.category
    val language = detectLanguage(categoryLabel)
    val detailDate = metadata.date
    val description = metadata.description
    val uploader = metadata.uploader
    val tags = metadata.tags.mapNotNull { (name, target) ->
        val label = HtmlUrlCleaner.cleanText(name)
        if (label.isEmpty()) return@mapNotNull null
        val href = base.resolve(target)?.toString() ?: return@mapNotNull null
        val tagReq = parseFeedLink(href)?.takeIf { it.scope == SearchScope.TAG } ?: return@mapNotNull null
        val slug = tagReq.query?.trim().orEmpty()
        if (slug.isEmpty()) return@mapNotNull null
        TagRef(
            slug = slug,
            label = label,
            namespace = "tag",
            url = resolveFeedUrl(tagReq.copy(page = 1)),
        )
    }.distinctBy { it.slug }

    val authors = if (uploader.isNotEmpty()) {
        listOf(
            AuthorRef(
                id = uploader,
                name = uploader,
                role = "uploader",
                url = resolveFeedUrl(FeedRequest(SiteId.WNACG, query = uploader, scope = SearchScope.AUTHOR)),
            ),
        )
    } else {
        emptyList()
    }

    val categories = if (categoryLabel.isNotEmpty()) {
        listOf(TagRef(slug = categoryLabel, label = categoryLabel, namespace = "category"))
    } else {
        emptyList()
    }

    val pages = imageUrls.mapIndexed { idx, imgUrl ->
        GalleryPage(
            index = idx + 1,
            pageUrl = "${chapter?.url ?: canonical}#${idx + 1}",
            imageUrl = imgUrl,
        )
    }

    val coverUrl = metadata.cover.ifBlank { imageUrls.first() }
    val galleryId = extractGalleryId(canonical)
    val related = metadata.related.filterNot { it.id == galleryId }
    val item = MediaItem(
        siteId = SiteId.WNACG,
        id = if (selectedChapter && chapter != null) chapter.id else galleryId,
        url = if (selectedChapter && chapter != null) chapter.url else canonical,
        kind = chapter?.kind ?: MediaKind.COMIC,
        title = if (selectedChapter && chapter != null) "$title · ${chapter.title}" else title,
        coverUrl = coverUrl,
        pageCount = pages.size,
        dateLabel = detailDate,
        author = authors.firstOrNull(),
        tags = tags,
        language = language,
        extra = buildMap {
            if (chapter != null) putAll(chapter.extra)
            if (categoryLabel.isNotEmpty()) put("category", categoryLabel)
        },
    )

    return GalleryDetail(
        item = item,
        description = description,
        pageCount = pages.size,
        pages = pages,
        tags = tags,
        authors = authors,
        categories = categories,
        related = related,
        chaptersUrl = chapter?.let { "$canonical#chapters" },
    )
}
