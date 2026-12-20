package com.raven.app.sites.gallery

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.JsExtractor
import com.raven.app.core.sitespi.pageUriOrNull
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

internal data class CoswivesDetailData(
    val title: String,
    val images: List<String>,
    val coverUrl: String,
    val authors: List<AuthorRef>,
    val tags: List<TagRef>,
    val categories: List<TagRef>,
    val characters: List<TagRef>,
)

internal object CoswivesParsers {
    const val HOST = "coswives.com"
    val MEDIA_HOSTS = setOf("media.coswives.com", "coswives-cdn.b-cdn.net")
    const val BASE_URL = "https://$HOST"

    private val POST_PATH = Regex("^/post/([^/]+)/?$")
    private val IMAGE_STRING = Regex("\"([^\"]+)\"")
    private val NON_ALNUM = Regex("[^a-z0-9]+")
    private const val PAGER_BUTTON_SELECTOR =
        "nav button, .pager button, [class*=pager] button, [class*=pagination] button, [class*=Pagination] button"

    fun postId(rawUrl: String, descriptor: SiteDescriptor): String? {
        val absolute = GalleryUrlUtils.resolveAbsoluteUrl(rawUrl, descriptor.baseUrl) ?: return null
        val uri = descriptor.pageUriOrNull(absolute) ?: return null
        val id = POST_PATH.matchEntire(uri.rawPath.orEmpty())?.groupValues?.get(1) ?: return null
        return id.takeIf { gallerySlug(HtmlUrlCleaner.decodePathSegment(it)) != null }
    }

    fun parseCards(doc: Document, descriptor: SiteDescriptor): List<MediaItem> =
        doc.select("article.post-card").mapNotNull { card ->
            val link = card.selectFirst("a.card-title[href]")
                ?: card.selectFirst("a[href^=/post/]")
                ?: return@mapNotNull null
            val id = postId(link.attr("href"), descriptor) ?: return@mapNotNull null
            val img = card.selectFirst("a.card-thumb-link img") ?: card.selectFirst("img")
            val title = GalleryUrlUtils.cleanHtmlText(link.text())
                .ifBlank { GalleryUrlUtils.cleanHtmlText(img?.attr("alt").orEmpty()) }
            if (title.isBlank()) return@mapNotNull null
            val cover = img?.let { GalleryUrlUtils.extractImgElementUrl(it, descriptor.baseUrl) }
                ?.takeIf(::isCdnImage).orEmpty()
            val author = card.selectFirst("a.post-card-cosplayer[href^=/cosplayer/]")?.let { anchor ->
                val rawHref = GalleryUrlUtils.resolveAbsoluteUrl(anchor.attr("href"), descriptor.baseUrl).orEmpty()
                val href = rawHref.takeIf { descriptor.pageUriOrNull(it) != null }.orEmpty()
                val name = GalleryUrlUtils.cleanHtmlText(anchor.attr("title").ifBlank { anchor.text() })
                if (name.isBlank()) null else AuthorRef(
                    id = profileId(descriptor, rawHref, "cosplayer") ?: return@let null,
                    name = name,
                    role = "cosplayer",
                    url = href,
                )
            }
            val tags = buildList {
                card.selectFirst("span.card-tag")?.text()?.let { text ->
                    val label = GalleryUrlUtils.cleanHtmlText(text)
                    if (label.isNotBlank()) add(TagRef(slugify(label), label, namespace = "category"))
                }
                addAll(characters(card, descriptor))
            }
            MediaItem(
                siteId = descriptor.id,
                id = id,
                url = "$BASE_URL/post/$id",
                kind = MediaKind.PHOTO,
                title = title,
                coverUrl = cover,
                author = author,
                tags = tags,
            )
        }.distinctBy { it.id }

    /** Only buttons inside the pager nav count; unrelated page buttons (e.g. counters) do not. */
    fun totalPages(doc: Document): Int? =
        doc.select(PAGER_BUTTON_SELECTOR)
            .mapNotNull { it.text().trim().toIntOrNull() }
            .filter { it > 1 }
            .maxOrNull()

