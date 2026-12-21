package com.raven.app.sites.gallery

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.pageUriOrNull
import java.util.Locale
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Cosplaytele embedded-video, related-gallery, and metadata parsing helpers. */

private val BLOCKQUOTE_KV_REGEX = Regex(
    "^(Cosplayer|Character|Appear\\s*In|Series|File\\s*Size)\\s*[:：]\\s*(.+)$",
    RegexOption.IGNORE_CASE,
)
private val BLOCKQUOTE_LINE_SPLIT_REGEX = Regex("<br\\s*/?>|</p>|</li>|\\r?\\n", RegexOption.IGNORE_CASE)
private val COSPLAYTELE_WHITESPACE_REGEX = Regex("\\s+")
private val COSPLAYTELE_VIDEO_COUNT_REGEX = Regex("\\b(\\d+)\\s+videos?\\b", RegexOption.IGNORE_CASE)

private fun hasDeclaredVideoCount(text: String): Boolean =
    COSPLAYTELE_VIDEO_COUNT_REGEX.findAll(text).any { match ->
        match.groupValues[1].toIntOrNull()?.let { it > 0 } == true
    }

/**
 * Listing cards mark video works with a Flatsome `icon-play` overlay and an
 * `"<n> photos and <m> videos"` title/aria-label, so the badge needs no extra request.
 */
internal fun extractVideoBadge(card: Element, title: String): String? {
    if (hasDeclaredVideoCount(title)) return GALLERY_VIDEO_BADGE
    if (card.selectFirst("i.icon-play") != null) return GALLERY_VIDEO_BADGE
    val ariaLabels = card.select("a[aria-label]").joinToString(" ") { it.attr("aria-label") }
    return GALLERY_VIDEO_BADGE.takeIf { hasDeclaredVideoCount(ariaLabels) }
}

internal fun checkedCossoraEmbed(raw: String): CossoraEmbed? {
    val normalized = GalleryUrlUtils.resolveAbsoluteUrl(raw, COSPLAYTELE_DESCRIPTOR.baseUrl) ?: raw
    return CosplayteleLinkResolver.parseDirectCossoraEmbed(normalized)
}

internal fun extractAllCossoraEmbeds(doc: Document): List<CossoraEmbed> {
    val root = doc.selectFirst("article") ?: doc.selectFirst("div.entry-content") ?: doc
    val embeds = LinkedHashMap<String, CossoraEmbed>()
    for (frame in root.select("iframe[src], iframe[data-src], iframe[data-lazy-src]")) {
        val candidateUrls = listOf(
            frame.absUrl("src").ifBlank { frame.attr("src") },
            frame.attr("data-src"),
            frame.attr("data-lazy-src"),
        )
        for (raw in candidateUrls) {
            val embed = checkedCossoraEmbed(raw) ?: continue
            embeds.putIfAbsent(embed.id, embed)
        }
    }
    for (embed in CossoraAesProtocol.extractEmbeds(root.outerHtml())) {
        embeds.putIfAbsent(embed.id, embed)
    }
    return embeds.values.toList()
}

internal fun extractEmbeddedVideoItems(
    doc: Document,
    canonicalUrl: String,
    articleTitle: String,
    coverUrl: String,
): List<MediaItem> = embeddedVideoItems(extractAllCossoraEmbeds(doc), canonicalUrl, articleTitle, coverUrl)

internal fun embeddedVideoItems(
    embeds: List<CossoraEmbed>,
    canonicalUrl: String,
    articleTitle: String,
    coverUrl: String,
): List<MediaItem> {
    val baseArticleUrl = canonicalUrl.substringBefore('#')
    return embeds.mapIndexed { index, embed ->
        MediaItem(
            siteId = SiteId.COSPLAYTELE,
            id = embed.id,
            url = "$baseArticleUrl#${embed.id}",
            kind = MediaKind.VIDEO,
            title = "文章内视频 ${index + 1}",
            coverUrl = coverUrl,
            extra = mapOf(
                "embedUrl" to embed.embedUrl,
                "articleUrl" to baseArticleUrl,
                "articleTitle" to articleTitle,
            ),
        )
    }
}

internal fun extractRelatedGalleries(
    doc: Document,
    baseUrl: String,
    @Suppress("UNUSED_PARAMETER") canonicalUrl: String,
): List<MediaItem> = doc.select(".crp_related li a[href], .crp_related a.crp_link[href]").mapNotNull { anchor ->
    val (canonical, slug) = cosplaytelePostRule.relatedPost(anchor, baseUrl, COSPLAYTELE_DESCRIPTOR) ?: return@mapNotNull null
    val img = anchor.selectFirst("img")
    val title = GalleryUrlUtils.cleanHtmlText(
        img?.attr("title").orEmpty()
            .ifBlank { anchor.selectFirst(".crp_title")?.text().orEmpty() }
            .ifBlank { anchor.attr("title") }
            .ifBlank { img?.attr("alt").orEmpty() }
            .ifBlank { anchor.text() },
    )
    if (title.isBlank()) return@mapNotNull null
    val coverUrl = img?.let { GalleryUrlUtils.extractImgElementUrl(it, baseUrl) }.orEmpty()
    MediaItem(
        siteId = SiteId.COSPLAYTELE,
        id = slug,
        url = canonical,
        kind = MediaKind.PHOTO,
        title = title,
        coverUrl = coverUrl,
        coverAspectRatio = GalleryUrlUtils.extractAspectRatio(img),
        pageCount = WordPressPhotoCardParser.extractPhotoCountFromTitle(title),
    )
}

