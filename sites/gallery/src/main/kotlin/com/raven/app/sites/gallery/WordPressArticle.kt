package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.pageUriOrNull
import java.util.Optional

/** Public article fields, with embed candidates checked by the existing site resolver. */
internal class WordPressArticle(
    val embeds: List<CossoraEmbed>?,
    val title: String,
    val coverUrl: String,
    val date: String,
    val pageCount: Int,
    val media: ExtractedImages,
    val ratio: Float?,
    val metadata: ExtractedGalleryMetadata,
    val related: List<MediaItem>,
    val comments: List<CommentItem>,
    val indexedSizes: List<Int>?,
    val description: String?,
    val aiEnhanced: Boolean?,
)

internal fun WordPressPhotoEngine.articleParser(): SitePageParser {
    val site = descriptor.id
    val dom = config.imageSpec as? ImageExtractionSpec.DomImages
    return SitePageParser(if (site == SiteId.COSPLAYTELE) 261 else 236) {
        text(site.value)
        text(dom?.contentPageLinkSelector.orEmpty())
        strings(ImageExtractionSpec.DEFAULT_EXCLUDED_CONTAINERS)
        imageRequest(dom ?: ImageExtractionSpec.DomImages(emptyList()), if (site == SiteId.FOAMGIRL) 1 else 0)
    }
}

internal fun WordPressPhotoEngine.rustArticle(page: GalleryHttpPage, canonical: String): WordPressArticle? {
    if (!RustParsers.available || config.metadataSpec.dateExtractor != null) return null
    val spec = config.imageSpec
    val base = page.location
    val site = descriptor.id
    return articleParser().decode(page.html, page.parsedFrame) {
        val pages = int().also { require(it >= 0) }
        if (pages == 0) return@decode Optional.empty<WordPressArticle>()
        val documentTitle = text()
        val title = detailParser.extractDetailTitle(documentTitle, text(), text())
        val cover = text()
        val date = text().ifBlank { WordPressPhotoCardParser.extractDatedUrlDate(canonical).orEmpty() }
        val links = if (site == SiteId.FOURKHD) List(rowCount(4)) { text() } else emptyList()
        val aiEnhanced = if (site == SiteId.FOURKUP) flag() else null
        val description = if (site == SiteId.GALLERYEPIC) GalleryUrlUtils.cleanHtmlText(text()) else null
        val metadata = when (site) {
            SiteId.COSPLAYTELE, SiteId.GALLERYEPIC -> customMetadata(descriptor, base)
            SiteId.FOAMGIRL -> ExtractedGalleryMetadata()
            else -> standardMetadata(base, documentTitle, config)
        }
        val embeds = if (site == SiteId.COSPLAYTELE) List(rowCount(4)) {
            checkedCossoraEmbed(text())
        }.filterNotNull().distinctBy { it.id } else null
        val related = relatedItems(this@rustArticle, base, canonical)
        val comments = articleComments(base, config)
        val ratio: Float?
        val media: ExtractedImages
        when (spec) {
            is ImageExtractionSpec.DomImages -> {
                val dimensions = aspectRatio()
                ratio = config.metadataSpec.defaultAspectRatio ?: dimensions ?: config.cardSpec.defaultAspectRatio
                val parsed = mediaNodes(base)
                media = if (parsed.nodes.isEmpty() && !embeds.isNullOrEmpty()) {
                    ExtractedImages(emptyList(), emptyList())
                } else detailParser.readImages(spec, parsed) ?: return@decode Optional.empty<WordPressArticle>()
            }
            is ImageExtractionSpec.NextJsRscUuidPayload -> {
                val urls = buildList { while (hasRemaining()) add(spec.cdnPrefix + text()) }
                if (urls.isEmpty()) return@decode Optional.empty<WordPressArticle>()
                media = ExtractedImages(urls, List(urls.size) { null })
                ratio = config.metadataSpec.defaultAspectRatio ?: config.cardSpec.defaultAspectRatio
            }
        }
        Optional.of(WordPressArticle(
            embeds, title, detailParser.extractDetailCover(cover, media.images), date,
            pages, media, ratio, metadata, related, comments,
            indexedSizes = if (links.isEmpty()) null else indexedSizes(links, base, title, media.images.size),
            description = description, aiEnhanced = aiEnhanced,
        ))
    }?.orElse(null)
}

