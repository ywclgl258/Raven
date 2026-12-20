package com.raven.app.sites.gallery

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.pageUriOrNull
import org.jsoup.nodes.Document

/** GalleryEpic related-cosplay and `<dl>` metadata extraction. */

private val GALLERY_EPIC_FILE_SIZE_REGEX = Regex("\\b\\d+(?:\\.\\d+)?\\s*(?:MB|GB)\\b", RegexOption.IGNORE_CASE)

internal fun extractRelatedCosplays(
    doc: Document,
    baseUrl: String,
    @Suppress("UNUSED_PARAMETER") canonicalUrl: String,
): List<MediaItem> = doc.select("a[href^=/en/cosplay/]").mapNotNull { anchor ->
    val (canonical, cosplayId) = galleryEpicPostRule.relatedPost(anchor, baseUrl, GALLERY_EPIC_DESCRIPTOR) ?: return@mapNotNull null
    val img = anchor.selectFirst(
        "img[src*=static.galleryepic.xyz], img[data-src*=static.galleryepic.xyz], img",
    ) ?: return@mapNotNull null
    val coverUrl = GalleryUrlUtils.extractImgElementUrl(img, baseUrl).orEmpty()
    if (coverUrl.isBlank()) return@mapNotNull null

    val captionTitle = extractCardTitle(anchor, anchor)
    val smallTitle = anchor.select("small")
        .map { GalleryUrlUtils.cleanHtmlText(it.text()) }
        .firstOrNull { it.isNotBlank() && !GALLERY_EPIC_CARD_DATE_REGEX.matches(it) }
        .orEmpty()
    val title = captionTitle.ifBlank { smallTitle }.ifBlank { GalleryUrlUtils.cleanHtmlText(img.attr("alt")) }
    if (title.isBlank()) return@mapNotNull null

    val dateLabel = GALLERY_EPIC_CARD_DATE_REGEX.find(anchor.text())?.value
    val pageCount = extractCardPageCount(anchor, title)

    MediaItem(
        siteId = SiteId.GALLERYEPIC,
        id = cosplayId,
        url = canonical,
        kind = MediaKind.PHOTO,
        title = title,
        coverUrl = coverUrl,
        coverAspectRatio = GalleryUrlUtils.extractAspectRatio(img) ?: GALLERY_EPIC_DEFAULT_ASPECT_RATIO,
        pageCount = pageCount,
        dateLabel = dateLabel,
    )
}

internal fun extractDlMetadata(doc: Document, baseUrl: String): ExtractedGalleryMetadata {
    val authors = mutableListOf<AuthorRef>()
    val characters = mutableListOf<TagRef>()
    val tags = mutableListOf<TagRef>()
    var fileSize: String? = null

    for (term in doc.select("dl dt")) {
        val label = GalleryUrlUtils.cleanHtmlText(term.text())
        val value = term.nextElementSibling() ?: continue
        when (label) {
            "Cosplayer" -> {
                for (anchor in value.select("a[href]")) {
                    val name = GalleryUrlUtils.cleanHtmlText(anchor.text())
                    if (name.isBlank()) continue
                    val rawHref = GalleryUrlUtils.resolveAbsoluteUrl(
                        anchor.absUrl("href").ifBlank { anchor.attr("href") },
                        baseUrl,
                    ) ?: continue
                    val href = rawHref.takeIf { GALLERY_EPIC_DESCRIPTOR.pageUriOrNull(it) != null }.orEmpty()
                    val id = GalleryUrlUtils.parseUri(rawHref)
                        ?.rawPath
                        ?.let { GALLERY_EPIC_COSER_LINK_REGEX.matchEntire(it)?.groupValues?.get(1) }
                        ?: name
                    authors += AuthorRef(id = id, name = name, role = "cosplayer", url = href)
                }
            }
            "Character" -> {
                for (anchor in value.select("a[href]")) {
                    val name = GalleryUrlUtils.cleanHtmlText(anchor.text())
                    if (name.isBlank()) continue
                    val rawHref = GalleryUrlUtils.resolveAbsoluteUrl(
                        anchor.absUrl("href").ifBlank { anchor.attr("href") },
                        baseUrl,
                    ) ?: continue
                    val href = rawHref.takeIf { GALLERY_EPIC_DESCRIPTOR.pageUriOrNull(it) != null }.orEmpty()
                    val id = GalleryUrlUtils.parseUri(rawHref)
                        ?.rawPath
                        ?.let { GALLERY_EPIC_CHARACTER_LINK_REGEX.matchEntire(it)?.groupValues?.get(1) }
                        ?: name
                    characters += TagRef(slug = id, label = name, namespace = "character", url = href)
                }
            }
            "Series" -> {
                for (anchor in value.select("a[href]")) {
                    val name = GalleryUrlUtils.cleanHtmlText(anchor.text())
                    if (name.isBlank()) continue
                    val rawHref = GalleryUrlUtils.resolveAbsoluteUrl(
                        anchor.absUrl("href").ifBlank { anchor.attr("href") },
                        baseUrl,
                    ) ?: continue
                    val href = rawHref.takeIf { GALLERY_EPIC_DESCRIPTOR.pageUriOrNull(it) != null }.orEmpty()
                    val id = GalleryUrlUtils.parseUri(rawHref)
                        ?.rawPath
                        ?.let { GALLERY_EPIC_PARODY_LINK_REGEX.matchEntire(it)?.groupValues?.get(1) }
                        ?.let { "series:$it" }
                        ?: name
                    tags += TagRef(slug = id, label = name, namespace = "series", url = href)
                }
            }
            "Contents" -> {
                fileSize = GALLERY_EPIC_FILE_SIZE_REGEX.find(value.text())?.value
            }
        }
    }

    return ExtractedGalleryMetadata(
        tags = tags.distinctBy { it.slug },
        authors = authors.distinctBy { it.id },
        characters = characters.distinctBy { it.slug },
        fileSizeLabel = fileSize,
    )
}
