package com.raven.app.sites.comic

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.ResolvedLink
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * E-Hentai/ExHentai gallery-detail parser split out of [EhHtmlParser].
 */
internal fun EhHtmlParser.ehParseGalleryDetail(body: String, canonicalUrl: String): GalleryDetail {
    checkAccess(body)
    val canonical = ehCanonicalGalleryUrl(canonicalUrl, descriptor)
        ?: throw SiteException.ParseError("画廊地址无效：$canonicalUrl", siteId = siteId)
    val doc = Jsoup.parse(body, canonical)
    val title = HtmlUrlCleaner.cleanText(
        doc.selectFirst("#gn")?.text().orEmpty()
            .ifBlank { doc.selectFirst("#gj")?.text().orEmpty() },
    )
    if (title.isBlank()) {
        throw SiteException.ParseError("原站未返回画廊详情，请检查会话或内容访问权限", siteId = siteId)
    }
    val japaneseTitle = HtmlUrlCleaner.cleanText(doc.selectFirst("#gj")?.text().orEmpty())

    val info = doc.select("#gdd tr").mapNotNull { row ->
        val cells = row.select("td")
        if (cells.size >= 2) {
            cells[0].text().trim().removeSuffix(":") to HtmlUrlCleaner.cleanText(cells[1].text())
        } else {
            null
        }
    }.toMap()

    val previewPages = parsePreviewLinks(doc)
    val pageCount = info["Length"]
        ?.let { DIGITS_REGEX.find(it)?.value?.replace(",", "")?.toIntOrNull() }
        ?: previewPages.lastOrNull()?.index
        ?: 0
    if (pageCount <= 0 || previewPages.isEmpty()) {
        throw SiteException.ParseError("画廊没有可读取的页码，请检查账号权限或刷新重试", siteId = siteId)
    }

    val (tags, authors, characters) = parseDetailTaxonomy(doc)

    val cover = doc.selectFirst("#gd1 [style]")
        ?.let { ehExtractCssImageUrl(it.attr("style"), canonical) }
        .orEmpty()
    val categoryLabel = HtmlUrlCleaner.cleanText(doc.selectFirst("#gdc .cn, #gdc .cs")?.text().orEmpty())
    val categories = if (categoryLabel.isNotEmpty()) {
        val catKey = EhSharedEngine.resolveCategoryKey(categoryLabel) ?: categoryLabel.lowercase()
        listOf(TagRef(slug = catKey, label = EhSharedEngine.CATEGORIES[catKey] ?: categoryLabel, namespace = "category"))
    } else {
        emptyList()
    }
    val gid = EhSharedEngine.GALLERY_PATH_REGEX.find(ComicUrl.requireParse(canonical, siteId).encodedPath)
        ?.let { it.groupValues.getOrNull(1) }
        ?: throw SiteException.ParseError("无法从画廊地址解析出画廊 ID：$canonical", siteId = siteId)
    val ratingLabel = HtmlUrlCleaner.cleanText(doc.selectFirst("#rating_label")?.text().orEmpty())
    val ratingFloat = FLOAT_REGEX.find(ratingLabel)?.value?.toFloatOrNull()
    val ratingCount = DIGITS_REGEX.find(doc.selectFirst("#rating_count")?.text().orEmpty())
        ?.value?.replace(",", "")?.toIntOrNull()
    val favText = doc.selectFirst("#favcount")?.text().orEmpty()
        .ifBlank { info["Favorited"].orEmpty() }
    val favorites = DIGITS_REGEX.find(favText)?.value?.replace(",", "")?.toLongOrNull()
    val language = info["Language"].orEmpty()
    val posted = info["Posted"].orEmpty()
    val fileSize = info["File Size"].orEmpty().ifBlank { null }
    val comments = parseEhGalleryComments(doc)

    val description = buildList {
        if (japaneseTitle.isNotEmpty() && japaneseTitle != title) add(japaneseTitle)
        val meta = listOfNotNull(
            categoryLabel.takeIf { it.isNotEmpty() },
            posted.takeIf { it.isNotEmpty() },
            fileSize,
            favorites?.let { "$it 次收藏" },
        ).joinToString(" · ")
        if (meta.isNotEmpty()) add(meta)
    }.joinToString("\n")

    val item = MediaItem(
        siteId = siteId,
        id = gid,
        url = canonical,
        kind = MediaKind.COMIC,
        title = title,
        coverUrl = cover,
        pageCount = pageCount,
        likes = favorites,
        rating = ratingFloat,
        dateLabel = posted.ifBlank { null },
        author = authors.firstOrNull(),
        tags = tags,
        language = language.ifBlank { null },
        extra = buildMap {
            if (japaneseTitle.isNotEmpty()) put("japaneseTitle", japaneseTitle)
            if (categoryLabel.isNotEmpty()) put("category", categoryLabel)
            if (ratingLabel.isNotEmpty()) put("ratingLabel", ratingLabel)
            if (ratingCount != null) put("ratingCount", ratingCount.toString())
        },
    )

    return GalleryDetail(
        item = item,
        description = description,
        pageCount = pageCount,
        pages = previewPages,
        tags = tags,
        authors = authors,
        characters = characters,
        categories = categories,
        comments = comments,
        previewPageSize = previewPages.size,
        fileSizeLabel = fileSize,
        archiveDownloadUrl = parseEhArchiveDownloadUrl(doc, canonical),
    )
}

private fun EhHtmlParser.parseDetailTaxonomy(
    doc: Document,
): Triple<List<TagRef>, List<AuthorRef>, List<TagRef>> {
    val tags = mutableListOf<TagRef>()
    val authors = mutableListOf<AuthorRef>()
    val characters = mutableListOf<TagRef>()
    doc.select("#taglist a[href]").forEach { anchor ->
        val href = ComicUrl.parseStrictHttps(anchor.absUrl("href"))
            ?.takeIf { descriptor.matchesHost(it.host) }
            ?.toString()
            ?: return@forEach
        val resolved = linkResolver.resolve(href) as? ResolvedLink.Feed ?: return@forEach
        val fullTag = resolved.request.query?.trim().orEmpty()
        if (fullTag.isEmpty()) return@forEach
        val namespace = if (fullTag.contains(':')) fullTag.substringBefore(':') else ""
        val label = if (fullTag.contains(':')) fullTag.substringAfter(':') else fullTag
        val tagRef = TagRef(slug = fullTag, label = label, namespace = namespace, url = href)
        if (tags.none { it.slug == tagRef.slug }) {
            tags.add(tagRef)
        }
        when (namespace) {
            "artist", "group" -> {
                if (authors.none { it.id == label }) {
                    authors.add(AuthorRef(id = label, name = label, role = namespace, url = href))
                }
            }
            "character" -> {
                if (characters.none { it.slug == tagRef.slug }) {
                    characters.add(tagRef)
                }
            }
        }
    }
    val uploader = HtmlUrlCleaner.cleanText(doc.selectFirst("#gdn a")?.text().orEmpty())
    if (uploader.isNotEmpty()) {
        val uploaderUrl = ComicUrl.requireParse(descriptor.baseUrl, siteId)
            .setQueryParameter("f_search", "uploader:\"$uploader\"")
            .toString()
        authors.add(0, AuthorRef(id = uploader, name = uploader, role = "uploader", url = uploaderUrl))
    }
    return Triple(tags, authors, characters)
}

private val DIGITS_REGEX = Regex("""[\d,]+""")
private val FLOAT_REGEX = Regex("""\d+(?:\.\d+)?""")