private fun RustParsers.Frame.rowCount(minRowBytes: Int) = count(minRowBytes).also { require(it <= 80_000) }

private fun WordPressPhotoEngine.indexedSizes(links: List<String>, base: String, title: String, first: Int): List<Int>? {
    val rule = config.postUrlRule
    val canonical = rule.canonicalUrl(base, descriptor) ?: return null
    val valid = links.withIndex().all { (i, raw) ->
        i == 0 || GalleryUrlUtils.resolveAbsoluteUrl(raw, base)?.let {
            rule.matchesContentPage(it, canonical, i + 1, descriptor)
        } == true
    }
    if (!valid) return null
    return RustParsers.request(237, {
        text(title)
        int(first)
        int(links.size)
    }) {
        List(rowCount(4)) { int().also { require(it in 1..20) } }.ifEmpty { null }
    }
}

private fun RustParsers.Frame.customMetadata(descriptor: SiteDescriptor, base: String): ExtractedGalleryMetadata {
    val epic = descriptor.id == SiteId.GALLERYEPIC
    val size = text().ifBlank { null }
    val refs = List(rowCount(12)) {
        val role = text()
        val label = GalleryUrlUtils.cleanHtmlText(text())
        val href = GalleryUrlUtils.resolveAbsoluteUrl(text(), base)
        if (label.isBlank() || (epic && href == null)) return@List null
        val uri = href?.let(GalleryUrlUtils::parseUri)
        val url = href?.takeIf { descriptor.pageUriOrNull(it) != null }.orEmpty()
        val id = if (epic) {
            val path = uri?.rawPath.orEmpty()
            when (role) {
                "cosplayer" -> GALLERY_EPIC_COSER_LINK_REGEX.matchEntire(path)?.groupValues?.get(1)
                "character" -> GALLERY_EPIC_CHARACTER_LINK_REGEX.matchEntire(path)?.groupValues?.get(1)
                "series" -> GALLERY_EPIC_PARODY_LINK_REGEX.matchEntire(path)?.groupValues?.get(1)?.let { "series:$it" }
                else -> null
            } ?: label
        } else {
            uri?.let(GalleryUrlUtils::pathSegments)?.lastOrNull()?.takeIf { it.isNotBlank() }
                ?: label.lowercase().replace(' ', '-')
        }
        TagRef(id, label, role, url)
    }.filterNotNull()
    return ExtractedGalleryMetadata(
        tags = refs.filter { it.namespace == "series" || it.namespace == "tag" }
            .distinctBy { if (epic) it.slug else it.slug.lowercase() },
        authors = refs.filter { it.namespace == "cosplayer" }
            .distinctBy { if (epic) it.slug else it.label.lowercase() }
            .map { AuthorRef(it.slug, it.label, it.namespace, it.url) },
        characters = refs.filter { it.namespace == "character" }
            .distinctBy { if (epic) it.slug else it.label.lowercase() },
        categories = refs.filter { it.namespace == "category" }.distinctBy { it.slug.lowercase() },
        fileSizeLabel = size,
    )
}

private fun RustParsers.Frame.aspectRatio(): Float? {
    val width = int()
    val height = int()
    return if (width > 0 && height > 0) width.toFloat() / height else null
}

