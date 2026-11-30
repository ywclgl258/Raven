package com.raven.app.sites.gallery

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

/**
 * Pure-JVM Astro HTML parser for CosersLove (`https://coserslove.com`).
 *
 * Confirmed public listing markup (`NEXT_PHASE_EXECUTION_PLAN.md` §3.1) plus defensive,
 * strictly scoped parsers for `/album/{uuid}`, `/search`, and `/cosers` / `/categories` / `/tags`.
 * Every regex escapes literal `}` and `]` for Android ART ICU safety.
 */
internal object CosersloveParser {
    const val HOST = "coserslove.com"
    const val MEDIA_HOST = "img.coserslove.com"
    const val ORIGIN = "https://$HOST"

    private const val GRID_SELECTOR = "div.masonry-grid"
    private const val CARD_SELECTOR = "$GRID_SELECTOR article.masonry-item"
    private const val FALLBACK_CARD_SELECTOR = "main article:has(a[href*=/album/])"
    private const val ALBUM_LINK_SELECTOR = "a[href*=/album/]"
    private const val PAGINATION_LINK_SELECTOR =
        "nav[aria-label=Pagination] a[href], nav[aria-label*=分页] a[href], .pagination a[href]"

    private const val UUID_PATTERN = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
    private val uuidRegex = Regex(UUID_PATTERN)
    private val albumPathRegex = Regex("/album/($UUID_PATTERN)/?", RegexOption.IGNORE_CASE)
    private val coserPathRegex = Regex("/coser/($UUID_PATTERN)(?:/page/([1-9][0-9]*))?/?", RegexOption.IGNORE_CASE)
    private val coserOnclickPathRegex = Regex("/coser/($UUID_PATTERN)", RegexOption.IGNORE_CASE)
    private val picPathRegex = Regex(
        "/pic/($UUID_PATTERN)/($UUID_PATTERN)/([a-zA-Z0-9_-]+)\\.(avif|webp|jpe?g|png)",
        RegexOption.IGNORE_CASE,
    )
    private val picUrlInTextRegex = Regex(
        "(?:https://img\\.coserslove\\.com)?(/pic/($UUID_PATTERN)/($UUID_PATTERN)/([a-zA-Z0-9_-]+)\\.(avif|webp|jpe?g|png))",
        RegexOption.IGNORE_CASE,
    )
    private val pagePathRegex = Regex("/page/([1-9][0-9]*)/?")
    private val trailingPageRegex = Regex("^(.*)/page/([1-9][0-9]*)/?$")
    private val aspectClassRegex = Regex("\\baspect-\\[(\\d+(?:\\.\\d+)?)/(\\d+(?:\\.\\d+)?)\\]")
    private val titleSuffixRegex = Regex(
        "\\s*[-|–—]\\s*(?:CosersLove|Cosers爱)(?:\\.com)?\\s*$",
        RegexOption.IGNORE_CASE,
    )
    private val countNumberRegex = Regex("(\\d+(?:,\\d{3})*)")
    private val pageFragmentRegex = Regex("^p=([1-9][0-9]*)$", RegexOption.IGNORE_CASE)

    private val emptyListingHints = listOf(
        "没有找到",
        "未找到",
        "暂无图集",
        "暂无结果",
        "暂无内容",
        "no results",
        "no albums",
        "0 个结果",
        "0 results",
    )

    internal data class ParsedAlbumImage(
        val imageUuid: String,
        val imageUrl: String,
        val thumbUrl: String?,
        val originalImageUrl: String?,
    )

    internal data class ParsedAlbumPage(
        val detail: GalleryDetail,
        val extraPageUrls: List<String>,
    )

    fun isUuid(id: String): Boolean = uuidRegex.matches(id)

    fun pageNumber(path: String): Int? = pagePathRegex.matchEntire(path)?.groupValues?.get(1)?.toIntOrNull()

    fun extractAlbumIdFromPath(rawPath: String): String? =
        albumPathRegex.matchEntire(rawPath)?.groupValues?.get(1)?.lowercase(Locale.ROOT)

    fun parsePageFragment(rawFragment: String?): Int? {
        val frag = rawFragment?.trim().orEmpty()
        return pageFragmentRegex.matchEntire(frag)?.groupValues?.get(1)?.toIntOrNull()
    }

