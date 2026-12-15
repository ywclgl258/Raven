package com.raven.app.sites.gallery

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.JsExtractor
import org.jsoup.nodes.Document

internal data class CoswivesDetailData(
    val title: String,
    val images: List<String>,
    val coverUrl: String,
    val authors: List<AuthorRef>,
    val tags: List<TagRef>,
    val categories: List<TagRef>,
)

internal object CoswivesParsers {
    const val HOST = "coswives.com"
    val MEDIA_HOSTS = setOf("media.coswives.com", "coswives-cdn.b-cdn.net")
    const val BASE_URL = "https://$HOST"

    private val POST_PATH = Regex("^/post/([^/]+)/?$")
    private val IMAGE_STRING = Regex("\"([^\"]+)\"")
    private val RAW_IMAGES_ARRAY = Regex("""imagesArray\\?"\s*:\s*\[(.*?)\]""", RegexOption.DOT_MATCHES_ALL)
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    fun postId(rawUrl: String, descriptor: SiteDescriptor): String? {
        val absolute = GalleryUrlUtils.resolveAbsoluteUrl(rawUrl, descriptor.baseUrl) ?: return null
        val uri = GalleryUrlUtils.parseUri(absolute) ?: return null
        if (!descriptor.matchesHost(uri.host.orEmpty()) || !uri.rawUserInfo.isNullOrEmpty()) return null
        return POST_PATH.matchEntire(uri.rawPath.orEmpty())?.groupValues?.get(1)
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
                val href = GalleryUrlUtils.resolveAbsoluteUrl(anchor.attr("href"), descriptor.baseUrl).orEmpty()
                val name = GalleryUrlUtils.cleanHtmlText(anchor.attr("title").ifBlank { anchor.text() })
                if (name.isBlank()) null else AuthorRef(
                    id = pathTail(href).ifBlank { slugify(name) },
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
                card.selectFirst("a[href^=/character/]")?.let { anchor ->
                    val label = GalleryUrlUtils.cleanHtmlText(anchor.text())
                    if (label.isNotBlank()) {
                        add(TagRef(pathTail(anchor.attr("href")).ifBlank { slugify(label) }, label, namespace = "character"))
                    }
                }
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

    fun totalPages(doc: Document): Int? =
        doc.select("button").mapNotNull { it.text().trim().toIntOrNull() }.filter { it > 1 }.maxOrNull()

    fun parseDetail(doc: Document, descriptor: SiteDescriptor): CoswivesDetailData {
        val title = GalleryUrlUtils.cleanHtmlText(doc.selectFirst("h1")?.text().orEmpty())
            .ifBlank { GalleryUrlUtils.cleanHtmlText(ogContent(doc, "og:title")) }
            .ifBlank { "CosWives" }
        val images = extractImages(doc)
        val cover = ogContent(doc, "og:image").takeIf(::isCdnImage) ?: images.firstOrNull().orEmpty()
        val authors = doc.select("a.post-hero-tag[href^=/cosplayer/], .post-hero-tag:not([href]), .post-hero-tag[href='']").mapNotNull { anchor ->
            val name = GalleryUrlUtils.cleanHtmlText(anchor.text())
            if (name.isBlank()) return@mapNotNull null
            val href = anchor.attr("href").takeIf(String::isNotBlank)
                ?.let { GalleryUrlUtils.resolveAbsoluteUrl(it, descriptor.baseUrl) }.orEmpty()
            AuthorRef(
                id = pathTail(href),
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
        return CoswivesDetailData(title, images, cover, authors, tags, categories)
    }

    fun extractImages(doc: Document): List<String> {
        val html = doc.outerHtml()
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
        if (!html.contains("imagesArray")) return null
        return RAW_IMAGES_ARRAY.find(html)?.let { JsExtractor.unescapeJsString(it.groupValues[1]) }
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

    private fun pathTail(url: String): String =
        GalleryUrlUtils.parseUri(url)?.let { GalleryUrlUtils.pathSegments(it).lastOrNull() }.orEmpty()

    private fun slugify(text: String): String =
        text.lowercase().replace(NON_ALNUM, "-").trim('-').ifBlank { "item" }
}
