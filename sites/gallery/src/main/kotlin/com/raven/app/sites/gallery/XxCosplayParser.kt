package com.raven.app.sites.gallery

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.numberedFeedPage
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

internal object XxCosplayParser {
    const val MEDIA_HOST = "media.xxcosplay.com"
    private const val ALBUM_CARD = "a.break-inside-avoid[href]"
    private const val PHOTO_LINK = "main article > [data-controller=lightbox] a[data-src]"
    private const val IMAGE_COUNT = "span[aria-label$=images], span[aria-label$=image]"
    private const val VIDEO_COUNT = "span[aria-label$=videos], span[aria-label$=video]"
    private val siteId get() = SiteId.XXCOSPLAY

    fun feed(document: Document, request: FeedRequest, fromCache: Boolean): FeedPage {
        val albums = cards(document, "main $ALBUM_CARD")
        val isEmptySearch = !request.query.isNullOrBlank() &&
            document.select("main > p").any { it.ownText() == "No results found." }
        if (albums.isEmpty() && !isEmptySearch) {
            throw SiteException.ParseError("XXCosplay 未找到可识别的图集列表", siteId)
        }
        val title = if (request.query.isNullOrBlank() && request.category.isNullOrBlank()) {
            "最新图集"
        } else {
            document.selectFirst("main h1")?.text()
        }
        return numberedFeedPage(albums.photoItems(), request.page, lastPage(document), title, fromCache)
    }

    fun detail(document: Document, album: ResolvedLink.Gallery): GalleryDetail {
        val finalAlbum = XxCosplayRoutes.resolve(document.location()) as? ResolvedLink.Gallery
        if (finalAlbum?.id != album.id) {
            throw SiteException.ParseError("XXCosplay 详情地址与所选图集不匹配", siteId)
        }
        val header = document.selectFirst("main article > header")
        val title = header?.selectFirst("h1")?.text()?.takeIf { it.isNotBlank() }
            ?: throw SiteException.ParseError("XXCosplay 未找到图集标题", siteId)
        val pages = photoPages(document, album.canonicalUrl)
        if (pages.isEmpty()) throw SiteException.ParseError("XXCosplay 未找到可浏览的图片", siteId)

        val authors = references(header, XxCosplayRoutes.ARTISTS).map {
            AuthorRef(id = it.id, name = it.title, role = "cosplayer", url = it.url)
        }
        val tags = references(header, XxCosplayRoutes.TAGS).map {
            TagRef(slug = it.id, label = it.title, url = it.url)
        }
        val cover = document.selectFirst("meta[property=og:image]")
            ?.let { mediaUrl(it.attr("content"), it.baseUri()) }
        val first = pages.first()
        val width = first.width
        val height = first.height
        return GalleryDetail(
            item = MediaItem(
                siteId = siteId,
                id = album.id,
                url = album.canonicalUrl,
                kind = MediaKind.PHOTO,
                title = title,
                coverUrl = cover ?: first.imageUrl,
                coverAspectRatio = if (width != null && height != null) width.toFloat() / height else null,
                pageCount = pages.size,
                author = authors.firstOrNull(),
                tags = tags,
            ),
            description = document.selectFirst("main article > footer [data-controller=truncate]")?.text().orEmpty(),
            pageCount = pages.size,
            pages = pages,
            tags = tags,
            authors = authors,
            related = cards(document, "main article > section $ALBUM_CARD").photoItems().filter { it.id != album.id },
        )
    }

    fun directory(document: Document, section: String): List<DirectoryEntry> {
        val selector = if (section == XxCosplayRoutes.ARTISTS) {
            "main article a.break-inside-avoid[href]"
        } else {
            "main article .grid a[href]"
        }
        return document.select(selector).mapNotNull { link ->
            val title = link.selectFirst("p")?.text().orEmpty()
            val entry = collectionEntry(link, section, title) ?: return@mapNotNull null
            entry.copy(
                coverUrl = coverUrl(link.selectFirst("img")).orEmpty(),
                itemCount = count(link.selectFirst("span, p + p")?.text()),
            )
        }.distinctBy { it.id }
    }

