package com.raven.app.sites.gallery

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.JsExtractor
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

internal data class ExtractedImages(
    val images: List<String>,
    val thumbs: List<String?>,
)

/**
 * Detail-page image, metadata, date, related-gallery, and comment parsing for [WordPressPhotoEngine].
 */
internal class WordPressPhotoDetailParser(
    private val config: PhotoSiteConfig,
    private val routes: WordPressPhotoRoutes,
) {
    private val descriptor get() = config.descriptor

    fun extractContentPageCount(doc: Document): Int = when (val spec = config.imageSpec) {
        is ImageExtractionSpec.DomImages -> {
            if (spec.contentPageLinkSelector.isBlank()) {
                1
            } else {
                val nodes = doc.select(spec.contentPageLinkSelector)
                val maxNumeric = nodes.mapNotNull { el ->
                    el.text().trim().replace(",", "").toIntOrNull()
                        ?: el.selectFirst("a")?.text()?.trim()?.replace(",", "")?.toIntOrNull()
                }.filter { it > 0 }.maxOrNull()
                if (maxNumeric != null) {
                    maxNumeric
                } else {
                    val distinctKeys = nodes.mapNotNull { el ->
                        val href = el.selectFirst("a")?.attr("href")?.trim()?.ifBlank { null }
                            ?: el.attr("href").trim().ifBlank { null }
                        href ?: el.text().trim().ifBlank { null }
                    }.toSet()
                    distinctKeys.size.coerceAtLeast(1)
                }
            }
        }
        is ImageExtractionSpec.NextJsRscUuidPayload -> 1
    }

    fun extractImages(doc: Document): List<String> = extractImagesWithThumbs(doc).images

    fun extractImagesWithThumbs(doc: Document): ExtractedImages = when (val spec = config.imageSpec) {
        is ImageExtractionSpec.DomImages -> extractDomImages(doc, spec)
        is ImageExtractionSpec.NextJsRscUuidPayload -> {
            val urls = extractRscUuidImages(doc, spec.cdnPrefix)
            ExtractedImages(images = urls, thumbs = List(urls.size) { null })
        }
    }

    private fun extractDomImages(doc: Document, spec: ImageExtractionSpec.DomImages): ExtractedImages {
        val baseUrl = doc.location().ifBlank { descriptor.baseUrl }
        val container = if (spec.strictPrimaryContainer && spec.containerSelectors.isNotEmpty()) {
            doc.selectFirst(spec.containerSelectors.first())
        } else {
            spec.containerSelectors.firstNotNullOfOrNull { doc.selectFirst(it) }
        } ?: return ExtractedImages(emptyList(), emptyList())

        // Work on a lightweight clone when stripping excluded zones so the caller's Document is never mutated.
        val scoped = container.clone()
        for (excludeSelector in spec.excludedContainerSelectors) {
            scoped.select(excludeSelector).remove()
        }

        val seen = LinkedHashSet<String>()
        val images = ArrayList<String>()
        val thumbs = ArrayList<String?>()

        for (el in scoped.select(spec.imageSelector)) {
            val candidates = GalleryUrlUtils.extractGalleryImageCandidates(
                element = el,
                baseUrl = baseUrl,
                preferAnchorHref = spec.preferAnchorHref,
                allowedUrlSubstrings = spec.allowedUrlSubstrings,
            )
            val chosen = candidates.firstOrNull { candidate ->
                isAcceptedGalleryImage(candidate, spec.allowedUrlSubstrings)
            } ?: continue

            if (seen.add(chosen)) {
                images += chosen
                val imgEl = if (el.tagName().equals("img", ignoreCase = true)) el else el.selectFirst("img")
                val thumb = imgEl?.let { GalleryUrlUtils.extractImgElementUrl(it, baseUrl) }
                    ?.takeIf { it != chosen && isAcceptedGalleryImage(it, spec.allowedUrlSubstrings) }
                thumbs += thumb
            }
        }
        return ExtractedImages(images, thumbs)
    }

    private fun isAcceptedGalleryImage(url: String, allowedSubstrings: Set<String>): Boolean {
        if (!GalleryUrlUtils.isSafeHttps(url)) return false
        if (GalleryUrlUtils.isLikelyAdOrIconUrl(url)) return false
        if (allowedSubstrings.isEmpty()) return true
        return allowedSubstrings.any { url.contains(it, ignoreCase = true) }
    }

    private fun extractRscUuidImages(doc: Document, cdnPrefix: String): List<String> {
        val rawHtml = doc.outerHtml()
        val unescapedRsc = JsExtractor.extractNextRscFlightChunks(rawHtml)

        val matchedArrays = ArrayList<String>()
        if (unescapedRsc.isNotEmpty()) {
            IMAGES_JSON_ARRAY_REGEX.findAll(unescapedRsc).forEach { matchedArrays += it.groupValues[1] }
        }
        if (matchedArrays.isEmpty()) {
            ESCAPED_IMAGES_ARRAY_REGEX.findAll(rawHtml).forEach { matchedArrays += it.groupValues[1] }
        }
        if (matchedArrays.isEmpty()) {
            IMAGES_JSON_ARRAY_REGEX.findAll(rawHtml).forEach { matchedArrays += it.groupValues[1] }
        }

        val uuids = if (matchedArrays.isNotEmpty()) {
            matchedArrays.flatMap { segment ->
                UUID_REGEX.findAll(segment).map { it.value.lowercase(Locale.ROOT) }.toList()
            }
        } else {
            GALLERY_EPIC_IMAGE_URL_REGEX.findAll(rawHtml).map { it.groupValues[1].lowercase(Locale.ROOT) }.toList()
        }

        return uuids.distinct().map { "$cdnPrefix$it" }
    }

    fun extractDetailTitle(doc: Document): String {
        val spec = config.metadataSpec
        if (spec.preferH1Title) {
            val h1 = GalleryUrlUtils.cleanHtmlText(doc.selectFirst("h1")?.text().orEmpty())
            if (h1.isNotBlank()) return h1
        }
        val ogTitle = doc.selectFirst("meta[property=og:title]")?.attr("content").orEmpty()
        val raw = GalleryUrlUtils.cleanHtmlText(ogTitle.ifBlank { doc.title() })
        val stripped = when {
            spec.titleSuffixRegex != null -> raw.replace(spec.titleSuffixRegex, "").trim()
            else -> raw.replace(GENERIC_TITLE_SUFFIX_REGEX, "").trim()
        }
        return stripped.ifBlank { raw }.ifBlank { "未命名写真集" }
    }

    fun extractDetailCover(doc: Document, images: List<String>): String {
        val og = doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty().trim()
            .takeIf { GalleryUrlUtils.isSafeHttps(it) && !GalleryUrlUtils.isLikelyAdOrIconUrl(it) }
        if (config.metadataSpec.preferOgImageCover && og != null) {
            return og
        }
        return images.firstOrNull() ?: og.orEmpty()
    }

    fun extractDetailDate(doc: Document, canonicalUrl: String = doc.location()): String {
        config.metadataSpec.dateExtractor?.invoke(doc, canonicalUrl)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { return it }

        val timeAttr = doc.selectFirst("time.published[datetime], time[datetime]")
            ?.attr("datetime")
            ?.trim()
            ?.take(10)
            .orEmpty()
        if (timeAttr.isNotEmpty()) return timeAttr

        val metaPublished = doc.selectFirst("meta[property=article:published_time], meta[name=pubdate]")
            ?.attr("content")
            ?.trim()
            ?.take(10)
            .orEmpty()
        if (metaPublished.isNotEmpty()) return metaPublished

        return WordPressPhotoCardParser.extractDatedUrlDate(canonicalUrl).orEmpty()
    }

    fun extractDetailAspectRatio(doc: Document): Float? {
        config.metadataSpec.defaultAspectRatio?.let { return it }
        val spec = config.imageSpec
        if (spec is ImageExtractionSpec.DomImages) {
            val firstImg = spec.containerSelectors.firstNotNullOfOrNull { doc.selectFirst(it) }?.selectFirst("img")
            GalleryUrlUtils.extractAspectRatio(firstImg)?.let { return it }
        }
        return config.cardSpec.defaultAspectRatio
    }

    fun extractDetailMetadata(doc: Document): ExtractedGalleryMetadata {
        val baseUrl = doc.location().ifBlank { descriptor.baseUrl }
        config.metadataSpec.customMetadataExtractor?.let { return it(doc, baseUrl) }
        return extractStandardWordPressMetadata(doc, baseUrl)
    }

    fun extractDetailRelated(doc: Document, canonicalUrl: String): List<MediaItem> {
        val extractor = config.metadataSpec.relatedExtractor ?: return emptyList()
        val baseUrl = doc.location().ifBlank { descriptor.baseUrl }
        val selfId = routes.extractPostId(canonicalUrl)
        return extractor(doc, baseUrl, canonicalUrl)
            .filter { item ->
                item.url != canonicalUrl && (selfId == null || item.id != selfId)
            }
            .distinctBy { it.id }
            .take(MAX_RELATED_ITEMS)
    }

    fun extractDetailComments(doc: Document): List<CommentItem> {
        config.metadataSpec.commentsExtractor?.let { return it(doc).take(MAX_COMMENTS) }
        return extractStandardWordPressComments(doc)
    }

    private fun extractStandardWordPressMetadata(doc: Document, baseUrl: String): ExtractedGalleryMetadata {
        val root = (doc.selectFirst("article") ?: doc.selectFirst("main") ?: doc.body()).clone()
        for (exclude in ImageExtractionSpec.DEFAULT_EXCLUDED_CONTAINERS) {
            root.select(exclude).remove()
        }

        val categories = root.select(
            "a[rel~=\"category\"], .cat-links a[href], .entry-categories a[href], .post-categories a[href], a[href*=\"/category/\"]",
        ).mapNotNull { anchor -> toTagRef(anchor, baseUrl, "category") }.distinctBy { it.slug.lowercase() }

        val tags = root.select(
            "a[rel=\"tag\"], .tags-links a[href], .entry-tags a[href], .post-tags a[href], a[href*=\"/tag/\"]",
        ).mapNotNull { anchor -> toTagRef(anchor, baseUrl, "tag") }
            .filter { tag -> categories.none { it.slug.equals(tag.slug, ignoreCase = true) && it.url == tag.url } }
            .distinctBy { it.slug.lowercase() }

        val authors = root.select(
            "a[rel=\"author\"], .author a[href], .byline a[href]",
        ).mapNotNull { anchor ->
            val name = GalleryUrlUtils.cleanHtmlText(anchor.text())
            if (name.isBlank()) return@mapNotNull null
            val href = GalleryUrlUtils.resolveAbsoluteUrl(anchor.absUrl("href").ifBlank { anchor.attr("href") }, baseUrl).orEmpty()
            val id = slugFromUrlOrText(href, name)
            AuthorRef(id = id, name = name, role = "author", url = href)
        }.distinctBy { it.id.lowercase() }

        val fileSize = FILE_SIZE_REGEX.find(doc.title())?.value

        return ExtractedGalleryMetadata(
            tags = tags,
            authors = authors,
            categories = categories,
            fileSizeLabel = fileSize,
        )
    }

    private fun extractStandardWordPressComments(doc: Document): List<CommentItem> {
        val baseUrl = doc.location().ifBlank { descriptor.baseUrl }
        val commentNodes = doc.select("ol.comment-list li.comment, #comments ol li.comment, .comments-area li.comment")
        if (commentNodes.isEmpty()) return emptyList()

        val result = ArrayList<CommentItem>()
        val seenIds = HashSet<String>()
        for (node in commentNodes) {
            if (result.size >= MAX_COMMENTS) break
            // Avoid double-parsing nested replies captured by an outer li.comment by reading direct article/.comment-body first.
            val bodyRoot = node.children().firstOrNull {
                it.tagName().equals("article", ignoreCase = true) || it.hasClass("comment-body")
            } ?: node
            val bodyText = bodyRoot.selectFirst(".comment-content")
                ?.let { GalleryUrlUtils.cleanHtmlText(it.text()) }
                .orEmpty()
            if (bodyText.isBlank()) continue

            val author = bodyRoot.selectFirst(".comment-author .fn, .comment-author b, .comment-author cite, .comment-author a")
                ?.let { GalleryUrlUtils.cleanHtmlText(it.text()) }
                ?.ifBlank { "匿名" }
                ?: "匿名"
            val timestamp = bodyRoot.selectFirst(".comment-metadata time, .comment-meta time, time")
                ?.let { el ->
                    el.attr("datetime").trim().take(16).replace('T', ' ').ifBlank {
                        GalleryUrlUtils.cleanHtmlText(el.text())
                    }
                }
                .orEmpty()
            val rawId = node.id().removePrefix("comment-").removePrefix("li-comment-").trim()
                .ifBlank { "${author.hashCode()}-${bodyText.hashCode()}" }
            if (!seenIds.add(rawId)) continue

            val avatarUrl = bodyRoot.selectFirst(".comment-author img")
                ?.let { GalleryUrlUtils.extractImgElementUrl(it, baseUrl) }
                .orEmpty()

            result += CommentItem(
                id = rawId,
                author = author,
                body = bodyText,
                timestampLabel = timestamp,
                avatarUrl = avatarUrl,
            )
        }
        return result
    }

    private fun toTagRef(anchor: Element, baseUrl: String, namespace: String): TagRef? {
        val label = GalleryUrlUtils.cleanHtmlText(anchor.text())
        if (label.isBlank()) return null
        val href = GalleryUrlUtils.resolveAbsoluteUrl(anchor.absUrl("href").ifBlank { anchor.attr("href") }, baseUrl).orEmpty()
        val slug = slugFromUrlOrText(href, label)
        return TagRef(slug = slug, label = label, namespace = namespace, url = href)
    }

    private fun slugFromUrlOrText(url: String, fallback: String): String {
        val lastSeg = GalleryUrlUtils.parseUri(url)?.let { GalleryUrlUtils.pathSegments(it).lastOrNull() }
        return lastSeg?.takeIf { it.isNotBlank() } ?: fallback.lowercase(Locale.ROOT).replace(WHITESPACE_REGEX, "-")
    }

    fun defaultDescription(totalImages: Int, contentPages: Int): String =
        if (contentPages > 1) "共 $totalImages 张 · $contentPages 个内容分页" else "共 $totalImages 张"

    companion object {
        private const val MAX_RELATED_ITEMS = 24
        private const val MAX_COMMENTS = 100

        private val GENERIC_TITLE_SUFFIX_REGEX = Regex("\\s*[-|–—]\\s*[^-|–—]*$")
        internal val FILE_SIZE_REGEX = Regex("\\b\\d+(?:\\.\\d+)?\\s*(?:MB|GB)\\b", RegexOption.IGNORE_CASE)

        private val IMAGES_JSON_ARRAY_REGEX = Regex("\"images\"\\s*:\\s*\\[(.*?)\\]", RegexOption.DOT_MATCHES_ALL)
        private val ESCAPED_IMAGES_ARRAY_REGEX = Regex("\\\\\"images\\\\\"\\s*:\\s*\\[(.*?)\\]", RegexOption.DOT_MATCHES_ALL)
        private val UUID_REGEX = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}", RegexOption.IGNORE_CASE)
        private val GALLERY_EPIC_IMAGE_URL_REGEX = Regex(
            """https?://static\.galleryepic\.xyz/image/([a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12})""",
            RegexOption.IGNORE_CASE,
        )
        private val WHITESPACE_REGEX = Regex("\\s+")
    }
}
