package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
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
    val categoryLabel = HtmlUrlCleaner.cleanText(doc.selectFirst("#gdc .cn, #gdc .cs")?.text().orEmpty())
    val ratingLabel = HtmlUrlCleaner.cleanText(doc.selectFirst("#rating_label")?.text().orEmpty())
    val countLabel = doc.selectFirst("#rating_count")?.text().orEmpty()
    val favLabel = doc.selectFirst("#favcount")?.text().orEmpty()
    val facts = galleryFacts(
        title, japaneseTitle, categoryLabel, ratingLabel, countLabel, favLabel, previewPages.lastOrNull()?.index ?: 0, info,
    )
    val pageCount = facts.pages
    if (pageCount <= 0 || previewPages.isEmpty()) {
        throw SiteException.ParseError("画廊没有可读取的页码，请检查账号权限或刷新重试", siteId = siteId)
    }

    val (tags, authors, characters) = parseDetailTaxonomy(doc)

    val cover = doc.selectFirst("#gd1 [style]")
        ?.let { ehExtractCssImageUrl(it.attr("style"), canonical) }
        .orEmpty()
    val categories = if (categoryLabel.isNotEmpty()) {
        val catKey = EhSharedEngine.resolveCategoryKey(categoryLabel) ?: categoryLabel.lowercase()
        listOf(TagRef(slug = catKey, label = EhSharedEngine.CATEGORIES[catKey] ?: categoryLabel, namespace = "category"))
    } else {
        emptyList()
    }
    val gid = EhSharedEngine.GALLERY_PATH_REGEX.find(ComicUrl.requireParse(canonical, siteId).encodedPath)
        ?.let { it.groupValues.getOrNull(1) }
        ?: throw SiteException.ParseError("无法从画廊地址解析出画廊 ID：$canonical", siteId = siteId)
    val comments = parseEhGalleryComments(doc)

    val item = MediaItem(
        siteId = siteId,
        id = gid,
        url = canonical,
        kind = MediaKind.COMIC,
        title = title,
        coverUrl = cover,
        pageCount = pageCount,
        likes = facts.favorites,
        rating = facts.rating,
        dateLabel = facts.posted,
        author = authors.firstOrNull(),
        tags = tags,
        language = facts.language,
        extra = buildMap {
            if (japaneseTitle.isNotEmpty()) put("japaneseTitle", japaneseTitle)
            if (categoryLabel.isNotEmpty()) put("category", categoryLabel)
            if (ratingLabel.isNotEmpty()) put("ratingLabel", ratingLabel)
            facts.votes?.let { put("ratingCount", it.toString()) }
        },
    )

    return GalleryDetail(
        item = item,
        description = facts.description,
        pageCount = pageCount,
        pages = previewPages,
        tags = tags,
        authors = authors,
        characters = characters,
        categories = categories,
        comments = comments,
        previewPageSize = previewPages.size,
        fileSizeLabel = facts.fileSize,
        archiveDownloadUrl = parseEhArchiveDownloadUrl(doc, canonical),
    )
}

private data class EhGalleryFacts(
    val pages: Int,
    val votes: Int?,
    val favorites: Long?,
    val rating: Float?,
    val language: String?,
    val posted: String?,
    val fileSize: String?,
    val description: String,
)

// Keep all gallery links, archive tokens and user-specific controls outside the packet.
private fun galleryFacts(
    title: String, alternate: String, category: String, rating: String, votes: String,
    likes: String, lastPreview: Int, info: Map<String, String>,
): EhGalleryFacts {
    RustParsers.request(384, {
        text(title)
        text(alternate)
        text(category)
        text(rating)
        text(votes)
        text(likes)
        int(lastPreview)
        int(info.size)
        info.forEach { (name, value) ->
            text(name)
            text(value)
        }
    }) {
        EhGalleryFacts(
            pages = int(), votes = int().takeIf { it >= 0 }, favorites = long().takeIf { it >= 0 },
            rating = text().toFloatOrNull(), language = text().ifBlank { null }, posted = text().ifBlank { null },
            fileSize = text().ifBlank { null }, description = text(),
        )
    }?.let { return it }

    fun digits(text: String) = DIGITS_REGEX.find(text)?.value?.replace(",", "")
    val favorites = digits(likes.ifBlank { info["Favorited"].orEmpty() })?.toLongOrNull()
    val posted = info["Posted"]?.ifBlank { null }
    val size = info["File Size"]?.ifBlank { null }
    val description = buildList {
        if (alternate.isNotEmpty() && alternate != title) add(alternate)
        val meta = listOfNotNull(
            category.takeIf { it.isNotEmpty() }, posted, size, favorites?.let { "$it 次收藏" },
        ).joinToString(" · ")
        if (meta.isNotEmpty()) add(meta)
    }.joinToString("\n")
    return EhGalleryFacts(
        pages = digits(info["Length"].orEmpty())?.toIntOrNull() ?: lastPreview,
        votes = digits(votes)?.toIntOrNull(), favorites = favorites,
        rating = FLOAT_REGEX.find(rating)?.value?.toFloatOrNull(), language = info["Language"]?.ifBlank { null },
        posted = posted, fileSize = size, description = description,
    )
}

private fun EhHtmlParser.parseDetailTaxonomy(
    doc: Document,
): Triple<List<TagRef>, List<AuthorRef>, List<TagRef>> {
    val tags = mutableListOf<TagRef>()
    val authors = mutableListOf<AuthorRef>()
    val characters = mutableListOf<TagRef>()
    val fields = doc.select("#taglist a[href]").mapNotNull { anchor ->
        val href = ComicUrl.parseStrictHttps(anchor.absUrl("href"))
            ?.takeIf { descriptor.matchesHost(it.host) }
            ?.toString()
            ?: return@mapNotNull null
        val resolved = linkResolver.resolve(href) as? ResolvedLink.Feed ?: return@mapNotNull null
        val fullTag = resolved.request.query?.trim().orEmpty()
        if (fullTag.isEmpty()) return@mapNotNull null
        fullTag to href
    }
    val native = RustParsers.request(374, { strings(fields.map { it.first }) }) {
        buildList {
            while (hasRemaining()) {
                val (slug, href) = fields[int().also { require(it in fields.indices) }]
                val role = int().also { require(it in 0..2) }
                val ns = text()
                val name = text()
                add(TagRef(slug = slug, label = name, namespace = ns, url = href) to role)
            }
        }
    }
    if (native != null) {
        native.forEach { (tag, role) ->
            tags.add(tag)
            when (role) {
                1 -> authors.add(AuthorRef(id = tag.label, name = tag.label, role = tag.namespace, url = tag.url))
                2 -> characters.add(tag)
            }
        }
    } else fields.forEach { (fullTag, href) ->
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
