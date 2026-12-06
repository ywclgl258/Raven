package com.raven.app.sites.gallery

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.JsExtractor
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

internal data class CoserTvVideoChoice(
    val index: Int,
    val label: String,
    val embedUrl: String,
    val thumbUrl: String,
    val durationSeconds: Int?,
)

internal data class CoserTvDetailData(
    val title: String,
    val images: List<String>,
    val thumbs: List<String>,
    val coverUrl: String,
    val tags: List<TagRef>,
    val previewOnly: Boolean,
    val videos: List<CoserTvVideoChoice> = emptyList(),
    val related: List<MediaItem> = emptyList(),
)

internal object CoserTvParsers {
    const val HOST = "coser.tv"
    const val BASE_URL = "https://$HOST"
    private const val CDN_PATH = "/cdn/"

    private val POST_PATH = Regex("^/post/([^/]+)/?$")
    private val VIDEO_FRAGMENT = Regex("^video-(\\d+)$", RegexOption.IGNORE_CASE)
    private val DURATION_REGEX = Regex("^(\\d+):(\\d{2})(?::(\\d{2}))?$")
    private val VIEWS_REGEX = Regex("([\\d,]+)\\s*views?", RegexOption.IGNORE_CASE)
    private val DATE_REGEX = Regex("^\\d{4}/\\d{1,2}/\\d{1,2}$")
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

    fun videoFragmentIndex(rawUrl: String): Int? {
        val fragment = GalleryUrlUtils.parseUri(rawUrl)?.rawFragment?.trim().orEmpty()
        return VIDEO_FRAGMENT.matchEntire(fragment)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
    }

    fun parseCards(doc: Document, descriptor: SiteDescriptor): List<MediaItem> =
        doc.select("li.post-card").mapNotNull { card -> parseCard(card, descriptor) }.distinctBy { it.id }

    private fun parseCard(card: Element, descriptor: SiteDescriptor): MediaItem? {
        val anchor = card.selectFirst("a[href^=\"/post/\"]") ?: return null
        val id = postId(anchor.attr("href"), descriptor) ?: return null
        val img = card.selectFirst("picture img") ?: card.selectFirst("img")
        val title = GalleryUrlUtils.cleanHtmlText(card.selectFirst("h3")?.text().orEmpty())
            .ifBlank { GalleryUrlUtils.cleanHtmlText(img?.attr("alt").orEmpty()) }
        if (title.isBlank()) return null
        val cover = img?.let { GalleryUrlUtils.extractImgElementUrl(it, descriptor.baseUrl) }
            ?.takeIf(::isCoserImage).orEmpty()
        val series = card.selectFirst("span.series-tag")
            ?.let { GalleryUrlUtils.cleanHtmlText(it.text()) }
            ?.takeIf { it.isNotBlank() }
        val duration = card.select("span.marks b").firstNotNullOfOrNull { parseDurationSeconds(it.text()) }
        val metaSpans = card.select("p.card-meta span").map { GalleryUrlUtils.cleanHtmlText(it.text()) }
        val views = metaSpans.firstNotNullOfOrNull(::parseViews)
        val dateLabel = metaSpans.firstOrNull { DATE_REGEX.matches(it) }
        return MediaItem(
            siteId = descriptor.id,
            id = id,
            url = "$BASE_URL/post/$id/",
            kind = MediaKind.VIDEO,
            title = title,
            coverUrl = cover,
            durationSeconds = duration,
            views = views,
            dateLabel = dateLabel,
            tags = series?.let { listOf(TagRef(slugify(it), it, namespace = "series")) }.orEmpty(),
        )
    }

    fun totalPages(doc: Document): Int? =
        doc.select("a.page-num").mapNotNull { it.text().trim().toIntOrNull() }.filter { it > 1 }.maxOrNull()

    fun parseDetail(doc: Document, descriptor: SiteDescriptor): CoserTvDetailData {
        val title = GalleryUrlUtils.cleanHtmlText(doc.selectFirst("h1")?.text().orEmpty())
            .ifBlank { GalleryUrlUtils.cleanHtmlText(ogContent(doc, "og:title")) }
            .ifBlank { "Coser.tv" }
        val galleryImages = extractGalleryData(doc)
        val videos = extractVideoChoices(doc, descriptor)
        val stills = extractVideoStills(doc, descriptor)
        val previewOnly = galleryImages.full.isEmpty()
        val images = if (!previewOnly) galleryImages.full else stills
        val thumbs = if (!previewOnly) galleryImages.thumbs.takeIf { it.size == images.size }.orEmpty() else emptyList()
        val fallbackCover = ogContent(doc, "og:image").takeIf(::isCoserImage)
        val finalImages = images.ifEmpty { listOfNotNull(fallbackCover) }
        val cover = fallbackCover ?: videos.firstOrNull { it.thumbUrl.isNotBlank() }?.thumbUrl ?: finalImages.firstOrNull().orEmpty()
        return CoserTvDetailData(
            title = title,
            images = finalImages,
            thumbs = thumbs.takeIf { it.size == finalImages.size }.orEmpty(),
            coverUrl = cover,
            tags = parseTags(doc, descriptor),
            previewOnly = previewOnly,
            videos = videos,
            related = parseCards(doc, descriptor),
        )
    }

    private fun parseTags(doc: Document, descriptor: SiteDescriptor): List<TagRef> =
        doc.select("ul.tags a[href]").mapNotNull { anchor ->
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

    private fun extractVideoChoices(doc: Document, descriptor: SiteDescriptor): List<CoserTvVideoChoice> =
        doc.select("section.media-section a.video-choice[href]").mapIndexedNotNull { idx, anchor ->
            val embedUrl = GalleryUrlUtils.resolveAbsoluteUrl(anchor.attr("href"), descriptor.baseUrl)
                ?.takeIf { StreamtapeExtractor.isStreamtapeUrl(it) } ?: return@mapIndexedNotNull null
            val thumb = anchor.selectFirst("img")
                ?.let { GalleryUrlUtils.extractImgElementUrl(it, descriptor.baseUrl) }
                ?.takeIf(::isCoserImage).orEmpty()
            val label = GalleryUrlUtils.cleanHtmlText(anchor.selectFirst(".label")?.text().orEmpty())
                .ifBlank { "Video ${idx + 1}" }
            val duration = anchor.selectFirst("b.dur")?.text()?.let(::parseDurationSeconds)
            CoserTvVideoChoice(
                index = idx + 1,
                label = label,
                embedUrl = embedUrl,
                thumbUrl = thumb,
                durationSeconds = duration,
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

    internal fun parseDurationSeconds(raw: String): Int? {
        val m = DURATION_REGEX.matchEntire(raw.trim()) ?: return null
        val p1 = m.groupValues[1].toIntOrNull() ?: return null
        val p2 = m.groupValues[2].toIntOrNull() ?: return null
        val p3 = m.groupValues[3].takeIf(String::isNotBlank)?.toIntOrNull()
        return if (p3 != null) p1 * 3600 + p2 * 60 + p3 else p1 * 60 + p2
    }

    private fun parseViews(raw: String): Long? {
        val m = VIEWS_REGEX.find(raw.trim()) ?: return null
        return m.groupValues[1].replace(",", "").toLongOrNull()
    }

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
