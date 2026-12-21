package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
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
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Inline album video clip: CDN stream URL plus its poster image. */
internal data class XxVideoClip(val src: String, val posterUrl: String?)

internal class XxAlbum(val detail: GalleryDetail, val clips: List<XxVideoClip>)

internal class XxArchivePage(val body: String, val location: String, val fromCache: Boolean) {
    fun document(): Document = Jsoup.parse(body, location)
    fun resolve(raw: String): String = GalleryUrlUtils.resolveAbsoluteUrl(raw, location).orEmpty()
}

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

    fun feed(page: XxArchivePage, request: FeedRequest): FeedPage =
        rustFeed(page, request) ?: feed(page.document(), request, page.fromCache)

    internal fun rustFeed(page: XxArchivePage, request: FeedRequest): FeedPage? =
        RustParsers.parseText(219, page.body) {
            val heading = if (int() == 1) text() else null
            val navCount = int().also { require(it in 0..80_000) }
            val pager = List(navCount) { page.resolve(text()) }
            val albums = albumRows(page)
            val title = if (request.query.isNullOrBlank() && request.category.isNullOrBlank()) "最新作品" else heading
            if (albums.isEmpty()) null else numberedFeedPage(
                albums, request.page, lastPage(page.location, pager), title, page.fromCache,
            )
        }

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

    private fun RustParsers.Frame.albumRows(page: XxArchivePage): List<MediaItem> = buildList {
        while (hasRemaining()) {
            val href = page.resolve(text())
            val title = text()
            val cover = mediaUrl(text(), page.location, video = false).orEmpty()
            val width = int()
            val height = int()
            val images = int().takeIf { it >= 0 }
            val videos = int().takeIf { it >= 0 }
            val videoOnly = int() == 1
            val album = XxCosplayRoutes.resolve(href) as? ResolvedLink.Gallery ?: continue
            val ratio = if (width > 0 && height > 0) width.toFloat() / height else null
            add(albumItem(album, title, cover, ratio, images, videos, videoOnly))
        }
    }.distinctBy { it.id }

    fun album(page: XxArchivePage, album: ResolvedLink.Gallery): XxAlbum = rustAlbum(page, album) ?: run {
        val doc = page.document()
        val clips = videoClips(doc)
        XxAlbum(detail(doc, album, clips), clips)
    }

    internal fun rustAlbum(page: XxArchivePage, album: ResolvedLink.Gallery): XxAlbum? {
        verifyAlbum(page.location, album)
        return RustParsers.parseText(224, page.body) {
            val title = text()
            val description = text()
            val cover = mediaUrl(text(), page.location, video = false)
            val refs = List(rowCount()) { page.resolve(text()) to text() }
            val artists = refs.mapNotNull { (href, name) -> collectionEntry(href, XxCosplayRoutes.ARTISTS, name) }.distinctBy { it.id }
            val tags = refs.mapNotNull { (href, name) -> collectionEntry(href, XxCosplayRoutes.TAGS, name) }.distinctBy { it.id }
            val pages = buildList {
                val seen = hashSetOf<String>()
                repeat(rowCount()) {
                    val source = text()
                    val fallback = text()
                    val width = int().takeIf { it > 0 }
                    val height = int().takeIf { it > 0 }
                    val thumb = imageSources(page.location).firstOrNull { !GalleryUrlUtils.isLikelyAdOrIconUrl(it) }
                        ?.takeIf { isMediaUrl(it, video = false) }
                    val image = mediaUrl(source, page.location, video = false)
                        ?: mediaUrl(fallback, page.location, video = false) ?: return@repeat
                    if (!seen.add(image)) return@repeat
                    add(photo(album.canonicalUrl, size, image, thumb, width, height))
                }
            }
            val clips = buildList {
                repeat(rowCount()) {
                    val src = mediaUrl(text(), page.location, video = true)
                    val poster = text()
                    val fallback = text()
                    if (src != null) add(XxVideoClip(
                        src,
                        mediaUrl(poster, page.location, video = false) ?: mediaUrl(fallback, page.location, video = false),
                    ))
                }
            }.distinctBy { it.src }
            val related = albumRows(page)
            if (pages.isEmpty() && clips.isEmpty()) null else XxAlbum(
                buildDetail(album, title, description, pages, clips, artists, tags, cover, related), clips,
            )
        }
    }

    private fun RustParsers.Frame.rowCount() = int().also { require(it in 0..80_000) }

    private fun verifyAlbum(location: String, album: ResolvedLink.Gallery) {
        val finalAlbum = XxCosplayRoutes.resolve(location) as? ResolvedLink.Gallery
        if (finalAlbum?.id != album.id) {
            throw SiteException.ParseError("XXCosplay 详情地址与所选作品不匹配", siteId)
        }
    }

    fun detail(document: Document, album: ResolvedLink.Gallery, clips: List<XxVideoClip> = videoClips(document)): GalleryDetail {
        verifyAlbum(document.location(), album)
        val header = document.selectFirst("main article > header")
        val title = header?.selectFirst("h1")?.text()?.takeIf { it.isNotBlank() }
            ?: throw SiteException.ParseError("XXCosplay 未找到作品标题", siteId)
        val pages = photoPages(document, album.canonicalUrl)
        if (pages.isEmpty() && clips.isEmpty()) {
            throw SiteException.ParseError("XXCosplay 未找到可浏览的图片或视频", siteId)
        }

        return buildDetail(
            album, title, document.selectFirst("main article > footer [data-controller=truncate]")?.text().orEmpty(),
            pages, clips, references(header, XxCosplayRoutes.ARTISTS), references(header, XxCosplayRoutes.TAGS),
            document.selectFirst("meta[property=og:image]")?.let { mediaUrl(it.attr("content"), it.baseUri(), video = false) },
            cards(document, "main article > section $ALBUM_CARD"),
        )
    }

    private fun buildDetail(
        album: ResolvedLink.Gallery,
        title: String,
        description: String,
        pages: List<GalleryPage>,
        clips: List<XxVideoClip>,
        artists: List<DirectoryEntry>,
        labels: List<DirectoryEntry>,
        metaCover: String?,
        related: List<MediaItem>,
    ): GalleryDetail {
        val authors = artists.map {
            AuthorRef(id = it.id, name = it.title, role = "cosplayer", url = it.url)
        }
        val tags = labels.map {
            TagRef(slug = it.id, label = it.title, url = it.url)
        }
        val cover = metaCover ?: pages.firstOrNull()?.imageUrl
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
            description = description,
            pageCount = pages.size,
            pages = pages,
            tags = tags,
            authors = authors,
            embeddedVideos = videoItems(clips, album, title, cover.orEmpty()),
            related = related.filter { it.id != album.id },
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

    fun directory(page: XxArchivePage, section: String): List<DirectoryEntry> {
        val operation = if (section == XxCosplayRoutes.ARTISTS) 220 else 221
        return RustParsers.parseText(operation, page.body) {
            buildList {
                while (hasRemaining()) {
                    val href = page.resolve(text())
                    val label = text()
                    val cover = mediaUrl(text(), page.location, video = false).orEmpty()
                    val count = int().takeIf { it >= 0 }
                    val entry = collectionEntry(href, section, label) ?: continue
                    add(entry.copy(coverUrl = cover, itemCount = count))
                }
            }.distinctBy { it.id }
        } ?: directory(page.document(), section)
    }

    fun directory(document: Document, section: String): List<DirectoryEntry> {
        val selector = if (section == XxCosplayRoutes.ARTISTS) {
            "main article a.break-inside-avoid[href]"
        } else {
            "main article .grid a[href]"
        }
        return document.select(selector).mapNotNull { link ->
            val title = link.selectFirst("p")?.text().orEmpty()
            val entry = collectionEntry(link.absUrl("href"), section, title) ?: return@mapNotNull null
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
            add(photo(
                canonicalUrl, size, imageUrl, coverUrl(img),
                img?.attr("width")?.toIntOrNull()?.takeIf { it > 0 },
                img?.attr("height")?.toIntOrNull()?.takeIf { it > 0 },
            ))
        }
    }

    private fun photo(canonical: String, offset: Int, image: String, thumb: String?, width: Int?, height: Int?) =
        GalleryPage(
            index = offset + 1,
            pageUrl = PhotoPageAddress.encode(canonical, offset + 1, contentPage = 1, offset = offset),
            imageUrl = image,
            thumbUrl = thumb?.takeIf { it != image },
            width = width,
            height = height,
        )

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
            albumItem(album, title, coverUrl(img).orEmpty(), GalleryUrlUtils.extractAspectRatio(img), imageCount, videoCount, videoOnly)
        }.distinctBy { it.id }

    private fun albumItem(
        album: ResolvedLink.Gallery,
        title: String,
        cover: String,
        ratio: Float?,
        imageCount: Int?,
        videoCount: Int?,
        videoOnly: Boolean,
    ) = MediaItem(
        siteId = siteId,
        id = if (videoOnly) XxCosplayRoutes.videoId(album.id, 1) else album.id,
        url = if (videoOnly) XxCosplayRoutes.videoUrl(album.canonicalUrl, 1) else album.canonicalUrl,
        kind = if (videoOnly) MediaKind.VIDEO else MediaKind.PHOTO,
        title = title,
        coverUrl = cover,
        coverAspectRatio = ratio,
        pageCount = imageCount,
        extra = mediaBadge(videoOnly, videoCount, imageCount),
    )

    private fun mediaBadge(videoOnly: Boolean, videoCount: Int?, imageCount: Int?): Map<String, String> {
        if (videoOnly) return mapOf("badge" to GALLERY_VIDEO_ONLY_BADGE)
        if ((videoCount ?: 0) > 0) return mapOf("badge" to GALLERY_VIDEO_BADGE)
        return if ((imageCount ?: 0) > 0) mapOf("badge" to "图片") else emptyMap()
    }

    private fun references(header: Element?, section: String): List<DirectoryEntry> =
        header?.select("a[href]")?.mapNotNull { collectionEntry(it.absUrl("href"), section, it.text()) }
            .orEmpty().distinctBy { it.id }

    private fun collectionEntry(href: String, section: String, title: String): DirectoryEntry? {
        if (title.isBlank()) return null
        val request = (XxCosplayRoutes.resolve(href) as? ResolvedLink.Feed)?.request
            ?: return null
        val slug = request.category?.takeIf { request.section == section } ?: return null
        return DirectoryEntry(siteId, slug, title, XxCosplayRoutes.collectionUrl(section, slug), kind = request.scope)
    }

    private fun lastPage(document: Document): Int? =
        lastPage(document.location(), document.select("main nav.pagy.series-nav a[href]").eachAttr("abs:href"))

    private fun lastPage(location: String, links: List<String>): Int? {
        val current = XxCosplayRoutes.siteUri(location) ?: return null
        val query = GalleryUrlUtils.queryParameter(current, "q")
        val currentPath = current.rawPath.orEmpty().trimEnd('/')
        return links.mapNotNull { link ->
            val uri = XxCosplayRoutes.siteUri(link) ?: return@mapNotNull null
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
