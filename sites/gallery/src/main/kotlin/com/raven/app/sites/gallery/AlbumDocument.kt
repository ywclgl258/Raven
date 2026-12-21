package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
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
    if (native != null) return native

    val doc = page.document()
    val title = if (detail) doc.selectFirst("h1, .page-header h2, .article-header h2")?.text().orEmpty().ifBlank { doc.title() } else ""
    if (detail && title.isBlank()) throw SiteException.ParseError("未找到图集标题", descriptor.id)
    val links = if (detail && descriptor.id == SiteId.PIXIBB) "a.post-page-numbers, .page-links a" else "a[href]"
    val cards = items(doc)
    if (!detail && cards.isEmpty() && !isEmptySearch(doc)) throw SiteException.ParseError(
        "未找到作品列表", descriptor.id,
    )
    return AlbumDocument(
        title = title,
        heading = if (detail) doc.selectFirst("h1")?.text().orEmpty() else "",
        headings = if (detail) doc.select("h1, h2, title").text() else "",
        links = doc.select(links).eachAttr("abs:href"),
        initial = if (detail) images(doc) else emptyList(),
        metadata = if (detail) metadata(doc) else ExtractedGalleryMetadata(),
        cards = cards,
    )
}

private fun RustParsers.Frame.countRows(): Int = int().also { require(it in 0..80_000) }

internal fun AlbumRoutes.rustAlbumDocument(page: GalleryHttpPage, detail: Boolean): AlbumDocument? {
    if (!RustParsers.available) return null
    val buondua = descriptor.id == SiteId.BUONDUA
    val kind = when {
        buondua && detail -> 230
        detail -> 229
        buondua -> 228
        else -> 227
    }
    val base = page.location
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
    return RustParsers.request(kind, {
        text(imageSelector)
        text(page.html)
    }) {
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
        require(!empty || !hasRemaining())
        val cards = buildList {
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
        if (detail) {
            if (initial.isEmpty() || title.isBlank()) return@request null
            validateHeading(heading, base)
        } else if (cards.isEmpty() && !empty) return@request null
        AlbumDocument(title, heading, headings, links, initial, info, cards)
    }
}

internal fun AlbumRoutes.tagLinks(links: List<Pair<String, String>>): List<TagRef> =
    links.mapNotNull { (url, label) ->
        val request = (resolve(url) as? ResolvedLink.Feed)?.request ?: return@mapNotNull null
        val slug = request.query?.takeIf { request.scope == SearchScope.TAG } ?: return@mapNotNull null
        TagRef(slug, label.ifBlank { slug }, "tag", requireFeedUrl(request))
    }.distinctBy { it.slug }
