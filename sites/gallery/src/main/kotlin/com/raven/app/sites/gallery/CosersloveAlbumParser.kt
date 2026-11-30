package com.raven.app.sites.gallery

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

/**
 * Album detail and image extraction helpers split out from [CosersloveParser] to keep
 * parser responsibilities modular while sharing all ICU-safe regexes from [CosersloveParser].
 */
internal object CosersloveAlbumParser {
    private const val MEDIUM_VARIANT_RANK = 20
    private const val ORIGINAL_VARIANT_RANK = 50

    fun parseAlbumDetailPage(
        document: Document,
        albumId: String,
        canonicalUrl: String,
        descriptor: SiteDescriptor,
    ): CosersloveParser.ParsedAlbumPage {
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
            ?.let { CosersloveParser.normalizeAlbumPicUrl(it, normalizedAlbumId)?.url }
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
        return CosersloveParser.ParsedAlbumPage(detail = detail, extraPageUrls = extraPageUrls)
    }

    fun extractAlbumImagesFromPage(
        document: Document,
        albumId: String,
    ): List<CosersloveParser.ParsedAlbumImage> {
        val mainScope = document.selectFirst("main") ?: document.body()
        return extractAlbumImages(document, mainScope, albumId.lowercase(Locale.ROOT))
    }

