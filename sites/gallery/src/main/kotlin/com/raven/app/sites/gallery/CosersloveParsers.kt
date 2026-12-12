package com.raven.app.sites.gallery

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeBool
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeLong
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeString
import java.net.URI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

internal data class CosersloveSearchResults(val items: List<MediaItem>, val totalPages: Int?)

internal data class CosersloveAlbumMeta(
    val title: String,
    val coverUrl: String,
    val lastPage: Int,
    val tags: List<TagRef>,
    val author: AuthorRef?,
    val description: String,
)

/**
 * CosersLove page shapes.
 *
 * Feed cards link to video works, but every cover is
 * img.coserslove.com/pic/{albumUuid}/{imageUuid}/md.avif, so the album identity is always present.
 * Album pages paginate at /album/{uuid}/{page} and reveal extra images through a "继续阅读" button
 * that the challenge transport clicks before capturing the HTML.
 */
internal object CosersloveParsers {
    private val ALBUM_PATH = Regex("^/album/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})(?:/\\d+)?/?\$")
    private val VIDEO_PATH = Regex("^/video/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})/?\$")
    private val IMAGE_PATH = Regex("img\\.coserslove\\.com/pic/([0-9a-f-]{36})/([0-9a-f-]{36})/(?:md|lg|xl)\\.avif")
    private val SUPPORTED_LOCALES = setOf("zh", "en", "ja")
    private val ALBUM_ID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    private val QUOTED_UUID = Regex("\"([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\"")
    private val FEED_PAGE_PATH = Regex("^/page/(\\d+)/?\$")
    private val VIDEO_PAGE_PATH = Regex("^/albums/with-video(?:/page/(\\d+))?/?\$")

    fun albumId(url: String): String? = pathOf(url)?.let { path ->
        ALBUM_PATH.matchEntire(path)?.groupValues?.get(1)
    }

    fun videoId(url: String): String? = pathOf(url)?.let { path ->
        VIDEO_PATH.matchEntire(path)?.groupValues?.get(1)
    }

    fun feedSectionAndPage(path: String): Pair<String, Int>? = when {
        path.isEmpty() || path == "/" -> COSERSLOVE_LATEST_SECTION to 1
        FEED_PAGE_PATH.matches(path) ->
            COSERSLOVE_LATEST_SECTION to (FEED_PAGE_PATH.find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 1)
        path == "/albums/with-video" || path == "/albums/with-video/" -> COSERSLOVE_VIDEO_SECTION to 1
        VIDEO_PAGE_PATH.matches(path) ->
            COSERSLOVE_VIDEO_SECTION to (VIDEO_PAGE_PATH.find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 1)
        else -> null
    }

    fun feedPath(section: String?, page: Int?): String? {
        val target = page?.coerceAtLeast(1) ?: 1
        return when (section) {
            COSERSLOVE_VIDEO_SECTION -> if (target <= 1) "albums/with-video" else "albums/with-video/page/" + target
            COSERSLOVE_LATEST_SECTION, null, "" -> if (target <= 1) "" else "page/" + target
            else -> null
        }
    }

    fun canonicalAlbumUrl(albumId: String): String = COSERSLOVE_BASE_URL + "/album/" + albumId

    fun albumPageUrl(albumId: String, page: Int): String =
        if (page <= 1) canonicalAlbumUrl(albumId) else canonicalAlbumUrl(albumId) + "/" + page

    fun imageUrl(albumId: String, imageId: String, variant: String): String =
        "https://" + COSERSLOVE_MEDIA_HOST + "/pic/" + albumId + "/" + imageId + "/" + variant + ".avif"

    fun parseCards(doc: Document): List<MediaItem> =
        doc.select("article.masonry-item").mapNotNull { card ->
            val img = card.selectFirst("img[src*='" + COSERSLOVE_MEDIA_HOST + "/pic/']") ?: return@mapNotNull null
            val cover = img.absUrl("src").ifBlank { img.attr("src") }
            val albumId = IMAGE_PATH.find(cover)?.groupValues?.get(1) ?: return@mapNotNull null
            val title = img.attr("alt").trim().ifBlank { card.text().trim() }
            if (title.isBlank()) return@mapNotNull null
            MediaItem(
                siteId = SiteId.COSERSLOVE,
                id = albumId,
                url = canonicalAlbumUrl(albumId),
                kind = MediaKind.PHOTO,
                title = title,
                coverUrl = cover,
                author = authorOf(card),
            )
        }.distinctBy { it.id }