    fun splitTrailingPage(rawPath: String): Pair<String, Int?> {
        val match = trailingPageRegex.matchEntire(rawPath) ?: return rawPath to null
        val base = match.groupValues[1].ifEmpty { "/" }
        val page = match.groupValues[2].toIntOrNull()
        return base to page
    }

    fun parseListing(
        document: Document,
        descriptor: SiteDescriptor,
        page: Int,
        expectedBasePath: String,
        fromCache: Boolean,
        allowEmptyMainSearch: Boolean = false,
        title: String? = null,
    ): FeedPage {
        val grid = document.selectFirst(GRID_SELECTOR)
        val primaryCards = if (grid != null) document.select(CARD_SELECTOR) else emptyList()
        val cards = if (primaryCards.isNotEmpty()) primaryCards else document.select(FALLBACK_CARD_SELECTOR)
        val items = cards.mapNotNull { parseCard(it, descriptor) }.distinctBy { it.id }

        val validContainer = grid != null || items.isNotEmpty() || (allowEmptyMainSearch && looksLikeEmptyListing(document))
        if (!validContainer || (cards.isNotEmpty() && items.isEmpty())) {
            throw SiteException.ParseError("Cosers爱 未返回可识别的图集列表", descriptor.id)
        }

        val totalPages = parseTotalPages(document, expectedBasePath, page)
        val nextPage = if (totalPages != null && page < totalPages) page + 1 else null
        return FeedPage(
            items = items,
            nextPage = nextPage,
            hasMore = nextPage != null,
            totalPages = totalPages,
            title = title,
            fromCache = fromCache,
        )
    }

    fun parseAlbumDetailPage(
        document: Document,
        albumId: String,
        canonicalUrl: String,
        descriptor: SiteDescriptor,
    ): ParsedAlbumPage {
        val normalizedAlbumId = albumId.lowercase(Locale.ROOT)
        val mainScope = document.selectFirst("main") ?: document.body()

        val images = extractAlbumImages(document, mainScope, normalizedAlbumId)
        if (images.isEmpty()) {
            throw SiteException.ParseError("Cosers爱 图集详情未找到可浏览的图片内容", descriptor.id)
        }

        val title = extractAlbumTitle(document, mainScope).ifBlank { "图集 $normalizedAlbumId" }
        val authors = extractAlbumAuthors(mainScope)
        val categories = extractAlbumCategories(mainScope)
        val tags = extractAlbumTags(mainScope)
        val dateLabel = extractAlbumDate(mainScope)
        val related = extractRelatedAlbums(document, normalizedAlbumId, descriptor)

        val coverCandidate = document.selectFirst("meta[property=og:image]")
            ?.attr("content")
            ?.let { normalizeAlbumPicUrl(it, normalizedAlbumId)?.url }
        val coverUrl = coverCandidate ?: images.first().thumbUrl ?: images.first().imageUrl

        val pages = images.mapIndexed { idx, img ->
            val pageNum = idx + 1
            GalleryPage(
                index = pageNum,
                pageUrl = "$canonicalUrl#p=$pageNum",
                imageUrl = img.imageUrl,
                thumbUrl = img.thumbUrl,
                originalImageUrl = img.originalImageUrl,
            )
        }

        val description = HtmlUrlCleaner.cleanText(
            document.selectFirst("meta[name=description]")?.attr("content").orEmpty(),
        ).ifBlank {
            "共 ${pages.size} 张高清写真"
        }

        val item = MediaItem(
            siteId = descriptor.id,
            id = normalizedAlbumId,
            url = canonicalUrl,
            kind = descriptor.primaryKind,
            title = title,
            coverUrl = coverUrl,
            pageCount = pages.size,
            dateLabel = dateLabel,
            author = authors.firstOrNull(),
            tags = tags,
        )

        val extraPageUrls = extractAdditionalAlbumPageUrls(document, normalizedAlbumId)
        val detail = GalleryDetail(
            item = item,
            description = description,
            pageCount = pages.size,
            pages = pages,
            tags = tags,
            authors = authors,
            categories = categories,
            related = related,
            previewPageSize = pages.size,
        )
        return ParsedAlbumPage(detail = detail, extraPageUrls = extraPageUrls)
    }

    fun extractAlbumImagesFromPage(
        document: Document,
        albumId: String,
    ): List<ParsedAlbumImage> {
        val mainScope = document.selectFirst("main") ?: document.body()
        return extractAlbumImages(document, mainScope, albumId.lowercase(Locale.ROOT))
    }

