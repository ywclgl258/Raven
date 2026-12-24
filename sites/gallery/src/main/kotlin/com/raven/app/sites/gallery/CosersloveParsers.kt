package com.raven.app.sites.gallery

import com.raven.app.core.common.RustParsers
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal data class CosersloveSearchResults(val items: List<MediaItem>, val totalPages: Int?)

internal data class CosersloveCards(val items: List<MediaItem>, val hasNextPage: Boolean, val coserTitle: String)

internal data class CosersloveAlbumMeta(
    val title: String,
    val coverUrl: String,
    val lastPage: Int,
    val locale: String,
    val tags: List<TagRef>,
    val author: AuthorRef?,
    val description: String,
    val related: List<MediaItem>,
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
    private const val UUID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
    private val ALBUM_PATH = Regex("/album/($UUID)(?:/\\d+)?/?")
    private val VIDEO_PATH = Regex("/video/($UUID)/?")
    private val COSER_PATH = Regex("/coser/($UUID)(?:/page/(\\d+))?/?")
    private val LEGACY_STREAM = Regex("https://img\\.coserslove\\.com/videos/($UUID)/[A-Za-z0-9_-]+/master\\.m3u8")
    private val STREAM_SEGMENT = Regex("[A-Za-z0-9_~-][A-Za-z0-9_.~-]*")
    private val IMAGE_PATH = Regex("https://img\\.coserslove\\.com/pic/($UUID)/($UUID)/(?:md|lg|xl)\\.avif")
    private val ALBUM_ID = Regex(UUID)
    private val FEED_PAGE_PATH = Regex("^/page/(\\d+)/?\$")
    private val VIDEO_PAGE_PATH = Regex("^/albums/with-video(?:/page/(\\d+))?/?\$")

    fun albumId(url: String): String? = pathOf(url)?.let { path ->
        ALBUM_PATH.matchEntire(path)?.groupValues?.get(1)
    }

    fun coserId(url: String): String? = pathOf(url)?.let { path ->
        COSER_PATH.matchEntire(path)?.groupValues?.get(1)
    }

    fun coserPage(url: String): Int = pathOf(url)?.let { path ->
        COSER_PATH.matchEntire(path)?.groupValues?.get(2)?.toIntOrNull()
    }?.takeIf { it > 0 } ?: 1

    /** True when a search term is a coser/album UUID rather than a human-readable keyword. */
    fun isUuid(value: String): Boolean = ALBUM_ID.matches(value.trim())

    fun canonicalCoserUrl(coserId: String): String = "$COSERSLOVE_BASE_URL/coser/$coserId"

    fun coserFeedUrl(coserId: String, page: Int): String =
        if (page <= 1) canonicalCoserUrl(coserId) else canonicalCoserUrl(coserId) + "/page/" + page

    fun videoId(url: String): String? = pathOf(url)?.let { path ->
        VIDEO_PATH.matchEntire(path)?.groupValues?.get(1)
    }

    fun legacyStreamId(url: String): String? = LEGACY_STREAM.matchEntire(url)?.groupValues?.get(1)

    // Published content_loc is a media path, not the identity of a work.
    fun isPlaylist(url: String): Boolean {
        val prefix = "https://$COSERSLOVE_MEDIA_HOST/videos/"
        if (url.length > 8192 || !url.startsWith(prefix) || !url.endsWith(".m3u8")) return false
        return url.removePrefix(prefix).split('/').all(STREAM_SEGMENT::matches)
    }

    fun canonicalVideoUrl(videoId: String): String = "$COSERSLOVE_BASE_URL/video/$videoId"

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

    fun parseCards(html: String): CosersloveCards = checkNotNull(
        RustParsers.parseText(265, html.ifEmpty { " " }) {
            val hasNext = flag()
            val title = text()
            CosersloveCards(readCards(), hasNext, title)
        },
    )

    private fun RustParsers.Frame.readCards(): List<MediaItem> = List(count(6 * Int.SIZE_BYTES)) {
        val albumId = text()
        MediaItem(
            siteId = SiteId.RETIRED_COSERSLOVE,
            id = albumId,
            url = canonicalAlbumUrl(albumId),
            kind = MediaKind.PHOTO,
            title = text(),
            coverUrl = text(),
            author = readAuthor(),
        )
    }

    private fun RustParsers.Frame.readAuthor(): AuthorRef? {
        val name = text()
        val id = text()
        val url = text()
        return if (id.isEmpty()) null else AuthorRef(id = id, name = name, url = url)
    }

    /** `/api/search.json` payload: album cards plus the server's own page count. */
    fun parseSearchResults(body: String): CosersloveSearchResults {
        val root = try {
            Json.parseToJsonElement(body)
        } catch (error: IllegalArgumentException) {
            throw SiteException.ParseError("CosersLove 搜索返回的 JSON 格式异常", SiteId.RETIRED_COSERSLOVE, error)
        } as? JsonObject ?: throw SiteException.ParseError("CosersLove 搜索返回的数据格式异常", SiteId.RETIRED_COSERSLOVE)
        val items = root.safeArray("data").orEmpty().mapNotNull { entry ->
            val album = entry as? JsonObject ?: return@mapNotNull null
            val id = album.safeString("id")
            if (!ALBUM_ID.matches(id)) return@mapNotNull null
            val title = album.safeString("title").ifBlank { return@mapNotNull null }
            MediaItem(
                siteId = SiteId.RETIRED_COSERSLOVE,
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

    fun parseAlbum(html: String, albumId: String): CosersloveAlbumMeta = checkNotNull(
        RustParsers.request(266, {
            text(albumId)
            text(html)
        }) {
            val lastPage = int()
            when (lastPage) {
                0 -> throw SiteException.ParseError("CosersLove 图集缺少末页信息", SiteId.RETIRED_COSERSLOVE)
                -1 -> throw SiteException.ParseError("CosersLove 图集末页地址无效", SiteId.RETIRED_COSERSLOVE)
            }
            require(lastPage > 0)
            CosersloveAlbumMeta(
                title = text(),
                coverUrl = text(),
                lastPage = lastPage,
                locale = text(),
                tags = List(count(2 * Int.SIZE_BYTES)) {
                    val slug = text()
                    TagRef(slug = slug, label = text(), url = "$COSERSLOVE_BASE_URL/tag/$slug")
                },
                author = readAuthor(),
                description = text(),
                related = readCards(),
            )
        },
    )

    fun extractImageIds(html: String, albumId: String): List<String> =
        IMAGE_PATH.findAll(html)
            .filter { it.groupValues[1] == albumId }
            .map { it.groupValues[2] }
            .distinct()
            .toList()

    fun parseImageUrl(url: String): Pair<String, String>? =
        IMAGE_PATH.matchEntire(url)?.let { it.groupValues[1] to it.groupValues[2] }

    fun continueRequestBody(albumId: String, page: Int, locale: String): String =
        "{\"albumId\":\"" + albumId + "\",\"page\":" + page + ",\"locale\":\"" + locale + "\"}"

    /** Reads the extra images returned by `/api/reading/continue`, tolerating URL or bare-id payloads. */
    fun extractContinueImageIds(body: String, albumId: String): List<String> {
        if (body.isBlank()) return emptyList()
        val root = try {
            Json.parseToJsonElement(body)
        } catch (error: IllegalArgumentException) {
            throw SiteException.ParseError("CosersLove 继续阅读响应损坏", SiteId.RETIRED_COSERSLOVE, error)
        }
        if (root is JsonObject && root.safeString("albumId").let { it.isNotEmpty() && it != albumId }) {
            throw SiteException.ParseError("CosersLove 继续阅读图集不匹配", SiteId.RETIRED_COSERSLOVE)
        }
        val paths = Regex("/pic/$albumId/($UUID)/")
        val images = paths.findAll(body.replace("\\/", "/")).map { it.groupValues[1] }.distinct().toList()
        if (images.isNotEmpty()) return images
        val ids = (root as? JsonObject)?.safeArray("ids") ?: root as? JsonArray
            ?: throw SiteException.ParseError("CosersLove 继续阅读未返回图片列表", SiteId.RETIRED_COSERSLOVE)
        return ids.map { entry ->
            (entry as? JsonPrimitive)?.content?.takeIf { ALBUM_ID.matches(it) && it != albumId }
                ?: throw SiteException.ParseError("CosersLove 继续阅读图片编号无效", SiteId.RETIRED_COSERSLOVE)
        }.distinct()
    }

    fun albumLink(html: String): String? =
        checkNotNull(RustParsers.parseText(267, html.ifEmpty { " " }) { text() }).ifEmpty { null }

    fun pathOf(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.rawAuthority != uri.host) return null
        if (uri.host != COSERSLOVE_HOST && uri.host != "www.$COSERSLOVE_HOST") return null
        return uri.rawPath
    }
}
