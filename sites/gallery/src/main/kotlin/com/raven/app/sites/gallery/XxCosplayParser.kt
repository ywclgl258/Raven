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

/** Inline album video clip: CDN stream URL plus its poster image. */
internal data class XxVideoClip(val src: String, val posterUrl: String?)

internal object XxCosplayParser {
    const val MEDIA_HOST = "media.xxcosplay.com"
    private const val ALBUM_CARD = "a.break-inside-avoid[href]"
    private const val PHOTO_LINK = "main article > [data-controller=lightbox] a[data-src]"
    private const val VIDEO_ENTRY =
        "main article [data-controller=video-player], main article video"
    private const val IMAGE_COUNT = "span[aria-label$=images], span[aria-label$=image]"
    private const val VIDEO_COUNT = "span[aria-label$=videos], span[aria-label$=video]"
    private val VIDEO_EXTENSIONS = listOf(".mp4", ".m3u8", ".webm", ".mov", ".m4v")
    private val siteId get() = SiteId.XXCOSPLAY

    fun feed(document: Document, request: FeedRequest, fromCache: Boolean): FeedPage {
        val albums = cards(document, "main $ALBUM_CARD")
        if (albums.isEmpty() && !isEmptyResult(document, request)) {
            throw SiteException.ParseError("XXCosplay 未找到可识别的作品列表", siteId)
        }
        val title = if (request.query.isNullOrBlank() && request.category.isNullOrBlank()) {
            "最新作品"
        } else {
            document.selectFirst("main h1")?.text()
        }
        return numberedFeedPage(albums, request.page, lastPage(document), title, fromCache)
    }

    fun detail(document: Document, album: ResolvedLink.Gallery): GalleryDetail {
        val finalAlbum = XxCosplayRoutes.resolve(document.location()) as? ResolvedLink.Gallery
        if (finalAlbum?.id != album.id) {
            throw SiteException.ParseError("XXCosplay 详情地址与所选作品不匹配", siteId)
        }
        val header = document.selectFirst("main article > header")
        val title = header?.selectFirst("h1")?.text()?.takeIf { it.isNotBlank() }
            ?: throw SiteException.ParseError("XXCosplay 未找到作品标题", siteId)
        val pages = photoPages(document, album.canonicalUrl)
        val clips = videoClips(document)
        if (pages.isEmpty() && clips.isEmpty()) {
            throw SiteException.ParseError("XXCosplay 未找到可浏览的图片或视频", siteId)
        }

        val authors = references(header, XxCosplayRoutes.ARTISTS).map {
            AuthorRef(id = it.id, name = it.title, role = "cosplayer", url = it.url)
        }
        val tags = references(header, XxCosplayRoutes.TAGS).map {
            TagRef(slug = it.id, label = it.title, url = it.url)
        }
        val cover = document.selectFirst("meta[property=og:image]")
            ?.let { mediaUrl(it.attr("content"), it.baseUri(), video = false) }
            ?: pages.firstOrNull()?.imageUrl
        val first = pages.firstOrNull()
        val width = first?.width
        val height = first?.height
        return GalleryDetail(
            item = MediaItem(
                siteId = siteId,
                id = album.id,
                url = album.canonicalUrl,
                kind = MediaKind.PHOTO,
                title = title,
                coverUrl = cover.orEmpty(),
                coverAspectRatio = if (width != null && height != null) width.toFloat() / height else null,
                pageCount = pages.size.takeIf { it > 0 },
                author = authors.firstOrNull(),
                tags = tags,
            ),
            description = document.selectFirst("main article > footer [data-controller=truncate]")?.text().orEmpty(),
            pageCount = pages.size,
            pages = pages,
            tags = tags,
            authors = authors,
            embeddedVideos = videoItems(clips, album, title, cover.orEmpty()),
            related = cards(document, "main article > section $ALBUM_CARD").filter { it.id != album.id },
        )
    }

    /**
     * Album-ordered video clips; the first clip maps to fragment #video-1.
     *
     * The live site renders each clip as a `[data-controller=video-player]` box whose
     * `data-video-player-src-value` holds the CDN playlist and whose poster is a sibling `<img>`;
     * the `<video>` element itself stays empty until playback. Plain `<video src|source>` markup is
     * still accepted for fallback pages and fixtures.
     */
    fun videoClips(document: Document): List<XxVideoClip> =
        document.select(VIDEO_ENTRY).mapNotNull { element ->
            if (element.attr("data-controller") == "video-player") {
                val src = mediaUrl(
                    element.attr("data-video-player-src-value"),
                    element.baseUri(),
                    video = true,
                ) ?: return@mapNotNull null
                val poster = element.selectFirst("img[src]")?.attr("src")
                    ?.let { mediaUrl(it, element.baseUri(), video = false) }
                XxVideoClip(src = src, posterUrl = poster)
            } else {
                val raw = element.selectFirst("source[src]")?.attr("src").orEmpty()
                    .ifBlank { element.attr("src") }
                val src = mediaUrl(raw, element.baseUri(), video = true) ?: return@mapNotNull null
                val poster = mediaUrl(element.attr("poster"), element.baseUri(), video = false)
                    ?: element.parent()?.selectFirst("img[src]")?.attr("src")
                        ?.let { mediaUrl(it, element.baseUri(), video = false) }
                XxVideoClip(src = src, posterUrl = poster)
            }
        }.distinctBy { it.src }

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

