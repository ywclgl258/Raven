package com.raven.app.sites.comic

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.LinkResolver
import com.raven.app.core.sitespi.ResolvedLink
import java.util.Locale
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Pure HTML parsers for E-Hentai and ExHentai listing, detail, comment, preview, and reader pages.
 * Extracted from [EhSharedEngine] so network/session logic and DOM extraction stay modular.
 */
internal class EhHtmlParser(
    private val descriptor: SiteDescriptor,
    private val siteId: SiteId,
    private val requiresAuthGate: Boolean,
    private val linkResolver: LinkResolver,
) {

    fun checkAccess(body: String) {
        if (body.contains("Image View Limit Exceeded", ignoreCase = true)) {
            throw SiteException.QuotaExceeded(
                message = "原站图片配额已用尽，请稍后重试",
                siteId = siteId,
            )
        }
        if (body.contains("temporarily banned", ignoreCase = true) ||
            body.contains("excessive pageloads", ignoreCase = true)
        ) {
            throw SiteException.RateLimited(
                message = "原站访问频率已受限，请稍后重试",
                siteId = siteId,
            )
        }
        if (body.contains("This gallery has been removed", ignoreCase = true) ||
            body.contains("pining for the fjords", ignoreCase = true)
        ) {
            throw SiteException.NotFound(
                message = "该画廊已被原站移除",
                siteId = siteId,
            )
        }
        if (requiresAuthGate) {
            val hasHtml = body.contains("<html", ignoreCase = true)
            val hasGalleryGrid = body.contains("class=\"itg", ignoreCase = true) ||
                body.contains("id=\"gn\"", ignoreCase = true) ||
                body.contains("id=\"img\"", ignoreCase = true)
            val isLoginPrompt = body.contains("act=Login", ignoreCase = true) && !hasGalleryGrid
            if ((!hasHtml && !hasGalleryGrid) || isLoginPrompt) {
                throw SiteException.AuthRequired(
                    message = "ExHentai 会话已失效或账号暂无访问权限，请重新登录",
                    siteId = siteId,
                )
            }
        }
    }

    fun parseFeed(
        body: String,
        baseUrl: String,
        page: Int,
        clientLanguage: ComicLanguage,
        heading: String,
    ): FeedPage {
        checkAccess(body)
        val doc = Jsoup.parse(body, baseUrl)
        val rows = (doc.select("table.itg tr") + doc.select(".itg .gl1t")).distinct()
        val parsed = rows.mapNotNull { row ->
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
            val thumb = imageEl?.let { img ->
                ehResolveHttps(img.attr("data-src").ifBlank { img.attr("src") }, baseUrl)
            }.orEmpty()
            val width = extractImageDimension(imageEl, "width")
            val height = extractImageDimension(imageEl, "height")
            val aspectRatio = if (width > 0 && height > 0) width.toFloat() / height.toFloat() else null
            val pageCount = PAGES_COUNT_REGEX.find(row.text())
                ?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
            val categoryText = HtmlUrlCleaner.cleanText(row.selectFirst(".cn, .cs")?.text().orEmpty())
            val languageTags = row.select("[title^=language:]")
                .map { it.attr("title").substringAfter(':').trim().lowercase() }
                .filter { it.isNotEmpty() && it != "translated" }
            val listingTags = parseListingTags(row, categoryText)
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

            MediaItem(
                siteId = siteId,
                id = gid,
                url = canonical,
                kind = MediaKind.COMIC,
                title = title,
                coverUrl = thumb,
                coverAspectRatio = aspectRatio,
                pageCount = pageCount,
                dateLabel = dateLabel,
                author = author,
                language = languageTags.firstOrNull(),
                tags = listingTags,
                extra = extra,
            ) to languageTags
        }.distinctBy { it.first.id }

        val isExplicitEmpty = body.contains("No hits found", ignoreCase = true) ||
            body.contains("No unfiltered results", ignoreCase = true)
        if (parsed.isEmpty() && !isExplicitEmpty) {
            if (requiresAuthGate) {
                throw SiteException.AuthRequired(
                    message = "ExHentai 未返回画廊，请检查本站会话和账号权限",
                    siteId = siteId,
                )
            }
            throw SiteException.ParseError(
                message = "原站未返回可识别的画廊列表，请稍后重试",
                siteId = siteId,
            )
        }

        val nextCursor = ehExtractNextCursor(doc, baseUrl, descriptor)
        val requiredLanguages = clientLanguage.languageKeys()
        val filteredItems = parsed
            .filter { (_, langs) -> requiredLanguages.isEmpty() || langs.any(requiredLanguages::contains) }
            .map { it.first }

        return FeedPage(
            items = filteredItems,
            nextPage = if (nextCursor != null) page + 1 else null,
            nextCursor = nextCursor,
            hasMore = nextCursor != null,
            title = heading,
        )
    }

    fun parseGalleryDetail(body: String, canonicalUrl: String): GalleryDetail {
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
            listOf(TagRef(slug = catKey, label = categoryLabel, namespace = "category"))
        } else {
            emptyList()
        }
        val gid = EhSharedEngine.GALLERY_PATH_REGEX.find(ComicUrl.requireParse(canonical, siteId).encodedPath)!!
            .groupValues[1]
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
        val comments = parseComments(doc)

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
        )
    }

    private fun parseDetailTaxonomy(
        doc: Document,
    ): Triple<List<TagRef>, List<AuthorRef>, List<TagRef>> {
        val tags = mutableListOf<TagRef>()
        val authors = mutableListOf<AuthorRef>()
        val characters = mutableListOf<TagRef>()
        doc.select("#taglist a[href]").forEach { anchor ->
            val href = anchor.absUrl("href")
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

    fun parseComments(doc: Document): List<CommentItem> =
        doc.select("#cdiv .c1").mapIndexedNotNull { idx, block ->
            val bodyEl = block.selectFirst(".c6") ?: return@mapIndexedNotNull null
            val bodyClone = bodyEl.clone()
            bodyClone.select("br").append("\\n")
            val bodyText = bodyClone.text()
                .replace("\\n", "\n")
                .lines()
                .map { HtmlUrlCleaner.cleanText(it) }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
            if (bodyText.isBlank()) return@mapIndexedNotNull null

            val headerEl = block.selectFirst(".c3")
            val author = HtmlUrlCleaner.cleanText(
                headerEl?.selectFirst("a")?.text().orEmpty()
                    .ifBlank {
                        headerEl?.text()?.substringAfter("by:", "").orEmpty()
                    },
            ).ifBlank { "匿名" }

            val rawHeader = HtmlUrlCleaner.cleanText(headerEl?.text().orEmpty())
            val timestamp = COMMENT_TIME_REGEX.find(rawHeader)
                ?.groupValues?.getOrNull(1)
                ?.trim()
                .orEmpty()

            val scoreText = block.selectFirst(".c5 span[id^=comment_score_], .c5 span")?.text().orEmpty().trim()
            val score = COMMENT_SCORE_REGEX.find(scoreText)?.value?.toIntOrNull()
            val rawId = bodyEl.id().removePrefix("comment_").ifBlank { "c${idx + 1}" }

            CommentItem(
                id = rawId,
                author = author,
                body = bodyText,
                timestampLabel = timestamp,
                likes = score,
            )
        }

    fun parsePreviewLinks(doc: Document): List<GalleryPage> =
        doc.select("#gdt a[href]").mapNotNull { anchor ->
            val href = anchor.absUrl("href")
            val index = ehExtractPageIndex(href, descriptor) ?: return@mapNotNull null
            val thumb = anchor.selectFirst("img")?.let { img ->
                ehResolveHttps(img.attr("data-src").ifBlank { img.attr("src") }, href)
            }
            GalleryPage(
                index = index,
                pageUrl = href,
                thumbUrl = thumb?.takeIf { it.isNotEmpty() },
            )
        }.distinctBy { it.index }.sortedBy { it.index }

    fun parsePageImage(
        body: String,
        pageUrl: String,
        expectedIndex: Int,
        preferOriginal: Boolean,
    ): GalleryPage {
        checkAccess(body)
        val doc = Jsoup.parse(body, pageUrl)
        val displayUrl = doc.selectFirst("img#img")?.attr("src")?.let { ehResolveHttps(it, pageUrl) }.orEmpty()
        if (displayUrl.contains("509.gif", ignoreCase = true) ||
            displayUrl.contains("509s.gif", ignoreCase = true)
        ) {
            throw SiteException.QuotaExceeded("原站图片配额已用尽，请稍后重试", siteId = siteId)
        }
        if (displayUrl.isBlank()) {
            throw SiteException.ParseError("原站未返回 HTTPS 图片地址，请重试此页", siteId = siteId)
        }

        val reloadToken = NL_TOKEN_REGEX.find(body)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
        val originalUrl = doc.selectFirst("a[href*=fullimg.php]")
            ?.absUrl("href")
            ?.takeIf { ComicUrl.parseStrictHttps(it) != null }
        val originalSize = ORIGINAL_SIZE_REGEX.find(doc.body().text())
            ?.groupValues?.get(1)
            ?.let { HtmlUrlCleaner.cleanText(it) }
            ?.takeIf { it.isNotBlank() }

        val chosenImageUrl = if (preferOriginal && !originalUrl.isNullOrBlank()) originalUrl else displayUrl

        return GalleryPage(
            index = expectedIndex,
            pageUrl = pageUrl,
            imageUrl = chosenImageUrl,
            originalImageUrl = originalUrl,
            reloadToken = reloadToken,
            originalSizeLabel = originalSize,
        )
    }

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
                result.add(TagRef(slug = catSlug, label = categoryText, namespace = "category"))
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

    private companion object {
        private val PAGES_COUNT_REGEX = Regex("""([\d,]+)\s+pages?""", RegexOption.IGNORE_CASE)
        private val DIGITS_REGEX = Regex("""[\d,]+""")
        private val FLOAT_REGEX = Regex("""\d+(?:\.\d+)?""")
        private val NL_TOKEN_REGEX = Regex("""nl\(['"]([A-Za-z0-9-]+)['"]\)""")
        private val ORIGINAL_SIZE_REGEX = Regex(
            """(?:Load|Download)\s+original[^,]*,\s*size:\s*([\d.]+\s*[KMGT]?B)""",
            RegexOption.IGNORE_CASE,
        )
        private val COMMENT_TIME_REGEX = Regex("""Posted\s+on\s+(.+?)\s+by:""", RegexOption.IGNORE_CASE)
        private val COMMENT_SCORE_REGEX = Regex("""[+-]?\d+""")
    }
}
