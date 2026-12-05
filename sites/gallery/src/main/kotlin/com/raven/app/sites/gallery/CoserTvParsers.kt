package com.raven.app.sites.gallery

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.JsExtractor
import org.jsoup.nodes.Document

internal data class CoserTvDetailData(
    val title: String,
    val images: List<String>,
    val thumbs: List<String>,
    val coverUrl: String,
    val tags: List<TagRef>,
    val previewOnly: Boolean,
)

internal object CoserTvParsers {
    const val HOST = "coser.tv"
    const val BASE_URL = "https://$HOST"
    private const val CDN_PATH = "/cdn/"

    private val POST_PATH = Regex("^/post/([^/]+)/?$")
    private val GALLERY_SCRIPT = Regex(
        "<script id=\"gallery-data\" type=\"application/json\">(.*?)</script>",
        RegexOption.DOT_MATCHES_ALL,
    )
    private val FULL_IMAGE = Regex("\"full\"\\s*:\\s*\"([^\"]+)\"")
    private val THUMB_IMAGE = Regex("\"thumb\"\\s*:\\s*\"([^\"]+)\"")
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    fun postId(rawUrl: String, descriptor: SiteDescriptor): String? {
        val absolute = GalleryUrlUtils.resolveAbsoluteUrl(rawUrl, descriptor.baseUrl) ?: return null
        val uri = GalleryUrlUtils.parseUri(absolute) ?: return null
        if (!descriptor.matchesHost(uri.host.orEmpty()) || !uri.rawUserInfo.isNullOrEmpty()) return null
        return POST_PATH.matchEntire(uri.rawPath.orEmpty())?.groupValues?.get(1)
    }

    fun parseCards(doc: Document, descriptor: SiteDescriptor): List<MediaItem> =
        doc.select("li.post-card").mapNotNull { card ->
            val anchor = card.selectFirst("a[href^=\"/post/\"]") ?: return@mapNotNull null
            val id = postId(anchor.attr("href"), descriptor) ?: return@mapNotNull null
            val img = card.selectFirst("picture img") ?: card.selectFirst("img")
            val title = GalleryUrlUtils.cleanHtmlText(card.selectFirst("h3")?.text().orEmpty())
                .ifBlank { GalleryUrlUtils.cleanHtmlText(img?.attr("alt").orEmpty()) }
            if (title.isBlank()) return@mapNotNull null
            val cover = img?.let { GalleryUrlUtils.extractImgElementUrl(it, descriptor.baseUrl) }
                ?.takeIf(::isCoserImage).orEmpty()
            val series = card.selectFirst("span.series-tag")
                ?.let { GalleryUrlUtils.cleanHtmlText(it.text()) }
                ?.takeIf { it.isNotBlank() }
            MediaItem(
                siteId = descriptor.id,
                id = id,
                url = "$BASE_URL/post/$id/",
                kind = MediaKind.PHOTO,
                title = title,
                coverUrl = cover,
                tags = series?.let { listOf(TagRef(slugify(it), it, namespace = "series")) }.orEmpty(),
            )
        }.distinctBy { it.id }

    fun totalPages(doc: Document): Int? =
        doc.select("a.page-num").mapNotNull { it.text().trim().toIntOrNull() }.filter { it > 1 }.maxOrNull()

    fun parseDetail(doc: Document, descriptor: SiteDescriptor): CoserTvDetailData {
        val title = GalleryUrlUtils.cleanHtmlText(doc.selectFirst("h1")?.text().orEmpty())
            .ifBlank { GalleryUrlUtils.cleanHtmlText(ogContent(doc, "og:title")) }
            .ifBlank { "Coser.tv" }
        val galleryImages = extractGalleryData(doc)
        val images: List<String>
        val thumbs: List<String>
        val previewOnly = galleryImages.full.isEmpty()
        if (!previewOnly) {
            images = galleryImages.full
            thumbs = galleryImages.thumbs.takeIf { it.size == images.size }.orEmpty()
        } else {
            images = extractVideoStills(doc, descriptor)
            thumbs = emptyList()
        }
        val fallbackCover = ogContent(doc, "og:image").takeIf(::isCoserImage)
        val cover = fallbackCover ?: images.firstOrNull().orEmpty()
        val finalImages = images.ifEmpty { listOfNotNull(fallbackCover) }
        val tags = doc.select("ul.tags a[href]").mapNotNull { anchor ->
            val label = GalleryUrlUtils.cleanHtmlText(anchor.text())
            if (label.isBlank()) return@mapNotNull null
            val href = GalleryUrlUtils.resolveAbsoluteUrl(anchor.attr("href"), descriptor.baseUrl).orEmpty()
            val path = GalleryUrlUtils.parseUri(href)?.rawPath.orEmpty()
            val namespace = when {
                anchor.hasClass("is-series") -> "series"
                path.startsWith("/tag/") -> "tag"
                else -> return@mapNotNull null
            }
            TagRef(slug = pathTail(href).ifBlank { slugify(label) }, label = label, namespace = namespace, url = href)
        }.distinctBy { it.slug.lowercase() }
        return CoserTvDetailData(
            title = title,
            images = finalImages,
            thumbs = thumbs.takeIf { it.size == finalImages.size }.orEmpty(),
            coverUrl = cover,
            tags = tags,
            previewOnly = previewOnly,
        )
    }

    private fun extractGalleryData(doc: Document): GalleryImages {
        val json = GALLERY_SCRIPT.find(doc.outerHtml())?.groupValues?.get(1) ?: return GalleryImages()
        val full = FULL_IMAGE.findAll(json).map { JsExtractor.unescapeJsString(it.groupValues[1]) }
            .filter(::isCoserImage).distinct().toList()
        val thumbs = THUMB_IMAGE.findAll(json).map { JsExtractor.unescapeJsString(it.groupValues[1]) }
            .filter(::isCoserImage).distinct().toList()
        return GalleryImages(full, thumbs)
    }

    private fun extractVideoStills(doc: Document, descriptor: SiteDescriptor): List<String> =
        doc.select("section.media-section .video-choice img").mapNotNull { img ->
            GalleryUrlUtils.extractImgElementUrl(img, descriptor.baseUrl)?.takeIf(::isCoserImage)
        }.distinct()

    private fun isCoserImage(url: String): Boolean {
        val uri = GalleryUrlUtils.parseUri(url) ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.host.equals(HOST, ignoreCase = true) &&
            uri.rawUserInfo.isNullOrEmpty() &&
            uri.rawPath.orEmpty().startsWith(CDN_PATH)
    }

    private fun ogContent(doc: Document, property: String): String =
        doc.selectFirst("meta[property=$property]")?.attr("content").orEmpty().trim()

    private fun pathTail(url: String): String =
        GalleryUrlUtils.parseUri(url)?.let { GalleryUrlUtils.pathSegments(it).lastOrNull() }.orEmpty()

    private fun slugify(text: String): String =
        text.lowercase().replace(NON_ALNUM, "-").trim('-').ifBlank { "item" }

    private data class GalleryImages(
        val full: List<String> = emptyList(),
        val thumbs: List<String> = emptyList(),
    )
}