    /** `/api/search.json` payload: album cards plus the server's own page count. */
    fun parseSearchResults(body: String): CosersloveSearchResults {
        val root = try {
            Json.parseToJsonElement(body)
        } catch (error: IllegalArgumentException) {
            throw SiteException.ParseError("CosersLove 搜索返回的 JSON 格式异常", SiteId.COSERSLOVE, error)
        } as? JsonObject ?: throw SiteException.ParseError("CosersLove 搜索返回的数据格式异常", SiteId.COSERSLOVE)
        val items = root.safeArray("data").orEmpty().mapNotNull { entry ->
            val album = entry as? JsonObject ?: return@mapNotNull null
            val id = album.safeString("id")
            if (!ALBUM_ID.matches(id)) return@mapNotNull null
            val title = album.safeString("title").ifBlank { return@mapNotNull null }
            MediaItem(
                siteId = SiteId.COSERSLOVE,
                id = id,
                url = canonicalAlbumUrl(id),
                kind = MediaKind.PHOTO,
                title = title,
                coverUrl = album.safeString("cover_cf_image_id")
                    .takeIf { it.startsWith("https://" + COSERSLOVE_MEDIA_HOST + "/") }.orEmpty(),
                pageCount = album.safeInt("image_count")?.takeIf { it > 0 },
                views = album.safeLong("view_count"),
                likes = album.safeLong("like_count"),
                author = searchAuthor(album.safeObject("coser")),
                extra = if (album.safeBool("has_video")) mapOf("badge" to GALLERY_VIDEO_BADGE) else emptyMap(),
            )
        }.distinctBy { it.id }
        val totalPages = root.safeObject("pagination")?.safeInt("total_pages")?.takeIf { it > 0 }
        return CosersloveSearchResults(items, totalPages)
    }

    private fun searchAuthor(coser: JsonObject?): AuthorRef? {
        val id = coser?.safeString("id").orEmpty()
        val name = coser?.safeString("name").orEmpty()
        if (id.isBlank() || name.isBlank()) return null
        return AuthorRef(id = id, name = name, url = COSERSLOVE_BASE_URL + "/coser/" + id)
    }

    fun parseAlbum(doc: Document, albumId: String): CosersloveAlbumMeta {
        val title = doc.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotBlank() }
            ?: doc.title().substringBefore(" - ").trim().ifBlank { albumId }
        val cover = doc.selectFirst("img[src*='" + COSERSLOVE_MEDIA_HOST + "/pic/" + albumId + "/']")
            ?.let { it.absUrl("src").ifBlank { it.attr("src") } }
            .orEmpty()
        val lastPage = doc.selectFirst("a[aria-label='Last page']")?.attr("href")
            ?.substringAfterLast('/')?.toIntOrNull()?.takeIf { it > 1 } ?: 1
        val tags = doc.select("a[href^='/tag/']").mapNotNull { link ->
            val slug = link.attr("href").removePrefix("/tag/").trim('/')
            val label = link.text().trim()
            if (slug.isBlank() || label.isBlank()) null
            else TagRef(slug = slug, label = label, url = COSERSLOVE_BASE_URL + "/tag/" + slug)
        }.distinctBy { it.slug }
        val description = doc.selectFirst("meta[name=description]")?.attr("content").orEmpty()
        return CosersloveAlbumMeta(
            title = title,
            coverUrl = cover,
            lastPage = lastPage,
            tags = tags,
            author = authorOf(doc),
            description = description,
        )
    }

    fun extractImageIds(html: String, albumId: String): List<String> =
        IMAGE_PATH.findAll(html)
            .filter { it.groupValues[1] == albumId }
            .map { it.groupValues[2] }
            .distinct()
            .toList()

    fun parseImageUrl(url: String): Pair<String, String>? =
        IMAGE_PATH.find(url)?.let { it.groupValues[1] to it.groupValues[2] }

    fun localeOf(doc: Document): String {
        val lang = doc.selectFirst("html")?.attr("lang").orEmpty().substringBefore('-').lowercase()
        return if (lang in SUPPORTED_LOCALES) lang else "zh"
    }

    fun continueRequestBody(albumId: String, page: Int, locale: String): String =
        "{\"albumId\":\"" + albumId + "\",\"page\":" + page + ",\"locale\":\"" + locale + "\"}"

    /** Reads the extra images returned by `/api/reading/continue`, tolerating URL or bare-id payloads. */
    fun extractContinueImageIds(body: String, albumId: String): List<String> {
        val text = body.replace("\\/", "/")
        val picPath = Regex("/pic/" + Regex.escape(albumId) + "/([0-9a-f-]{36})/")
        val fromUrls = picPath.findAll(text).map { it.groupValues[1] }.distinct().toList()
        if (fromUrls.isNotEmpty() || !text.trimStart().let { it.startsWith("{") || it.startsWith("[") }) return fromUrls
        return QUOTED_UUID.findAll(text).map { it.groupValues[1] }.filter { it != albumId }.distinct().toList()
    }

    fun albumLink(doc: Document): String? =
        doc.selectFirst("a[href^='/album/']")?.attr("href")?.let { albumId(it) }

    private fun authorOf(scope: Element): AuthorRef? {
        val link = scope.selectFirst("a[href^='/coser/']") ?: return null
        val name = link.text().trim().ifBlank { return null }
        val id = link.attr("href").removePrefix("/coser/").trim('/').ifBlank { return null }
        return AuthorRef(id = id, name = name, url = COSERSLOVE_BASE_URL + "/coser/" + id)
    }

    private fun pathOf(url: String): String? = runCatching { URI(url).path }.getOrNull()
}