    fun parseDirectory(
        document: Document,
        section: String,
        descriptor: SiteDescriptor,
    ): List<DirectoryEntry> {
        val scope = document.selectFirst("main") ?: document.body()

        val entries = when (section) {
            "cosers" -> parseCoserDirectory(scope, descriptor)
            "categories" -> parseSlugDirectory(scope, pathPrefix = "/category/", kind = SearchScope.ALL, descriptor = descriptor)
            "tags" -> parseSlugDirectory(scope, pathPrefix = "/tag/", kind = SearchScope.TAG, descriptor = descriptor)
            else -> throw SiteException.Unsupported("Cosers爱 不支持目录分区：$section", descriptor.id)
        }

        if (entries.isEmpty() && !looksLikeEmptyListing(document)) {
            throw SiteException.ParseError("Cosers爱 目录未返回可识别条目", descriptor.id)
        }
        return entries
    }

    private fun parseCoserDirectory(scope: Element, descriptor: SiteDescriptor): List<DirectoryEntry> {
        val result = LinkedHashMap<String, DirectoryEntry>()

        for (anchor in scope.select("a[href*=/coser/]")) {
            if (isChromeNavigationElement(anchor)) continue
            val uri = GalleryUrlUtils.parseUri(anchor.attr("href")) ?: continue
            val coserId = coserPathRegex.matchEntire(uri.rawPath.orEmpty())
                ?.groupValues?.get(1)?.lowercase(Locale.ROOT) ?: continue
            if (coserId in result) continue

            val (name, count) = extractDirectoryTitleAndCount(anchor)
            val cleanName = name.removePrefix("@").trim()
            if (cleanName.isBlank()) continue
            val cover = extractMediaImageUrl(anchor)
            result[coserId] = DirectoryEntry(
                siteId = descriptor.id,
                id = coserId,
                title = cleanName,
                url = "$ORIGIN/coser/$coserId",
                subtitle = count?.let { "$it 套图集" }.orEmpty(),
                coverUrl = cover.orEmpty(),
                itemCount = count,
                kind = SearchScope.AUTHOR,
            )
        }

        for (button in scope.select("button[onclick*=/coser/]")) {
            if (isChromeNavigationElement(button)) continue
            val coserId = coserOnclickPathRegex.find(button.attr("onclick"))
                ?.groupValues?.get(1)?.lowercase(Locale.ROOT) ?: continue
            if (coserId in result) continue
            val (name, count) = extractDirectoryTitleAndCount(button)
            val cleanName = name.removePrefix("@").trim()
            if (cleanName.isBlank()) continue
            result[coserId] = DirectoryEntry(
                siteId = descriptor.id,
                id = coserId,
                title = cleanName,
                url = "$ORIGIN/coser/$coserId",
                subtitle = count?.let { "$it 套图集" }.orEmpty(),
                itemCount = count,
                kind = SearchScope.AUTHOR,
            )
        }

        return result.values.toList()
    }

    private fun parseSlugDirectory(
        scope: Element,
        pathPrefix: String,
        kind: SearchScope,
        descriptor: SiteDescriptor,
    ): List<DirectoryEntry> {
        val result = LinkedHashMap<String, DirectoryEntry>()
        for (anchor in scope.select("a[href*=$pathPrefix]")) {
            if (isChromeNavigationElement(anchor)) continue
            val uri = GalleryUrlUtils.parseUri(anchor.attr("href")) ?: continue
            val path = uri.rawPath.orEmpty().removeSuffix("/")
            if (!path.startsWith(pathPrefix)) continue
            val rawSegment = path.removePrefix(pathPrefix)
            if (rawSegment.isBlank() || '/' in rawSegment) continue
            val slug = HtmlUrlCleaner.decodeUrlComponent(rawSegment.replace("+", "%2B")).trim()
            if (slug.isBlank() || slug == "." || slug == ".." || '/' in slug || '\\' in slug) continue
            val key = slug.lowercase(Locale.ROOT)
            if (key in result) continue

            val (title, count) = extractDirectoryTitleAndCount(anchor)
            val cleanTitle = title.removePrefix("#").trim().ifBlank { slug }
            val cover = extractMediaImageUrl(anchor)
            result[key] = DirectoryEntry(
                siteId = descriptor.id,
                id = slug,
                title = cleanTitle,
                url = "$ORIGIN$pathPrefix${HtmlUrlCleaner.encodePathSegment(slug)}",
                subtitle = count?.let { "$it 套图集" }.orEmpty(),
                coverUrl = cover.orEmpty(),
                itemCount = count,
                kind = kind,
            )
        }
        return result.values.toList()
    }

