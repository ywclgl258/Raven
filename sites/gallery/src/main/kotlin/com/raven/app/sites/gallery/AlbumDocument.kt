package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.publicMediaUrl

// Explicit empty archive, followed by the normal navigation frame.
internal const val EMPTY_GALLERY_LISTING = -2

internal class AlbumDocument(
    val title: String,
    val heading: String,
    val headings: String,
    val links: List<String>,
    val initial: List<String>,
    val metadata: ExtractedGalleryMetadata,
    val cards: List<MediaItem>,
)

internal fun AlbumRoutes.albumDocument(page: GalleryHttpPage, detail: Boolean): AlbumDocument {
    val native = rustAlbumDocument(page, detail)
    if (native == null) {
        throw SiteException.ParseError(if (detail) "未找到图集标题" else "未找到作品列表", descriptor.id)
    }
    return native
}

private fun RustParsers.Frame.countRows(): Int = int().also { require(it in 0..80_000) }

internal fun AlbumRoutes.albumParser(detail: Boolean): SitePageParser {
    val buondua = descriptor.id == SiteId.BUONDUA
    val kind = when {
        buondua && detail -> 230
        detail -> 229
        buondua -> 228
        else -> 227
    }
    // Always request the optional base href, including for pages without a base element.
    return SitePageParser(kind, suffix = { int(1) }) { text(imageSelector) }
}

internal fun AlbumRoutes.rustAlbumDocument(page: GalleryHttpPage, detail: Boolean): AlbumDocument? {
    val buondua = descriptor.id == SiteId.BUONDUA
    val parsed = albumParser(detail).decode(page.html, page.parsedFrame) {
        val base = text().takeIf { it.isNotBlank() }
            ?.let { GalleryUrlUtils.resolveAbsoluteUrl(it, page.location) } ?: page.location
        fun resolveUrl(href: String): String {
            // URI.resolve("?page=2") drops the last segment. Jsoup retains the current document path.
            val value = href.trim()
            val raw = if (value.startsWith('?')) base.substringBefore('#').substringBefore('?') + value else value
            return GalleryUrlUtils.resolveAbsoluteUrl(raw, base).orEmpty()
        }
        fun RustParsers.Frame.references(): List<Pair<String, String>> = List(countRows()) {
            resolveUrl(text()) to text()
        }
        fun RustParsers.Frame.imageUrl(): String? {
            val raw = imageSources(base).firstOrNull { !GalleryUrlUtils.isLikelyAdOrIconUrl(it) }
            return descriptor.publicMediaUrl(base, raw)?.takeUnless(GalleryUrlUtils::isLikelyAdOrIconUrl)
        }
        fun RustParsers.Frame.cover(): String? {
            val image = imageUrl()
            val background = text()
            return image ?: descriptor.publicMediaUrl(base, background)
        }

        val title = if (detail) text() else ""
        val heading = if (detail) text() else ""
        val headings = if (detail) text() else ""
        val info = if (detail) metadata(references()) else ExtractedGalleryMetadata()
        val initial = if (detail) List(countRows()) { imageUrl() }.filterNotNull().distinct() else emptyList()
        val covers = hashMapOf<String, String>()
        val header = int()
        val empty = !detail && header == EMPTY_GALLERY_LISTING
        val linkCount = if (empty) countRows() else header.also { require(it in 0..80_000) }
        val links = List(linkCount) {
            val url = resolveUrl(text())
            if (buondua) cover()?.let { covers.putIfAbsent(url, it) }
            url
        }
        val cards = buildList<MediaItem> {
            while (hasRemaining()) {
                val url = resolveUrl(text())
                val name = text()
                val fallback = cover()
                val thumb = covers[url] ?: fallback.orEmpty()
                val count = int().takeIf { it >= 0 }
                val tags = tagLinks(references())
                if (name.isBlank()) continue
                when (val work = resolve(url)) {
                    is ResolvedLink.Gallery -> add(MediaItem(
                        descriptor.id, work.id, work.canonicalUrl, MediaKind.PHOTO, name, thumb, pageCount = count, tags = tags,
                    ))
                    is ResolvedLink.Video -> if (!buondua) add(MediaItem(
                        descriptor.id, work.id, work.canonicalUrl, MediaKind.VIDEO, name, thumb,
                    ))
                    else -> Unit
                }
            }
        }
        AlbumDocument(title, heading, headings, links, initial, info, cards) to empty
    }
    if (parsed == null) return null
    val (album, explicitEmpty) = parsed
    if (!detail) return album.takeIf { explicitEmpty || it.cards.isNotEmpty() }
    if (album.title.isBlank()) return null
    validateHeading(album.heading, page.location)
    if (album.initial.isEmpty()) throw SiteException.ParseError("图集分页没有可浏览的图片", descriptor.id)
    return album
}

internal fun AlbumRoutes.tagLinks(links: List<Pair<String, String>>): List<TagRef> =
    links.mapNotNull { (url, label) ->
        val request = (resolve(url) as? ResolvedLink.Feed)?.request ?: return@mapNotNull null
        val slug = request.query?.takeIf { request.scope == SearchScope.TAG } ?: return@mapNotNull null
        TagRef(slug, label.ifBlank { slug }, "tag", requireFeedUrl(request))
    }.distinctBy { it.slug }