    private fun extractAlbumImages(
        document: Document,
        mainScope: Element,
        albumId: String,
    ): List<CosersloveParser.ParsedAlbumImage> {
        val grouped = LinkedHashMap<String, MutableList<CosersloveParser.PicVariant>>()

        fun recordCandidate(rawUrl: String?) {
            if (rawUrl.isNullOrBlank()) return
            val pic = CosersloveParser.normalizeAlbumPicUrl(rawUrl, albumId) ?: return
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
        val fallback = LinkedHashMap<String, CosersloveParser.ParsedAlbumImage>()
        for (img in mainScope.select("img")) {
            if (CosersloveParser.isChromeNavigationElement(img)) continue
            val parentAlbumHref = img.closest("a[href*=/album/]")?.attr("href")
            if (parentAlbumHref != null) {
                val linkedAlbumId = GalleryUrlUtils.parseUri(parentAlbumHref)
                    ?.rawPath
                    ?.let(CosersloveParser::extractAlbumIdFromPath)
                if (linkedAlbumId != null && linkedAlbumId != albumId) continue
            }
            val candidates = GalleryUrlUtils.extractGalleryImageCandidates(
                element = img,
                baseUrl = "${CosersloveParser.ORIGIN}/",
                preferAnchorHref = true,
                allowedUrlSubstrings = setOf(CosersloveParser.MEDIA_HOST),
            ).filter(CosersloveParser::isTrustedMediaUrl)
            val best = candidates.firstOrNull() ?: continue
            val thumb = candidates.lastOrNull()?.takeIf { it != best }
            fallback.putIfAbsent(
                best,
                CosersloveParser.ParsedAlbumImage(
                    imageUuid = best,
                    imageUrl = best,
                    thumbUrl = thumb,
                    originalImageUrl = null,
                ),
            )
        }
        return fallback.values.toList()
    }

    private fun buildParsedAlbumImage(
        variants: List<CosersloveParser.PicVariant>,
    ): CosersloveParser.ParsedAlbumImage {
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
        return CosersloveParser.ParsedAlbumImage(
            imageUuid = standard.imageUuid,
            imageUrl = standard.url,
            thumbUrl = thumb?.url,
            originalImageUrl = original?.url?.takeIf { it != standard.url || original.rank >= ORIGINAL_VARIANT_RANK },
        )
    }

    private fun extractPicUrlsFromRawText(raw: String, albumId: String): List<String> {
        val unescaped = raw.replace("\\/", "/")
        val matches = mutableListOf<String>()
        for (match in CosersloveParser.picUrlInTextRegex.findAll(unescaped)) {
            if (match.groupValues[2].equals(albumId, ignoreCase = true)) {
                matches += "https://${CosersloveParser.MEDIA_HOST}${match.groupValues[1]}"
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
        CosersloveParser.titleSuffixRegex.replace(raw.trim(), "").trim()

    private fun extractAlbumAuthors(mainScope: Element): List<AuthorRef> {
        val authors = LinkedHashMap<String, AuthorRef>()
        for (anchor in mainScope.select("a[href*=/coser/]")) {
            if (CosersloveParser.isChromeNavigationElement(anchor) || anchor.closest("article.masonry-item") != null) continue
            val coserId = CosersloveParser.coserOnclickPathRegex.find(anchor.attr("href"))
                ?.groupValues?.get(1)?.lowercase(Locale.ROOT)
                ?: continue
            val name = HtmlUrlCleaner.cleanText(anchor.text()).removePrefix("@").trim()
            if (name.isBlank()) continue
            authors.putIfAbsent(
                coserId,
                AuthorRef(id = coserId, name = name, role = "cosplayer", url = "${CosersloveParser.ORIGIN}/coser/$coserId"),
            )
        }
        for (button in mainScope.select("button[onclick*=/coser/]")) {
            if (CosersloveParser.isChromeNavigationElement(button) || button.closest("article.masonry-item") != null) continue
            val coserId = CosersloveParser.coserOnclickPathRegex.find(button.attr("onclick"))
                ?.groupValues?.get(1)?.lowercase(Locale.ROOT)
                ?: continue
            val name = HtmlUrlCleaner.cleanText(button.text()).removePrefix("@").trim()
            if (name.isBlank()) continue
            authors.putIfAbsent(
                coserId,
                AuthorRef(id = coserId, name = name, role = "cosplayer", url = "${CosersloveParser.ORIGIN}/coser/$coserId"),
            )
        }
        return authors.values.toList()
    }

    private fun extractAlbumCategories(mainScope: Element): List<TagRef> {
        val cats = LinkedHashMap<String, TagRef>()
        for (anchor in mainScope.select("a[href*=/category/]")) {
            if (CosersloveParser.isChromeNavigationElement(anchor) || anchor.closest("article.masonry-item") != null) continue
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
                    url = "${CosersloveParser.ORIGIN}/category/${HtmlUrlCleaner.encodePathSegment(slug)}",
                ),
            )
        }
        return cats.values.toList()
    }

    private fun extractAlbumTags(mainScope: Element): List<TagRef> {
        val tags = LinkedHashMap<String, TagRef>()
        for (anchor in mainScope.select("a[href*=/tag/]")) {
            if (CosersloveParser.isChromeNavigationElement(anchor) || anchor.closest("article.masonry-item") != null) continue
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
                    url = "${CosersloveParser.ORIGIN}/tag/${HtmlUrlCleaner.encodePathSegment(slug)}",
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
        for (card in document.select("${CosersloveParser.CARD_SELECTOR}, ${CosersloveParser.FALLBACK_CARD_SELECTOR}")) {
            val item = CosersloveParser.parseCard(card, descriptor) ?: continue
            if (item.id.equals(currentAlbumId, ignoreCase = true)) continue
            related.putIfAbsent(item.id, item)
        }
        return related.values.toList()
    }

    private fun extractAdditionalAlbumPageUrls(document: Document, albumId: String): List<String> {
        val expectedBase = "/album/$albumId"
        val pages = LinkedHashMap<Int, String>()
        for (link in document.select(CosersloveParser.PAGINATION_LINK_SELECTOR)) {
            val url = GalleryUrlUtils.resolveAbsoluteUrl(link.attr("href"), "${CosersloveParser.ORIGIN}/") ?: continue
            val uri = GalleryUrlUtils.parseUri(url) ?: continue
            if (!uri.scheme.equals("https", ignoreCase = true) ||
                !uri.host.equals(CosersloveParser.HOST, ignoreCase = true) ||
                (uri.port != -1 && uri.port != 443)
            ) continue
            val path = uri.rawPath.orEmpty().removeSuffix("/")
            val (base, pathPage) = CosersloveParser.splitTrailingPage(path)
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
}