    private fun extractDirectoryTitleAndCount(element: Element): Pair<String, Int?> {
        val heading = element.selectFirst("h2, h3, h4, .name, .title")
        val countEl = element.select("span, small").lastOrNull { el ->
            el !== heading && countNumberRegex.matchEntire(el.text().trim()) != null
        }
        val count = countEl?.text()?.trim()?.replace(",", "")?.toIntOrNull()?.takeIf { it > 0 }
        val headingText = heading?.text()?.let(HtmlUrlCleaner::cleanText).orEmpty()
        if (headingText.isNotBlank()) return headingText to count

        val rawText = HtmlUrlCleaner.cleanText(element.text())
        if (count != null && countEl != null) {
            val trimmed = rawText.removeSuffix(countEl.text().trim()).trim()
            if (trimmed.isNotBlank()) return trimmed to count
        }
        return rawText to count
    }

    private fun parseCard(card: Element, descriptor: SiteDescriptor): MediaItem? {
        val albumId = card.select(ALBUM_LINK_SELECTOR).firstNotNullOfOrNull { link ->
            val path = GalleryUrlUtils.parseUri(link.attr("href"))?.rawPath.orEmpty()
            extractAlbumIdFromPath(path)
        } ?: return null
        val cover = card.select("img").firstNotNullOfOrNull { image ->
            val src = image.attr("src").ifBlank { image.attr("data-src") }
            coverUrl(src, albumId)?.let { image to it }
        }
        val title = HtmlUrlCleaner.cleanText(card.selectFirst("h3, h2")?.text().orEmpty()).ifBlank {
            HtmlUrlCleaner.cleanText(cover?.first?.attr("alt").orEmpty()).ifBlank {
                HtmlUrlCleaner.cleanText(card.selectFirst("img[alt]")?.attr("alt").orEmpty())
            }
        }
        if (title.isBlank()) return null

        val author = extractCardCoser(card)
        val videoCount = extractCardVideoCount(card)
        val pageCount = extractCardPhotoCount(card)
        val aspectRatio = GalleryUrlUtils.extractAspectRatio(cover?.first) ?: extractAspectClassRatio(card)
        val extra = if (videoCount != null) mapOf("videoCount" to videoCount.toString()) else emptyMap()

        return MediaItem(
            siteId = descriptor.id,
            id = albumId,
            url = "$ORIGIN/album/$albumId",
            kind = descriptor.primaryKind,
            title = title,
            coverUrl = cover?.second.orEmpty(),
            coverAspectRatio = aspectRatio,
            pageCount = pageCount,
            author = author,
            extra = extra,
        )
    }

    private fun extractCardCoser(card: Element): AuthorRef? {
        val button = card.selectFirst("button[onclick*=/coser/]")
        if (button != null) {
            val coserId = coserOnclickPathRegex.find(button.attr("onclick"))?.groupValues?.get(1)?.lowercase(Locale.ROOT)
            val name = HtmlUrlCleaner.cleanText(button.text()).removePrefix("@").trim()
            if (coserId != null && name.isNotBlank()) {
                return AuthorRef(id = coserId, name = name, role = "cosplayer", url = "$ORIGIN/coser/$coserId")
            }
        }
        val anchor = card.selectFirst("a[href*=/coser/]") ?: return null
        val coserId = coserOnclickPathRegex.find(anchor.attr("href"))?.groupValues?.get(1)?.lowercase(Locale.ROOT)
            ?: return null
        val name = HtmlUrlCleaner.cleanText(anchor.text()).removePrefix("@").trim()
        if (name.isBlank()) return null
        return AuthorRef(id = coserId, name = name, role = "cosplayer", url = "$ORIGIN/coser/$coserId")
    }

    private fun extractCardVideoCount(card: Element): Int? {
        val badge = card.selectFirst("div[class*=group/video]") ?: return null
        return badge.selectFirst("span")?.text()?.trim()?.toIntOrNull()?.takeIf { it > 0 }
    }

