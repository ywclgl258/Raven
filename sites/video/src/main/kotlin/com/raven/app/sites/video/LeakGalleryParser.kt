package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.ResolvedLink
import java.net.URI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import org.jsoup.nodes.Document

internal object LeakGalleryParser {
    const val HOST = "leakgallery.com"
    const val BASE_URL = "https://$HOST"
    const val CDN_HOST = "cdn.leakgallery.com"

    private const val CARD = "app-medias-album #scroller > a.media-content[href]"
    private const val CDN_ROOT = "https://$CDN_HOST/"
    private val routePrefixes = setOf("search", "tag", "tags")
    private val siteId get() = SiteId.LEAKGALLERY
    private val numericId = Regex("[1-9][0-9]*")

    fun recognizesPage(html: String): Boolean =
        html.contains("id=\"ng-state\"") && (html.contains("<app-medias-album") || html.contains("<video") ||
            html.contains("<app-search") && html.contains("<app-models-album"))

    fun feed(document: Document): List<MediaItem> {
        val transfer = state(document)
        if (document.selectFirst("app-medias-album") == null) {
            val search = siteUri(document.location())?.path?.startsWith("/search/") == true
            if (search && document.selectFirst("app-search app-models-album") != null) return emptyList()
            throw parseError("未找到视频列表")
        }
        val records = transfer.values.asSequence().flatMap { value ->
            val items = when (value) {
                is JsonArray -> value
                is JsonObject -> value["items"] as? JsonArray
                else -> null
            }
            items.orEmpty().asSequence().filterIsInstance<JsonObject>()
        }.filter { it["is_video"] is JsonPrimitive }.toList()
        if (records.isEmpty() && document.selectFirst(CARD) != null) throw parseError("列表缺少可识别的媒体数据")
        return cards(document, records)
    }

