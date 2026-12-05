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

/** `/album/{uuid}` detail parsing: images, metadata, related albums and extra content pages. */
internal object CosersloveAlbumParser {

    fun parseAlbumDetailPage(
        document: Document,
        albumId: String,
        canonicalUrl: String,
        descriptor: SiteDescriptor,
    ): ParsedAlbumPage {
        val normalizedAlbumId = albumId.lowercase(Locale.ROOT)
        val mainScope = document.selectFirst("main") ?: document.body()
        val images = CosersloveImageExtractor.extractAlbumImages(document, mainScope, normalizedAlbumId)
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
            ?.let { CosersloveSite.normalizeAlbumPicUrl(it, normalizedAlbumId)?.url }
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
        ).ifBlank { "共 ${pages.size} 张高清写真" }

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
        return ParsedAlbumPage(
            detail = detail,
            extraPageUrls = extractAdditionalAlbumPageUrls(document, normalizedAlbumId),
        )
    }

    fun extractAlbumImagesFromPage(document: Document, albumId: String): List<ParsedAlbumImage> {
        val mainScope = document.selectFirst("main") ?: document.body()
        return CosersloveImageExtractor.extractAlbumImages(document, mainScope, albumId.lowercase(Locale.ROOT))
    }

    private fun extractAlbumTitle(document: Document, mainScope: Element): String {
        val h1 = HtmlUrlCleaner.cleanText(mainScope.selectFirst("h1")?.text().orEmpty())
        if (h1.isNotBlank()) return stripTitleSuffix(h1)
        val og = HtmlUrlCleaner.cleanText(document.selectFirst("meta[property=og:title]")?.attr("content").orEmpty())
        if (og.isNotBlank()) return stripTitleSuffix(og)
        return stripTitleSuffix(HtmlUrlCleaner.cleanText(document.title()))
    }

    private fun stripTitleSuffix(raw: String): String =
        CosersloveSite.titleSuffixRegex.replace(raw.trim(), "").trim()

    private fun extractAlbumAuthors(mainScope: Element): List<AuthorRef> {
        val authors = LinkedHashMap<String, AuthorRef>()
        for (anchor in mainScope.select("a[href*=/coser/]")) {
            if (CosersloveSite.isChromeNavigationElement(anchor) || anchor.closest("article.masonry-item") != null) continue
            val coserId = coserId(anchor.attr("href")) ?: continue
            val name = HtmlUrlCleaner.cleanText(anchor.text()).removePrefix("@").trim()
            if (name.isNotBlank()) authors.putIfAbsent(coserId, author(coserId, name))
        }
        for (button in mainScope.select("button[onclick*=/coser/]")) {
            if (CosersloveSite.isChromeNavigationElement(button) || button.closest("article.masonry-item") != null) continue
            val coserId = coserId(button.attr("onclick")) ?: continue
            val name = HtmlUrlCleaner.cleanText(button.text()).removePrefix("@").trim()
            if (name.isNotBlank()) authors.putIfAbsent(coserId, author(coserId, name))
        }
        return authors.values.toList()
    }

    private fun coserId(raw: String): String? =
        CosersloveSite.coserOnclickPathRegex.find(raw)?.groupValues?.get(1)?.lowercase(Locale.ROOT)

    private fun author(coserId: String, name: String) = AuthorRef(
        id = coserId,
        name = name,
        role = "cosplayer",
        url = "${CosersloveSite.ORIGIN}/coser/$coserId",
    )

    private fun extractAlbumCategories(mainScope: Element): List<TagRef> =
        extractSlugTags(mainScope, pathPrefix = "/category/", namespace = "category", stripHash = false)

    private fun extractAlbumTags(mainScope: Element): List<TagRef> =
        extractSlugTags(mainScope, pathPrefix = "/tag/", namespace = "", stripHash = true)

    private fun extractSlugTags(
        mainScope: Element,
        pathPrefix: String,
        namespace: String,
        stripHash: Boolean,
    ): List<TagRef> {
        val tags = LinkedHashMap<String, TagRef>()
        for (anchor in mainScope.select("a[href*=$pathPrefix]")) {
            if (CosersloveSite.isChromeNavigationElement(anchor) || anchor.closest("article.masonry-item") != null) continue
            val uri = GalleryUrlUtils.parseUri(anchor.attr("href")) ?: continue
            val path = uri.rawPath.orEmpty().removeSuffix("/")
            if (!path.startsWith(pathPrefix)) continue
            val rawSlug = path.removePrefix(pathPrefix)
            if (rawSlug.isBlank() || '/' in rawSlug) continue
            val slug = HtmlUrlCleaner.decodeUrlComponent(rawSlug.replace("+", "%2B")).trim()
            if (slug.isBlank()) continue
            var label = HtmlUrlCleaner.cleanText(anchor.text()).trim()
            if (stripHash) label = label.removePrefix("#").trim()
            tags.putIfAbsent(
                slug.lowercase(Locale.ROOT),
                TagRef(
                    slug = slug,
                    label = label.ifBlank { slug },
                    namespace = namespace,
                    url = "${CosersloveSite.ORIGIN}$pathPrefix${HtmlUrlCleaner.encodePathSegment(slug)}",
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
        for (card in document.select("${CosersloveSite.CARD_SELECTOR}, ${CosersloveSite.FALLBACK_CARD_SELECTOR}")) {
            val item = CosersloveListingParser.parseCard(card, descriptor) ?: continue
            if (item.id.equals(currentAlbumId, ignoreCase = true)) continue
            related.putIfAbsent(item.id, item)
        }
        return related.values.toList()
    }

    /**
     * Collects reader pagination targets from BOTH the live markup (`aria-label="… page"` anchors
     * pointing at `/album/{uuid}/N`) and the legacy numbered listing pager (`/album/{uuid}/page/N`,
     * `?page=N`). Page numbers above [MAX] guard against pathological markup.
     */
    fun extractAdditionalAlbumPageUrls(document: Document, albumId: String): Map<Int, String> {
        val expectedBase = "/album/$albumId"
        val pages = LinkedHashMap<Int, String>()
        fun record(pageNum: Int, url: String) {
            if (pageNum in 2..MAX_READER_PAGES) pages.putIfAbsent(pageNum, url.substringBefore('#'))
        }
        for (link in document.select("a[href]")) {
            val label = link.attr("aria-label").lowercase(Locale.ROOT)
            val isReaderNav = label.endsWith("page") || label.endsWith("页")
            val rawHref = link.attr("href") ?: continue
            val uri = GalleryUrlUtils.parseUri(link.absUrl("href").ifBlank { rawHref }) ?: continue
            if (isReaderNav && rawHref.startsWith('/')) {
                CosersloveSite.parseAlbumReaderPage(uri.rawPath.orEmpty())?.let { (id, page) ->
                    if (id.equals(albumId, ignoreCase = true)) record(page, "${CosersloveSite.ORIGIN}${uri.rawPath}")
                    continue
                }
            }
            if (!uri.scheme.equals("https", ignoreCase = true) ||
                !uri.host.equals(CosersloveSite.HOST, ignoreCase = true) ||
                uri.rawUserInfo != null ||
                (uri.port != -1 && uri.port != 443)
            ) continue
            val path = uri.rawPath.orEmpty().removeSuffix("/")
            val (base, pathPage) = CosersloveSite.splitTrailingPage(path)
            val queryPage = GalleryUrlUtils.queryParameter(uri, "page")?.toIntOrNull()
            when {
                base.equals(expectedBase, ignoreCase = true) && pathPage != null && pathPage > 1 ->
                    record(pathPage, url = link.absUrl("href"))
                path.equals(expectedBase, ignoreCase = true) && queryPage != null && queryPage > 1 ->
                    record(queryPage, url = link.absUrl("href"))
            }
        }
        return pages
    }

    private const val MAX_READER_PAGES = 400
}