    private fun extractCardPhotoCount(card: Element): Int? =
        card.select("span").firstNotNullOfOrNull { span ->
            if (span.closest("div[class*=group/video]") != null) return@firstNotNullOfOrNull null
            if (span.selectFirst("svg") == null) return@firstNotNullOfOrNull null
            span.ownText().trim().toIntOrNull()?.takeIf { it > 0 }
                ?: span.text().trim().toIntOrNull()?.takeIf { it > 0 }
        }

    private fun extractAspectClassRatio(card: Element): Float? {
        for (el in card.select("div[class*=aspect-]")) {
            val match = aspectClassRegex.find(el.className()) ?: continue
            val w = match.groupValues[1].toFloatOrNull() ?: continue
            val h = match.groupValues[2].toFloatOrNull() ?: continue
            if (w > 0f && h > 0f) return w / h
        }
        return null
    }

    private data class PicVariant(
        val imageUuid: String,
        val variant: String,
        val url: String,
        val rank: Int,
    )

    private fun extractAlbumImages(
        document: Document,
        mainScope: Element,
        albumId: String,
    ): List<ParsedAlbumImage> {
        val grouped = LinkedHashMap<String, MutableList<PicVariant>>()

        fun recordCandidate(rawUrl: String?) {
            if (rawUrl.isNullOrBlank()) return
            val pic = normalizeAlbumPicUrl(rawUrl, albumId) ?: return
            val list = grouped.getOrPut(pic.imageUuid) { mutableListOf() }
            if (list.none { it.url == pic.url }) {
                list += pic
            }
        }

        // 1. Collect all DOM image candidates belonging strictly to this albumId.
        for (anchor in mainScope.select("a[href]")) {
            recordCandidate(anchor.attr("href"))
            recordCandidate(anchor.attr("data-src"))
            recordCandidate(anchor.attr("data-full"))
            recordCandidate(anchor.attr("data-original"))
        }
        for (source in mainScope.select("picture source[srcset], picture source[data-srcset]")) {
            collectSrcsetUrls(source.attr("srcset")).forEach(::recordCandidate)
            collectSrcsetUrls(source.attr("data-srcset")).forEach(::recordCandidate)
        }
        for (img in mainScope.select("img")) {
            for (attr in listOf("data-orig-file", "data-full-url", "data-full", "data-original", "data-large-file", "data-lazy-src", "data-src", "src")) {
                recordCandidate(img.attr(attr))
            }
            for (attr in listOf("data-lazy-srcset", "data-srcset", "srcset")) {
                collectSrcsetUrls(img.attr(attr)).forEach(::recordCandidate)
            }
        }

        // 2. Collect Astro island props & inline script references strictly scoped to this albumId.
        for (island in document.select("astro-island[props]")) {
            val decoded = Parser.unescapeEntities(island.attr("props"), false)
            extractPicUrlsFromRawText(decoded, albumId).forEach(::recordCandidate)
        }
        for (script in document.select("script")) {
            val data = script.data()
            if (data.contains(albumId, ignoreCase = true)) {
                extractPicUrlsFromRawText(data, albumId).forEach(::recordCandidate)
            }
        }

        if (grouped.isNotEmpty()) {
            return grouped.values.map(::buildParsedAlbumImage)
        }

        // 3. Defensive fallback: non-related `img.coserslove.com` images directly inside `<main>`.
        val fallback = LinkedHashMap<String, ParsedAlbumImage>()
        for (img in mainScope.select("img")) {
            if (isChromeNavigationElement(img)) continue
            val parentAlbumHref = img.closest("a[href*=/album/]")?.attr("href")
            if (parentAlbumHref != null) {
                val linkedAlbumId = GalleryUrlUtils.parseUri(parentAlbumHref)?.rawPath?.let(::extractAlbumIdFromPath)
                if (linkedAlbumId != null && linkedAlbumId != albumId) continue
            }
            val candidates = GalleryUrlUtils.extractGalleryImageCandidates(
                element = img,
                baseUrl = "$ORIGIN/",
                preferAnchorHref = true,
                allowedUrlSubstrings = setOf(MEDIA_HOST),
            ).filter { isTrustedMediaUrl(it) }
            val best = candidates.firstOrNull() ?: continue
            val thumb = candidates.lastOrNull()?.takeIf { it != best }
            fallback.putIfAbsent(
                best,
                ParsedAlbumImage(
                    imageUuid = best,
                    imageUrl = best,
                    thumbUrl = thumb,
                    originalImageUrl = null,
                ),
            )
        }
        return fallback.values.toList()
    }