internal fun extractCosplayteleMetadata(doc: Document, baseUrl: String): ExtractedGalleryMetadata {
    val authors = mutableListOf<AuthorRef>()
    val characters = mutableListOf<TagRef>()
    val tags = mutableListOf<TagRef>()
    val categories = mutableListOf<TagRef>()
    var fileSize: String? = null

    val root = (doc.selectFirst("article") ?: doc.body()).clone()
    for (exclude in ImageExtractionSpec.DEFAULT_EXCLUDED_CONTAINERS) {
        root.select(exclude).remove()
    }

    // Parse Cosplaytele info blockquote lines (e.g., "Cosplayer: <a href=...>Name</a>", "Character: ...", "Appear In: ...")
    for (blockquote in root.select("blockquote")) {
        val lines = BLOCKQUOTE_LINE_SPLIT_REGEX.split(blockquote.html())
        for (rawLine in lines) {
            val fragment = Jsoup.parseBodyFragment(rawLine, baseUrl)
            val text = GalleryUrlUtils.cleanHtmlText(fragment.text())
            val match = BLOCKQUOTE_KV_REGEX.matchEntire(text) ?: continue
            val key = match.groupValues[1].lowercase(Locale.ROOT)
            val value = match.groupValues[2].trim()
            if (value.isBlank()) continue
            val lineAnchor = fragment.selectFirst("a[href]")
            val rawLineHref = lineAnchor?.let { a ->
                GalleryUrlUtils.resolveAbsoluteUrl(a.absUrl("href").ifBlank { a.attr("href") }, baseUrl)
            }.orEmpty()
            val lineHref = rawLineHref.takeIf { COSPLAYTELE_DESCRIPTOR.pageUriOrNull(it) != null }.orEmpty()
            val slug = rawLineHref.takeIf { it.isNotBlank() }
                ?.let { GalleryUrlUtils.parseUri(it) }
                ?.let { GalleryUrlUtils.pathSegments(it).lastOrNull() }
                ?.takeIf { it.isNotBlank() }
                ?: value.lowercase(Locale.ROOT).replace(COSPLAYTELE_WHITESPACE_REGEX, "-")

            when {
                key.startsWith("cosplayer") -> {
                    authors += AuthorRef(id = slug, name = value, role = "cosplayer", url = lineHref)
                }
                key.startsWith("character") -> {
                    characters += TagRef(slug = slug, label = value, namespace = "character", url = lineHref)
                }
                key.startsWith("appear") || key.startsWith("series") -> {
                    tags += TagRef(slug = slug, label = value, namespace = "series", url = lineHref)
                }
                key.startsWith("file") -> {
                    fileSize = WordPressPhotoDetailParser.FILE_SIZE_REGEX.find(value)?.value ?: value
                }
            }
        }
    }

    for (anchor in root.select("a[rel~=\"category\"], .cat-links a[href], a[href*=\"/category/\"]")) {
        val label = GalleryUrlUtils.cleanHtmlText(anchor.text())
        if (label.isBlank()) continue
        val rawHref = GalleryUrlUtils.resolveAbsoluteUrl(anchor.absUrl("href").ifBlank { anchor.attr("href") }, baseUrl).orEmpty()
        val href = rawHref.takeIf { COSPLAYTELE_DESCRIPTOR.pageUriOrNull(it) != null }.orEmpty()
        val slug = GalleryUrlUtils.parseUri(rawHref)?.let { GalleryUrlUtils.pathSegments(it).lastOrNull() }
            ?: label.lowercase(Locale.ROOT).replace(COSPLAYTELE_WHITESPACE_REGEX, "-")
        categories += TagRef(slug = slug, label = label, namespace = "category", url = href)
    }

    for (anchor in root.select("a[rel=\"tag\"], .tags-links a[href], a[href*=\"/tag/\"]")) {
        val label = GalleryUrlUtils.cleanHtmlText(anchor.text())
        if (label.isBlank()) continue
        val rawHref = GalleryUrlUtils.resolveAbsoluteUrl(anchor.absUrl("href").ifBlank { anchor.attr("href") }, baseUrl).orEmpty()
        val href = rawHref.takeIf { COSPLAYTELE_DESCRIPTOR.pageUriOrNull(it) != null }.orEmpty()
        val slug = GalleryUrlUtils.parseUri(rawHref)?.let { GalleryUrlUtils.pathSegments(it).lastOrNull() }
            ?: label.lowercase(Locale.ROOT).replace(COSPLAYTELE_WHITESPACE_REGEX, "-")
        tags += TagRef(slug = slug, label = label, namespace = "tag", url = href)
    }

    return ExtractedGalleryMetadata(
        tags = tags.distinctBy { it.slug.lowercase(Locale.ROOT) },
        authors = authors.distinctBy { it.name.lowercase(Locale.ROOT) },
        characters = characters.distinctBy { it.label.lowercase(Locale.ROOT) },
        categories = categories.distinctBy { it.slug.lowercase(Locale.ROOT) },
        fileSizeLabel = fileSize ?: WordPressPhotoDetailParser.FILE_SIZE_REGEX.find(doc.title())?.value,
    )
}