private fun RustParsers.Frame.standardMetadata(base: String, title: String, config: PhotoSiteConfig): ExtractedGalleryMetadata {
    fun refs(namespace: String) = List(rowCount(8)) {
        val href = GalleryUrlUtils.resolveAbsoluteUrl(text(), base).orEmpty()
        val label = GalleryUrlUtils.cleanHtmlText(text())
        val slug = WordPressMetadataParsers.slugFromUrlOrText(href, label)
        val url = href.takeIf { !config.restrictMediaHosts || config.descriptor.pageUriOrNull(it) != null }
        TagRef(slug, label, namespace, url.orEmpty())
    }.filter { it.label.isNotBlank() }
    val categories = refs("category").distinctBy { it.slug.lowercase() }
    val tags = refs("tag").filter { tag ->
        categories.none { it.slug.equals(tag.slug, true) && it.url == tag.url }
    }.distinctBy { it.slug.lowercase() }
    val authors = refs("author").distinctBy { it.slug.lowercase() }.map {
        AuthorRef(id = it.slug, name = it.label, role = "author", url = it.url)
    }
    return ExtractedGalleryMetadata(
        tags = tags,
        authors = authors,
        categories = categories,
        fileSizeLabel = WordPressPhotoDetailParser.FILE_SIZE_REGEX.find(title)?.value,
    )
}

private fun RustParsers.Frame.relatedItems(
    engine: WordPressPhotoEngine, base: String, canonical: String,
): List<MediaItem> {
    val descriptor = engine.descriptor
    val rule = engine.config.postUrlRule
    val self = engine.routes.extractPostId(canonical)
    return List(rowCount(28)) {
        val href = GalleryUrlUtils.resolveAbsoluteUrl(text(), base)
        val title = GalleryUrlUtils.cleanHtmlText(text())
        val date = text()
        val count = int().takeIf { it > 0 }
        val ratio = aspectRatio()
        val cover = imageSources(base).firstOrNull {
            engine.config.allowsMedia(it) && !GalleryUrlUtils.isLikelyAdOrIconUrl(it)
        }.orEmpty()
        if (href == null || title.isBlank() || (descriptor.id == SiteId.GALLERYEPIC && cover.isBlank())) return@List null
        val match = rule.matchPost(href, descriptor) ?: return@List null
        val url = rule.canonicalBuilder(descriptor.baseUrl, match)
        val id = rule.postIdExtractor(match)
        if (url == canonical || id == self) return@List null
        MediaItem(
            descriptor.id, id, url, MediaKind.PHOTO, title, cover,
            coverAspectRatio = ratio ?: engine.config.metadataSpec.defaultAspectRatio,
            pageCount = count,
            dateLabel = date.ifBlank {
                if (descriptor.id == SiteId.EVERIA) WordPressPhotoCardParser.extractDatedUrlDate(url) else null
            },
        )
    }.filterNotNull().distinctBy { it.id }.take(24)
}

internal fun GalleryHttpPage.rustComments(): List<CommentItem>? =
    RustParsers.parseText(260, html) { articleComments(location) }

private fun RustParsers.Frame.articleComments(base: String, config: PhotoSiteConfig? = null): List<CommentItem> =
    List(rowCount(24)) {
        val raw = text().removePrefix("comment-").removePrefix("li-comment-").trim()
        val body = GalleryUrlUtils.cleanHtmlText(text())
        val author = GalleryUrlUtils.cleanHtmlText(text()).ifBlank { "匿名" }
        val stamp = text().trim().take(16).replace('T', ' ')
        val time = GalleryUrlUtils.cleanHtmlText(text())
        val avatar = imageSources(base).firstOrNull {
            config?.allowsMedia(it) != false && !GalleryUrlUtils.isLikelyAdOrIconUrl(it)
        }.orEmpty()
        if (body.isBlank()) return@List null
        CommentItem(
            id = raw.ifBlank { "${author.hashCode()}-${body.hashCode()}" },
            author = author, body = body, timestampLabel = stamp.ifBlank { time }, avatarUrl = avatar,
        )
    }.filterNotNull().distinctBy { it.id }.take(WordPressPhotoDetailParser.MAX_COMMENTS)