    private fun buildParsedAlbumImage(variants: List<PicVariant>): ParsedAlbumImage {
        val sortedAsc = variants.sortedBy { it.rank }
        val lowest = sortedAsc.first()
        val highest = sortedAsc.last()

        val original = highest.takeIf { it.rank >= ORIGINAL_VARIANT_RANK }
        val standard = if (original != null) {
            sortedAsc.lastOrNull { it.rank < ORIGINAL_VARIANT_RANK && it.rank >= MEDIUM_VARIANT_RANK }
                ?: sortedAsc.lastOrNull { it.rank < ORIGINAL_VARIANT_RANK }
                ?: original
        } else {
            highest
        }
        val thumb = lowest.takeIf { it.url != standard.url }
        return ParsedAlbumImage(
            imageUuid = standard.imageUuid,
            imageUrl = standard.url,
            thumbUrl = thumb?.url,
            originalImageUrl = original?.url?.takeIf { it != standard.url || original.rank >= ORIGINAL_VARIANT_RANK },
        )
    }

    private fun extractPicUrlsFromRawText(raw: String, albumId: String): List<String> {
        val unescaped = raw.replace("\\/", "/")
        val matches = mutableListOf<String>()
        for (match in picUrlInTextRegex.findAll(unescaped)) {
            if (match.groupValues[2].equals(albumId, ignoreCase = true)) {
                matches += "https://$MEDIA_HOST${match.groupValues[1]}"
            }
        }
        return matches
    }

    private fun collectSrcsetUrls(srcset: String): List<String> {
        if (srcset.isBlank()) return emptyList()
        return srcset.split(',').mapNotNull { part ->
            part.trim().substringBefore(' ').trim().takeIf { it.isNotEmpty() }
        }
    }

    private fun extractAlbumTitle(document: Document, mainScope: Element): String {
        val h1 = HtmlUrlCleaner.cleanText(mainScope.selectFirst("h1")?.text().orEmpty())
        if (h1.isNotBlank()) return stripTitleSuffix(h1)
        val og = HtmlUrlCleaner.cleanText(document.selectFirst("meta[property=og:title]")?.attr("content").orEmpty())
        if (og.isNotBlank()) return stripTitleSuffix(og)
        return stripTitleSuffix(HtmlUrlCleaner.cleanText(document.title()))
    }

    private fun stripTitleSuffix(raw: String): String =
        titleSuffixRegex.replace(raw.trim(), "").trim()

    private fun extractAlbumAuthors(mainScope: Element): List<AuthorRef> {
        val authors = LinkedHashMap<String, AuthorRef>()
        for (anchor in mainScope.select("a[href*=/coser/]")) {
            if (isChromeNavigationElement(anchor) || anchor.closest("article.masonry-item") != null) continue
            val coserId = coserOnclickPathRegex.find(anchor.attr("href"))?.groupValues?.get(1)?.lowercase(Locale.ROOT)
                ?: continue
            val name = HtmlUrlCleaner.cleanText(anchor.text()).removePrefix("@").trim()
            if (name.isBlank()) continue
            authors.putIfAbsent(
                coserId,
                AuthorRef(id = coserId, name = name, role = "cosplayer", url = "$ORIGIN/coser/$coserId"),
            )
        }
        for (button in mainScope.select("button[onclick*=/coser/]")) {
            if (isChromeNavigationElement(button) || button.closest("article.masonry-item") != null) continue
            val coserId = coserOnclickPathRegex.find(button.attr("onclick"))?.groupValues?.get(1)?.lowercase(Locale.ROOT)
                ?: continue
            val name = HtmlUrlCleaner.cleanText(button.text()).removePrefix("@").trim()
            if (name.isBlank()) continue
            authors.putIfAbsent(
                coserId,
                AuthorRef(id = coserId, name = name, role = "cosplayer", url = "$ORIGIN/coser/$coserId"),
            )
        }
        return authors.values.toList()
    }

