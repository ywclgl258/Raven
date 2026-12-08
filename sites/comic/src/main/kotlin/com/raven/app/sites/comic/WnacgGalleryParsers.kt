package com.raven.app.sites.comic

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

internal fun WnacgSitePlugin.parseGalleryDetail(
    body: String,
    canonical: String,
    imageUrls: List<String>,
): GalleryDetail {
    val doc = Jsoup.parse(body, canonical)
    val base = ComicUrl.requireParse(canonical, SiteId.WNACG)
    val title = HtmlUrlCleaner.cleanText(doc.selectFirst("h2")?.text().orEmpty())
    if (title.isBlank()) {
        throw SiteException.ParseError("WNACG 未返回画廊详情", siteId = SiteId.WNACG)
    }

    val infoLabels = doc.select(".uwconn label").map { HtmlUrlCleaner.cleanText(it.text()) }
    val declaredCount = infoLabels
        .firstOrNull { it.startsWith("頁數：") || it.startsWith("页数：") }
        ?.substringAfter('：')?.trim()
        ?.let { WnacgSitePlugin.DETAIL_COUNT_REGEX.find(it)?.value?.replace(",", "")?.toIntOrNull() }

    if (imageUrls.isEmpty() || (declaredCount != null && declaredCount != imageUrls.size)) {
        throw SiteException.ParseError("WNACG 图页数量不完整，请刷新画廊", siteId = SiteId.WNACG)
    }

    val categoryLabel = infoLabels
        .firstOrNull { it.startsWith("分類：") || it.startsWith("分类：") }
        ?.substringAfter('：')?.trim().orEmpty()
    val language = detectLanguage(categoryLabel)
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

    val tags = doc.select(".addtags a.tagshow[href]").mapNotNull { anchor ->
        val label = HtmlUrlCleaner.cleanText(anchor.text())
        if (label.isEmpty()) return@mapNotNull null
        val href = base.resolve(anchor.attr("href"))?.toString() ?: return@mapNotNull null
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
            pageUrl = "$canonical#${idx + 1}",
            imageUrl = imgUrl,
        )
    }

    val coverUrl = extractCoverUrl(base, doc.selectFirst(".uwthumb img")).ifBlank { imageUrls.first() }
    val galleryId = extractGalleryId(canonical)
    val related = parseGalleryCards(doc, base).filterNot { it.id == galleryId }
    val item = MediaItem(
        siteId = SiteId.WNACG,
        id = galleryId,
        url = canonical,
        kind = MediaKind.COMIC,
        title = title,
        coverUrl = coverUrl,
        pageCount = pages.size,
        dateLabel = detailDate,
        author = authors.firstOrNull(),
        tags = tags,
        language = language,
        extra = buildMap {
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
    )
}