    private fun videoItems(
        clips: List<XxVideoClip>,
        album: ResolvedLink.Gallery,
        albumTitle: String,
        fallbackCover: String,
    ): List<MediaItem> = clips.mapIndexed { index, clip ->
        val number = index + 1
        MediaItem(
            siteId = siteId,
            id = XxCosplayRoutes.videoId(album.id, number),
            url = XxCosplayRoutes.videoUrl(album.canonicalUrl, number),
            kind = MediaKind.VIDEO,
            title = if (clips.size == 1) albumTitle else albumTitle + " · 视频 " + number,
            coverUrl = clip.posterUrl ?: fallbackCover,
        )
    }

    private fun photoPages(document: Document, canonicalUrl: String): List<GalleryPage> = buildList {
        val seen = HashSet<String>()
        for (link in document.select(PHOTO_LINK)) {
            val imageUrl = mediaUrl(link.attr("data-src"), link.baseUri(), video = false)
                ?: mediaUrl(link.attr("href"), link.baseUri(), video = false) ?: continue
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

    private fun cards(document: Document, selector: String): List<MediaItem> =
        document.select(selector).mapNotNull { card ->
            val album = XxCosplayRoutes.resolve(card.absUrl("href")) as? ResolvedLink.Gallery
                ?: return@mapNotNull null
            val title = card.selectFirst("h3")?.text()?.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val img = card.selectFirst("img")
            val imageLabel = card.selectFirst(IMAGE_COUNT)?.attr("aria-label")
            val imageCount = count(imageLabel)
            val videoCount = count(card.selectFirst(VIDEO_COUNT)?.attr("aria-label"))
            // A card that only advertises videos is a playable work, not an unreadable photo album.
            val videoOnly = (videoCount ?: 0) > 0 && (imageLabel == null || imageCount == 0)
            MediaItem(
                siteId = siteId,
                id = if (videoOnly) XxCosplayRoutes.videoId(album.id, 1) else album.id,
                url = if (videoOnly) XxCosplayRoutes.videoUrl(album.canonicalUrl, 1) else album.canonicalUrl,
                kind = if (videoOnly) MediaKind.VIDEO else MediaKind.PHOTO,
                title = title,
                coverUrl = coverUrl(img).orEmpty(),
                coverAspectRatio = GalleryUrlUtils.extractAspectRatio(img),
                pageCount = imageCount,
                extra = mediaBadge(videoOnly, videoCount, imageCount),
            )
        }.distinctBy { it.id }

    private fun mediaBadge(videoOnly: Boolean, videoCount: Int?, imageCount: Int?): Map<String, String> {
        if (videoOnly) return mapOf("badge" to GALLERY_VIDEO_ONLY_BADGE)
        if ((videoCount ?: 0) > 0) return mapOf("badge" to GALLERY_VIDEO_BADGE)
        return if ((imageCount ?: 0) > 0) mapOf("badge" to "图片") else emptyMap()
    }

    private fun references(header: Element?, section: String): List<DirectoryEntry> =
        header?.select("a[href]")?.mapNotNull { collectionEntry(it, section, it.text()) }
            .orEmpty().distinctBy { it.id }

    private fun collectionEntry(link: Element, section: String, title: String): DirectoryEntry? {
        if (title.isBlank()) return null
        val request = (XxCosplayRoutes.resolve(link.absUrl("href")) as? ResolvedLink.Feed)?.request
            ?: return null
        val slug = request.category?.takeIf { request.section == section } ?: return null
        return DirectoryEntry(siteId, slug, title, XxCosplayRoutes.collectionUrl(section, slug), kind = request.scope)
    }

    private fun lastPage(document: Document): Int? {
        val current = XxCosplayRoutes.siteUri(document.location()) ?: return null
        val query = GalleryUrlUtils.queryParameter(current, "q")
        val currentPath = current.rawPath.orEmpty().trimEnd('/')
        return document.select("main nav.pagy.series-nav a[href]").mapNotNull { link ->
            val uri = XxCosplayRoutes.siteUri(link.absUrl("href")) ?: return@mapNotNull null
            if (uri.rawPath.orEmpty().trimEnd('/') != currentPath ||
                GalleryUrlUtils.queryParameter(uri, "q") != query
            ) {
                return@mapNotNull null
            }
            GalleryUrlUtils.queryParameter(uri, "page")?.toIntOrNull()
        }.maxOrNull()
    }

    /**
     * A scoped search or artist/tag collection page legitimately renders no album cards;
     * the unscoped latest feed must still fail loudly when the markup changes.
     */
    private fun isEmptyResult(document: Document, request: FeedRequest): Boolean {
        val scoped = !request.query.isNullOrBlank() || !request.category.isNullOrBlank()
        if (!scoped) return false
        if (document.select("main > p").any { it.ownText().contains("No results", ignoreCase = true) }) return true
        return document.selectFirst("main h1") != null
    }

    private fun count(label: String?): Int? = label?.substringBefore(' ')?.replace(",", "")?.toIntOrNull()

    private fun coverUrl(img: Element?): String? = img?.let {
        GalleryUrlUtils.extractImgElementUrl(it, it.baseUri())?.takeIf { url -> isMediaUrl(url, video = false) }
    }

    private fun mediaUrl(raw: String, baseUrl: String, video: Boolean): String? =
        GalleryUrlUtils.resolveAbsoluteUrl(raw, baseUrl)?.takeIf { isMediaUrl(it, video) }

    private fun isMediaUrl(url: String, video: Boolean): Boolean {
        val uri = GalleryUrlUtils.parseUri(url) ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null) return false
        if (!uri.host.equals(MEDIA_HOST, ignoreCase = true)) return false
        if (uri.port != -1 && uri.port != 443) return false
        if (!video) return GalleryUrlUtils.isLikelyImageHref(url)
        val path = uri.rawPath.orEmpty().lowercase()
        return VIDEO_EXTENSIONS.any { path.endsWith(it) }
    }
}