    private fun extractAlbumCategories(mainScope: Element): List<TagRef> {
        val cats = LinkedHashMap<String, TagRef>()
        for (anchor in mainScope.select("a[href*=/category/]")) {
            if (isChromeNavigationElement(anchor) || anchor.closest("article.masonry-item") != null) continue
            val uri = GalleryUrlUtils.parseUri(anchor.attr("href")) ?: continue
            val path = uri.rawPath.orEmpty().removeSuffix("/")
            if (!path.startsWith("/category/")) continue
            val rawSlug = path.removePrefix("/category/")
            if (rawSlug.isBlank() || '/' in rawSlug) continue
            val slug = HtmlUrlCleaner.decodeUrlComponent(rawSlug.replace("+", "%2B")).trim()
            if (slug.isBlank()) continue
            val text = HtmlUrlCleaner.cleanText(anchor.text()).trim().ifBlank { slug }
            cats.putIfAbsent(
                slug.lowercase(Locale.ROOT),
                TagRef(
                    slug = slug,
                    label = text,
                    namespace = "category",
                    url = "$ORIGIN/category/${HtmlUrlCleaner.encodePathSegment(slug)}",
                ),
            )
        }
        return cats.values.toList()
    }

    private fun extractAlbumTags(mainScope: Element): List<TagRef> {
        val tags = LinkedHashMap<String, TagRef>()
        for (anchor in mainScope.select("a[href*=/tag/]")) {
            if (isChromeNavigationElement(anchor) || anchor.closest("article.masonry-item") != null) continue
            val uri = GalleryUrlUtils.parseUri(anchor.attr("href")) ?: continue
            val path = uri.rawPath.orEmpty().removeSuffix("/")
            if (!path.startsWith("/tag/")) continue
            val rawSlug = path.removePrefix("/tag/")
            if (rawSlug.isBlank() || '/' in rawSlug) continue
            val slug = HtmlUrlCleaner.decodeUrlComponent(rawSlug.replace("+", "%2B")).trim()
            if (slug.isBlank()) continue
            val label = HtmlUrlCleaner.cleanText(anchor.text()).removePrefix("#").trim().ifBlank { slug }
            tags.putIfAbsent(
                slug.lowercase(Locale.ROOT),
                TagRef(
                    slug = slug,
                    label = label,
                    url = "$ORIGIN/tag/${HtmlUrlCleaner.encodePathSegment(slug)}",
                ),
            )
        }
        return tags.values.toList()
    }

    private fun extractAlbumDate(mainScope: Element): String? {
        val time = mainScope.selectFirst("time") ?: return null
        val datetime = time.attr("datetime").trim()
        if (datetime.isNotBlank()) return datetime.substringBefore('T')
        return HtmlUrlCleaner.cleanText(time.text()).takeIf { it.isNotBlank() }
    }

    private fun extractRelatedAlbums(
        document: Document,
        currentAlbumId: String,
        descriptor: SiteDescriptor,
    ): List<MediaItem> {
        val related = LinkedHashMap<String, MediaItem>()
        for (card in document.select("$CARD_SELECTOR, $FALLBACK_CARD_SELECTOR")) {
            val item = parseCard(card, descriptor) ?: continue
            if (item.id.equals(currentAlbumId, ignoreCase = true)) continue
            related.putIfAbsent(item.id, item)
        }
        return related.values.toList()
    }

    private fun extractAdditionalAlbumPageUrls(document: Document, albumId: String): List<String> {
        val expectedBase = "/album/$albumId"
        val pages = LinkedHashMap<Int, String>()
        for (link in document.select(PAGINATION_LINK_SELECTOR)) {
            val url = GalleryUrlUtils.resolveAbsoluteUrl(link.attr("href"), "$ORIGIN/") ?: continue
            val uri = GalleryUrlUtils.parseUri(url) ?: continue
            if (!uri.scheme.equals("https", ignoreCase = true) ||
                !uri.host.equals(HOST, ignoreCase = true) ||
                (uri.port != -1 && uri.port != 443)
            ) continue
            val path = uri.rawPath.orEmpty().removeSuffix("/")
            val (base, pathPage) = splitTrailingPage(path)
            val queryPage = GalleryUrlUtils.queryParameter(uri, "page")?.toIntOrNull()
            val pageNum = when {
                base.equals(expectedBase, ignoreCase = true) && pathPage != null && pathPage > 1 -> pathPage
                path.equals(expectedBase, ignoreCase = true) && queryPage != null && queryPage > 1 -> queryPage
                else -> null
            } ?: continue
            pages.putIfAbsent(pageNum, url.substringBefore('#'))
        }
        return pages.entries.sortedBy { it.key }.map { it.value }
    }