    private fun photoPages(document: Document, canonicalUrl: String): List<GalleryPage> = buildList {
        val seen = HashSet<String>()
        for (link in document.select(PHOTO_LINK)) {
            val imageUrl = mediaUrl(link.attr("data-src"), link.baseUri())
                ?: mediaUrl(link.attr("href"), link.baseUri()) ?: continue
            if (!seen.add(imageUrl)) continue
            val img = link.selectFirst("img")
            val index = size + 1
            add(
                GalleryPage(
                    index = index,
                    pageUrl = PhotoPageAddress.encode(canonicalUrl, index, contentPage = 1, offset = size),
                    imageUrl = imageUrl,
                    thumbUrl = coverUrl(img)?.takeIf { it != imageUrl },
                    width = img?.attr("width")?.toIntOrNull()?.takeIf { it > 0 },
                    height = img?.attr("height")?.toIntOrNull()?.takeIf { it > 0 },
                ),
            )
        }
    }

    private fun cards(document: Document, selector: String): List<AlbumCard> =
        document.select(selector).mapNotNull { card ->
            val album = XxCosplayRoutes.resolve(card.absUrl("href")) as? ResolvedLink.Gallery ?: return@mapNotNull null
            val title = card.selectFirst("h3")?.text()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val img = card.selectFirst("img")
            val imageLabel = card.selectFirst(IMAGE_COUNT)?.attr("aria-label")
            val imageCount = count(imageLabel)
            val videoCount = count(card.selectFirst(VIDEO_COUNT)?.attr("aria-label"))
            AlbumCard(
                item = MediaItem(
                    siteId = siteId,
                    id = album.id,
                    url = album.canonicalUrl,
                    kind = MediaKind.PHOTO,
                    title = title,
                    coverUrl = coverUrl(img).orEmpty(),
                    coverAspectRatio = GalleryUrlUtils.extractAspectRatio(img),
                    pageCount = imageCount,
                ),
                videoOnly = (videoCount ?: 0) > 0 && (imageLabel == null || imageCount == 0),
            )
        }

    private data class AlbumCard(val item: MediaItem, val videoOnly: Boolean)

    private fun List<AlbumCard>.photoItems(): List<MediaItem> =
        asSequence().filterNot { it.videoOnly }.map { it.item }.distinctBy { it.id }.toList()

    private fun references(header: Element, section: String): List<DirectoryEntry> =
        header.select("a[href]").mapNotNull { collectionEntry(it, section, it.text()) }.distinctBy { it.id }

    private fun collectionEntry(link: Element, section: String, title: String): DirectoryEntry? {
        if (title.isBlank()) return null
        val request = (XxCosplayRoutes.resolve(link.absUrl("href")) as? ResolvedLink.Feed)?.request ?: return null
        val slug = request.category?.takeIf { request.section == section } ?: return null
        return DirectoryEntry(siteId, slug, title, XxCosplayRoutes.collectionUrl(section, slug), kind = request.scope)
    }

    private fun lastPage(document: Document): Int? {
        val current = XxCosplayRoutes.siteUri(document.location()) ?: return null
        val query = GalleryUrlUtils.queryParameter(current, "q")
        return document.select("main nav.pagy.series-nav a[href]").mapNotNull { link ->
            val uri = XxCosplayRoutes.siteUri(link.absUrl("href")) ?: return@mapNotNull null
            if (uri.rawPath != current.rawPath || GalleryUrlUtils.queryParameter(uri, "q") != query) return@mapNotNull null
            GalleryUrlUtils.queryParameter(uri, "page")?.toIntOrNull()
        }.maxOrNull()
    }

    private fun count(label: String?): Int? = label?.substringBefore(' ')?.replace(",", "")?.toIntOrNull()

    private fun coverUrl(img: Element?): String? = img?.let {
        GalleryUrlUtils.extractImgElementUrl(it, it.baseUri())?.takeIf(::isPhotoUrl)
    }

    private fun mediaUrl(raw: String, baseUrl: String): String? =
        GalleryUrlUtils.resolveAbsoluteUrl(raw, baseUrl)?.takeIf(::isPhotoUrl)

    private fun isPhotoUrl(url: String): Boolean {
        val uri = GalleryUrlUtils.parseUri(url) ?: return false
        return uri.scheme.equals("https", ignoreCase = true) && uri.rawUserInfo == null &&
            uri.host.equals(MEDIA_HOST, ignoreCase = true) && (uri.port == -1 || uri.port == 443) &&
            GalleryUrlUtils.isLikelyImageHref(url)
    }
}
