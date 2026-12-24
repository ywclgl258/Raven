package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteId
import org.jsoup.nodes.Document

internal data class ExtractedImages(
    val images: List<String>,
    val thumbs: List<String?>,
    val originals: Set<String> = emptySet(),
)

/**
 * Detail-page image, metadata, date, related-gallery, and comment parsing for [WordPressPhotoEngine].
 */
internal class WordPressPhotoDetailParser(
    private val config: PhotoSiteConfig,
    private val routes: WordPressPhotoRoutes,
) {
    private val descriptor get() = config.descriptor

    /** Later content pages only need media and their page marker, never metadata from a second DOM. */
    internal fun rustImages(page: GalleryHttpPage, indexedPage: Int? = null): ExtractedImages? {
        if (!RustParsers.available) return null
        val spec = config.imageSpec as? ImageExtractionSpec.DomImages ?: return null
        val mode = if (descriptor.id == SiteId.FOAMGIRL) 1 else 0
        val parsed = page.rustImageNodes(spec, mode, indexedPage != null) ?: return null
        if (indexedPage != null && parsed.current != indexedPage) return null
        return readImages(spec, parsed)
    }

    internal fun readImages(spec: ImageExtractionSpec.DomImages, parsed: GalleryMediaDocument): ExtractedImages? {
        val groups = parsed.nodes.map { node ->
            val anchor = node.anchor?.takeIf {
                spec.preferAnchorHref && GalleryUrlUtils.isLikelyImageHref(it, spec.allowedUrlSubstrings)
            }
            if (anchor == null) node.sources else listOf(anchor) + node.sources
        }
        val choices = selectImages(groups, spec.allowedUrlSubstrings)
        val originals = mutableSetOf<String>()
        val thumbs = mutableListOf<String?>()
        val images = choices.indices.mapNotNull { index ->
            val chosen = groups[index].getOrNull(choices[index]) ?: return@mapNotNull null
            val node = parsed.nodes[index]
            if (node.original && node.anchor == chosen) originals += chosen
            thumbs += node.sources.firstOrNull { !GalleryUrlUtils.isLikelyAdOrIconUrl(it) }
                ?.takeIf { it != chosen && isAcceptedGalleryImage(it, spec.allowedUrlSubstrings) }
            chosen
        }
        return if (images.isEmpty()) null else ExtractedImages(images, thumbs, originals)
    }

    fun extractContentPageCount(doc: Document): Int = when (val spec = config.imageSpec) {
        is ImageExtractionSpec.DomImages -> {
            if (spec.contentPageLinkSelector.isBlank()) {
                1
            } else {
                val nodes = doc.select(spec.contentPageLinkSelector)
                checkNotNull(RustParsers.request(215, {
                    int(nodes.size)
                    nodes.forEach { node ->
                        val anchor = node.selectFirst("a")
                        text(node.text())
                        text(anchor?.text().orEmpty())
                        text(anchor?.attr("href").orEmpty())
                        text(node.attr("href"))
                    }
                }) { int().also { require(it > 0) } }) { "Rust op 215 unavailable" }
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

        val images = ArrayList<String>()
        val thumbs = ArrayList<String?>()
        val originals = mutableSetOf<String>()

        val elements = scoped.select(spec.imageSelector)
        val groups = elements.map { el ->
            GalleryUrlUtils.extractGalleryImageCandidates(
                element = el,
                baseUrl = baseUrl,
                preferAnchorHref = spec.preferAnchorHref,
                allowedUrlSubstrings = spec.allowedUrlSubstrings,
            )
        }
        val selected = selectImages(groups, spec.allowedUrlSubstrings)
        for ((index, choice) in selected.withIndex()) {
            if (choice < 0) continue
            val chosen = groups[index][choice]
            val el = elements[index]
            images += chosen
            val anchor = spec.originalAnchorSelector?.let { el.closest(it) }
            if (anchor?.absUrl("href") == chosen) originals += chosen
            val imgEl = if (el.tagName().equals("img", ignoreCase = true)) el else el.selectFirst("img")
            thumbs += imgEl?.let { GalleryUrlUtils.extractImgElementUrl(it, baseUrl) }
                ?.takeIf { it != chosen && isAcceptedGalleryImage(it, spec.allowedUrlSubstrings) }
        }
        return ExtractedImages(images, thumbs, originals)
    }

    /** Select one image per DOM node. Only previously authorized candidates can be selected. */
    private fun selectImages(groups: List<List<String>>, allowed: Set<String>): IntArray {
        val blocked = GalleryImageExtraction.nonContentHosts
        val headerBytes = 12L + (allowed.toList() + blocked).sumOf { 4L + 3L * it.length }
        val choices = IntArray(groups.size)
        val seen = hashSetOf<String>()
        var first = 0
        while (first < groups.size) {
            var budget = (2 shl 20) - headerBytes
            var end = first
            while (end < groups.size) {
                // Each authorized URL carries its host and raw path. All three strings
                // fit within three UTF-8 bytes per UTF-16 unit each.
                val bytes = 4L + groups[end].sumOf { 12L + 9L * it.length }
                if (bytes > budget) break
                budget -= bytes
                end++
            }
            require(end > first) { "Image candidates exceed JNI capacity" }
            val batch = selectBatch(groups.subList(first, end), allowed)
            batch.forEachIndexed { index, choice ->
                val row = first + index
                // A duplicate across batches suppresses the node, including its thumbnails.
                choices[row] = if (choice >= 0 && seen.add(groups[row][choice])) choice else -1
            }
            first = end
        }
        return choices
    }

    private fun selectBatch(groups: List<List<String>>, allowed: Set<String>): IntArray =
        checkNotNull(RustParsers.request(218, {
            strings(allowed)
            strings(GalleryImageExtraction.nonContentHosts)
            int(groups.size)
            groups.forEach { candidates ->
                int(candidates.size)
                candidates.forEach { url ->
                    val uri = GalleryUrlUtils.parseUri(url)
                    if (uri == null || !uri.scheme.equals("https", ignoreCase = true) ||
                        uri.host.isNullOrBlank() || !uri.rawUserInfo.isNullOrEmpty() || !config.allowsMedia(url)
                    ) {
                        text("")
                    } else {
                        text(url)
                        text(uri.host)
                        text(uri.rawPath.orEmpty())
                    }
                }
            }
        }) {
            IntArray(groups.size) { index ->
                int().also { require(it == -1 || it in groups[index].indices) }
            }
        }) { "Rust op 218 unavailable" }

    private fun isAcceptedGalleryImage(url: String, allowedSubstrings: Set<String>): Boolean {
        if (!GalleryUrlUtils.isSafeHttps(url) || !config.allowsMedia(url)) return false
        if (GalleryUrlUtils.isLikelyAdOrIconUrl(url)) return false
        if (allowedSubstrings.isEmpty()) return true
        return allowedSubstrings.any { url.contains(it, ignoreCase = true) }
    }

    private fun extractRscUuidImages(doc: Document, cdnPrefix: String): List<String> =
        RscUuidImageExtractor.extract(doc, cdnPrefix)

    fun extractDetailTitle(doc: Document): String = extractDetailTitle(
        doc.title(),
        doc.selectFirst("h1")?.text().orEmpty(),
        doc.selectFirst("meta[property=og:title]")?.attr("content").orEmpty(),
    )

    internal fun extractDetailTitle(title: String, heading: String, ogTitle: String): String {
        val spec = config.metadataSpec
        if (spec.preferH1Title) {
            val h1 = GalleryUrlUtils.cleanHtmlText(heading)
            if (h1.isNotBlank()) return h1
        }
        val raw = GalleryUrlUtils.cleanHtmlText(ogTitle.ifBlank { title })
        val stripped = when {
            spec.titleSuffixRegex != null -> raw.replace(spec.titleSuffixRegex, "").trim()
            else -> raw.replace(GENERIC_TITLE_SUFFIX_REGEX, "").trim()
        }
        return stripped.ifBlank { raw }.ifBlank { "未命名写真集" }
    }

    fun extractDetailCover(doc: Document, images: List<String>): String =
        extractDetailCover(doc.selectFirst("meta[property=og:image]")?.attr("content").orEmpty(), images)

    internal fun extractDetailCover(raw: String, images: List<String>): String {
        val og = raw.trim()
            .takeIf { GalleryUrlUtils.isSafeHttps(it) && config.allowsMedia(it) && !GalleryUrlUtils.isLikelyAdOrIconUrl(it) }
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
        return WordPressMetadataParsers.extractStandardMetadata(doc, baseUrl)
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
        val baseUrl = doc.location().ifBlank { descriptor.baseUrl }
        return WordPressMetadataParsers.extractStandardComments(doc, baseUrl)
    }

    fun defaultDescription(totalImages: Int, contentPages: Int): String =
        if (contentPages > 1) "共 $totalImages 张 · $contentPages 个内容分页" else "共 $totalImages 张"

    companion object {
        private const val MAX_RELATED_ITEMS = 24
        internal const val MAX_COMMENTS = 100

        private val GENERIC_TITLE_SUFFIX_REGEX = Regex("\\s*[-|–—]\\s*[^-|–—]*$")
        internal val FILE_SIZE_REGEX = Regex("\\b\\d+(?:\\.\\d+)?\\s*(?:MB|GB)\\b", RegexOption.IGNORE_CASE)
    }
}