    private fun parseTotalPages(
        document: Document,
        expectedBasePath: String,
        currentPage: Int,
    ): Int? {
        val maxPage = document.select(PAGINATION_LINK_SELECTOR)
            .mapNotNull { pagerPage(it.attr("href"), expectedBasePath) }
            .maxOrNull()
            ?: return null
        return maxPage.coerceAtLeast(currentPage)
    }

    private fun pagerPage(raw: String, expectedBasePath: String): Int? {
        val url = GalleryUrlUtils.resolveAbsoluteUrl(raw, "$ORIGIN/") ?: return null
        val uri = GalleryUrlUtils.parseUri(url) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !uri.host.equals(HOST, ignoreCase = true) ||
            (uri.port != -1 && uri.port != 443)
        ) return null
        val normalizedExpected = expectedBasePath.removeSuffix("/").ifEmpty { "/" }
        val rawPath = uri.rawPath.orEmpty()
        if (normalizedExpected == "/") {
            return pageNumber(rawPath)
        }
        val normalizedPath = rawPath.removeSuffix("/")
        val (base, pathPage) = splitTrailingPage(normalizedPath)
        if (base.equals(normalizedExpected, ignoreCase = true) && pathPage != null) {
            return pathPage
        }
        if (normalizedPath.equals(normalizedExpected, ignoreCase = true)) {
            return GalleryUrlUtils.queryParameter(uri, "page")?.toIntOrNull()?.takeIf { it > 0 }
        }
        return null
    }

    private fun normalizeAlbumPicUrl(raw: String, albumId: String): PicVariant? {
        val resolved = GalleryUrlUtils.resolveAbsoluteUrl(raw, "https://$MEDIA_HOST/") ?: return null
        val uri = GalleryUrlUtils.parseUri(resolved) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !uri.host.equals(MEDIA_HOST, ignoreCase = true) ||
            uri.rawUserInfo != null ||
            (uri.port != -1 && uri.port != 443)
        ) return null
        val match = picPathRegex.matchEntire(uri.rawPath.orEmpty()) ?: return null
        if (!match.groupValues[1].equals(albumId, ignoreCase = true)) return null
        val imageUuid = match.groupValues[2].lowercase(Locale.ROOT)
        val variant = match.groupValues[3]
        return PicVariant(
            imageUuid = imageUuid,
            variant = variant,
            url = "https://$MEDIA_HOST${uri.rawPath}",
            rank = variantRank(variant),
        )
    }

    private fun coverUrl(raw: String, albumId: String): String? =
        normalizeAlbumPicUrl(raw, albumId)?.url

    private fun extractMediaImageUrl(container: Element): String? {
        val img = container.selectFirst("img") ?: return null
        val raw = img.attr("data-src").ifBlank { img.attr("src") }
        val resolved = GalleryUrlUtils.resolveAbsoluteUrl(raw, "$ORIGIN/") ?: return null
        return resolved.takeIf(::isTrustedMediaUrl)
    }

    private fun isTrustedMediaUrl(raw: String): Boolean {
        val uri = GalleryUrlUtils.parseUri(raw) ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(MEDIA_HOST, ignoreCase = true) &&
            uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443)
    }

    private fun isChromeNavigationElement(element: Element): Boolean =
        element.closest("header, footer, nav") != null

    private fun looksLikeEmptyListing(document: Document): Boolean {
        val main = document.selectFirst("main") ?: return false
        val text = HtmlUrlCleaner.cleanText(main.text()).lowercase(Locale.ROOT)
        return emptyListingHints.any { text.contains(it) }
    }

    private const val MEDIUM_VARIANT_RANK = 20
    private const val ORIGINAL_VARIANT_RANK = 50

    private fun variantRank(variant: String): Int = when (variant.lowercase(Locale.ROOT)) {
        "orig", "original", "raw", "source" -> 60
        "full", "xl", "2xl", "uhd", "4k" -> 50
        "lg", "large", "hd", "high" -> 40
        "md", "medium", "preview" -> 20
        "sm", "small", "thumb", "thumbnail", "xs" -> 10
        else -> 30
    }
}