    fun parseDetail(doc: Document, descriptor: SiteDescriptor): CoswivesDetailData {
        val title = GalleryUrlUtils.cleanHtmlText(doc.selectFirst("h1")?.text().orEmpty())
            .ifBlank { GalleryUrlUtils.cleanHtmlText(ogContent(doc, "og:title")) }
            .ifBlank { "CosWives" }
        val images = extractImages(doc)
        val cover = ogContent(doc, "og:image").takeIf(::isCdnImage) ?: images.firstOrNull().orEmpty()
        val authors = doc.select("a.post-hero-tag[href^=/cosplayer/], .post-hero-tag:not([href]), .post-hero-tag[href='']").mapNotNull { anchor ->
            val name = GalleryUrlUtils.cleanHtmlText(anchor.text())
            if (name.isBlank()) return@mapNotNull null
            val rawHref = anchor.attr("href").takeIf(String::isNotBlank)
                ?.let { GalleryUrlUtils.resolveAbsoluteUrl(it, descriptor.baseUrl) }.orEmpty()
            val href = rawHref.takeIf { descriptor.pageUriOrNull(it) != null }.orEmpty()
            AuthorRef(
                id = profileId(descriptor, rawHref, "cosplayer").orEmpty(),
                name = name,
                role = "cosplayer",
                url = href,
            )
        }.distinctBy { it.id.ifBlank { it.name } }
        val tags = doc.select("a.post-hero-tag[href*=\"?tag=\"]").mapNotNull { anchor ->
            val label = GalleryUrlUtils.cleanHtmlText(anchor.text())
            if (label.isBlank()) return@mapNotNull null
            val href = GalleryUrlUtils.resolveAbsoluteUrl(anchor.attr("href"), descriptor.baseUrl) ?: return@mapNotNull null
            val uri = GalleryUrlUtils.parseUri(href) ?: return@mapNotNull null
            if (!GalleryUrlUtils.isSafeHttps(href) || !descriptor.matchesHost(uri.host.orEmpty()) ||
                uri.port !in setOf(-1, 443) || uri.path.trim('/').isNotEmpty()
            ) return@mapNotNull null
            val slug = GalleryUrlUtils.queryParameter(uri, "tag")?.trim()?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            TagRef(slug = slug, label = label, namespace = "tag", url = href)
        }.distinctBy { it.slug.lowercase() }
        val categories = doc.select("span.chip:not(.chip-dark)").mapNotNull { chip ->
            val label = GalleryUrlUtils.cleanHtmlText(chip.text())
            label.takeIf { it.isNotBlank() }?.let { TagRef(slugify(it), it, namespace = "category") }
        }.distinctBy { it.slug.lowercase() }
        val characters = characters(doc, descriptor, "a.post-hero-tag")
        return CoswivesDetailData(title, images, cover, authors, tags, categories, characters)
    }

    fun extractImages(doc: Document): List<String> {
        val scriptText = doc.select("script").joinToString("\n") { it.data() }
        if (scriptText.isNotEmpty()) {
            val fromScripts = extractImagesFromSource(scriptText)
            if (fromScripts.isNotEmpty()) return fromScripts
        }
        return extractImagesFromSource(doc.outerHtml())
    }

    private fun extractImagesFromSource(html: String): List<String> {
        val rsc = JsExtractor.extractNextRscFlightChunks(html)
        val body = rsc.takeIf { it.isNotEmpty() }?.let(::imagesArrayBody) ?: rawImagesArrayBody(html)
        if (body.isNullOrBlank()) return emptyList()
        return IMAGE_STRING.findAll(body)
            .map { JsExtractor.unescapeJsString(it.groupValues[1]) }
            .filter(::isCdnImage)
            .distinct()
            .toList()
    }

    private fun imagesArrayBody(source: String): String? {
        val key = source.indexOf("\"imagesArray\"")
        if (key < 0) return null
        val open = source.indexOf('[', key + "\"imagesArray\"".length)
        if (open < 0) return null
        return JsExtractor.extractBalanced(source, open, '[', ']')
    }

    private fun rawImagesArrayBody(html: String): String? {
        val marker = html.indexOf("imagesArray")
        if (marker < 0) return null
        val open = html.indexOf('[', marker + "imagesArray".length)
        if (open < 0) return null
        val balanced = JsExtractor.extractBalanced(html, open, '[', ']') ?: return null
        return JsExtractor.unescapeJsString(balanced)
    }

    private fun isCdnImage(url: String): Boolean {
        val uri = GalleryUrlUtils.parseUri(url) ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.host?.lowercase() in MEDIA_HOSTS && (uri.port == -1 || uri.port == 443) &&
            uri.rawUserInfo.isNullOrEmpty() &&
            uri.rawPath.orEmpty().startsWith("/collections/")
    }

    private fun ogContent(doc: Document, property: String): String =
        doc.selectFirst("meta[property=$property]")?.attr("content").orEmpty().trim()

    private fun characters(element: Element, descriptor: SiteDescriptor, selector: String = "a"): List<TagRef> =
        element.select("$selector[href^=/character/]").mapNotNull { link ->
            val label = GalleryUrlUtils.cleanHtmlText(link.text()).ifBlank { return@mapNotNull null }
            val slug = profileId(descriptor, link.absUrl("href"), "character") ?: return@mapNotNull null
            TagRef(slug, label, namespace = "character", url = link.absUrl("href"))
        }.distinctBy { it.slug }

    private fun profileId(descriptor: SiteDescriptor, url: String, path: String): String? {
        val uri = descriptor.pageUriOrNull(url) ?: return null
        val parts = HtmlUrlCleaner.decodePathSegments(uri.rawPath)
        if (parts.size != 2 || parts.first() != path) return null
        return parts.last().takeIf { gallerySlug(it) != null }
    }

    private fun slugify(text: String): String =
        text.lowercase().replace(NON_ALNUM, "-").trim('-').ifBlank { "item" }
}