    fun detail(document: Document, link: ResolvedLink.Video): VideoDetail {
        val canonical = document.selectFirst("link[rel=canonical][href]")?.let { node ->
            videoLink(node.absUrl("href"))?.takeIf { it.id == link.id }
                ?: throw parseError("详情地址与所选视频不匹配")
        } ?: link
        val record = state(document).values.filterIsInstance<JsonObject>()
            .firstOrNull { it.mediaId() == link.id && it.isVideo() }
            ?: throw parseError("详情缺少匹配的视频数据")
        val stream = streamUrl(document, record.text("file_path")) ?: throw parseError("详情未提供有效的 MP4 地址")
        val title = clean(record.text("caption_title")).ifBlank { docTitle(document) }.ifBlank { "视频 ${link.id}" }
        val poster = cdnUrl(document.selectFirst("meta[property=og:image]")?.attr("content").orEmpty(), document.baseUri())
        val tags = (record["tags"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .mapNotNull { entry ->
                entry.text("slug").takeIf { it.isNotBlank() }?.let { slug ->
                    TagRef(slug, url = "$BASE_URL/tag/${HtmlUrlCleaner.encodePathSegment(slug)}")
                }
            }.distinctBy(TagRef::slug)
        val suggestions = (record["suggested_media"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        return VideoDetail(
            item = item(canonical, title, poster, record).copy(tags = tags),
            description = clean(record.text("caption_description")),
            streams = listOf(VideoStream(quality = "source", label = "原画", url = stream, mimeTypeHint = "video/mp4")),
            tags = tags,
            related = cards(document, suggestions).filter { it.id != link.id },
        )
    }

    fun siteUri(url: String): URI? = httpsUri(url)?.takeIf { uri ->
        uri.host.equals(HOST, ignoreCase = true) || uri.host.equals("www.$HOST", ignoreCase = true)
    }

    fun videoLink(url: String): ResolvedLink.Video? {
        val uri = siteUri(url) ?: return null
        val segments = HtmlUrlCleaner.decodePathSegments(uri.rawPath)
        if (segments.size != 2 || segments[0] in routePrefixes || segments.any(::invalidSegment)) return null
        val id = segments[1].substringAfterLast('-').takeIf(numericId::matches) ?: return null
        return ResolvedLink.Video(siteId, id, BASE_URL + uri.rawPath.trimEnd('/'))
    }

    private fun cards(document: Document, records: List<JsonObject>): List<MediaItem> {
        val byId = records.filter { it.isVideo() }.mapNotNull { record -> record.mediaId()?.let { it to record } }.toMap()
        return document.select(CARD).mapNotNull { card ->
            val link = videoLink(card.absUrl("href")) ?: return@mapNotNull null
            val record = byId[link.id] ?: return@mapNotNull null
            val title = clean(card.selectFirst("p.media-title")?.text().orEmpty())
                .ifBlank { clean(record.text("caption_title")) }
                .ifBlank { clean(record.text("title")) }
            if (title.isBlank()) return@mapNotNull null
            val cover = cdnUrl(card.selectFirst(".thumbnail-container img[src]")?.attr("src").orEmpty(), document.baseUri())
            item(link, title, cover, record)
        }.distinctBy(MediaItem::id)
    }

    private fun item(link: ResolvedLink.Video, title: String, cover: String, record: JsonObject) = MediaItem(
        siteId = siteId,
        id = link.id,
        url = link.canonicalUrl,
        kind = MediaKind.VIDEO,
        title = title,
        coverUrl = cover.ifBlank { cdnUrl(record.text("thumbnail_path"), CDN_ROOT) },
        durationSeconds = record.text("duration").toIntOrNull()?.takeIf { it > 0 },
        views = record.text("views_count").toLongOrNull()?.takeIf { it >= 0 },
        likes = record.text("likes_count").toLongOrNull()?.takeIf { it >= 0 },
        dateLabel = record.text("added").takeIf { it.isNotBlank() },
    )

    private fun streamUrl(document: Document, filePath: String): String? {
        val expectedPath = httpsUri(cdnUrl(filePath, CDN_ROOT))?.rawPath?.takeIf { it.endsWith(".mp4", ignoreCase = true) }
            ?: return null
        // Use the player source only when the site's media record describes that same file.
        return document.select("""video > source[type="video/mp4"][src]""").firstNotNullOfOrNull { source ->
            val url = cdnUrl(source.attr("src"), document.baseUri())
            url.takeIf { httpsUri(it)?.rawPath == expectedPath }
        }
    }

    private fun cdnUrl(raw: String, base: String): String {
        val url = VideoSiteSupport.resolveAbsolute(base, raw)
        return url.takeIf { httpsUri(it)?.host.equals(CDN_HOST, ignoreCase = true) }.orEmpty()
    }

    private fun httpsUri(url: String): URI? = UrlSanitizer.parseUriOrNull(url)?.takeIf { uri ->
        uri.scheme.equals("https", ignoreCase = true) && uri.host != null && uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443)
    }

    private fun invalidSegment(segment: String): Boolean =
        segment == "." || segment == ".." || segment.any { it == '/' || it == '\\' || it.isISOControl() }

    private fun state(document: Document): JsonObject {
        val script = document.selectFirst("script#ng-state")?.data() ?: throw parseError("页面缺少媒体数据")
        val state = try {
            Json.parseToJsonElement(script)
        } catch (error: IllegalArgumentException) {
            throw SiteException.ParseError("LeakGallery 媒体数据格式异常", siteId, error)
        }
        return state as? JsonObject ?: throw parseError("媒体数据格式异常")
    }

    private fun JsonObject.text(field: String): String = (get(field) as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.mediaId(): String? = text("id").takeIf(numericId::matches)
    private fun JsonObject.isVideo(): Boolean = (get("is_video") as? JsonPrimitive)?.booleanOrNull == true
    private fun docTitle(document: Document): String = clean(document.selectFirst("meta[property=og:title]")?.attr("content").orEmpty())
    private fun clean(raw: String): String = HtmlUrlCleaner.cleanText(raw)
    private fun parseError(message: String) = SiteException.ParseError("LeakGallery $message", siteId)
}
