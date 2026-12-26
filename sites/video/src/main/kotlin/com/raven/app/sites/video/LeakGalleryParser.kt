package com.raven.app.sites.video

import com.raven.app.core.common.RustContract
import com.raven.app.core.common.RustParsers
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
import com.raven.app.core.sitespi.SitePageParser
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
    private val emptyMarkers = listOf(
        "no results", "no videos", "nothing found", "沒有找到", "没有找到", "找不到", "暫無", "暂无",
    )

    fun recognizesPage(html: String): Boolean {
        VideoSiteParsing.recognizesPage(117, html)?.let { return it }
        if (html.contains("Just a moment", ignoreCase = true) ||
            html.contains("Checking your browser", ignoreCase = true) ||
            html.contains("cf-mitigated", ignoreCase = true)
        ) return false
        if (!html.contains("id=\"ng-state\"")) return false
        return html.contains("<app-medias-album") || html.contains("<video") ||
            html.contains("<app-search") || html.contains("<app-tag") ||
            html.contains("<app-models-album") ||
            emptyMarkers.any { html.contains(it, ignoreCase = true) }
    }

    data class PublicCard(val item: MediaItem, val file: String?) {
        fun detail(): VideoDetail? = file?.let { VideoDetail(item = item, streams = listOf(mp4(it, "公开列表"))) }
    }

    fun feed(page: VideoHtmlPage): List<PublicCard> =
        nativeFeed(page) ?: throw parseError("未找到视频列表")

    private class AlbumResult(val cards: List<PublicCard>?)

    val feedParser = SitePageParser(192, suffix = { text("") })
    fun detailParser(id: String) = SitePageParser(193, suffix = { text(id) })

    internal fun nativeFeed(page: VideoHtmlPage): List<PublicCard>? =
        feedParser.decode(page.html, page.frame) {
            val base = readBase(page.location)
            val cards = when (val status = status()) {
                1 -> {
                    if (!isSearchOrTag(page.location)) throw parseError("未找到视频列表")
                    emptyList<PublicCard>()
                }
                7 -> {
                    check(!RustContract.legacyViolation()) { "Legacy Kotlin execution of operation 192 while forbidden" }
                    null
                }
                else -> readCards(base).also {
                    if (status == 6 && it.isEmpty()) throw parseError("列表卡片与视频数据不匹配")
                }
            }
            AlbumResult(cards)
        }?.cards

    private fun isSearchOrTag(location: String): Boolean {
        val path = siteUri(location)?.path.orEmpty()
        return path.startsWith("/search/") || path.startsWith("/tag/")
    }

    private fun RustParsers.Frame.readBase(location: String): String =
        VideoSiteSupport.resolveAbsolute(location, text()).ifBlank { location }

    private fun RustParsers.Frame.status(): Int = when (val status = int()) {
        0, 1, 6, 7 -> status
        2 -> throw parseError("页面缺少媒体数据")
        3 -> throw parseError("媒体数据格式异常")
        4 -> throw parseError("详情缺少匹配的视频数据")
        5 -> throw parseError("列表缺少可识别的媒体数据")
        else -> throw parseError("媒体数据格式异常")
    }

    fun detail(page: VideoHtmlPage, link: ResolvedLink.Video): VideoDetail =
        nativeDetail(page, link) ?: throw parseError("媒体数据格式异常")

    internal fun nativeDetail(page: VideoHtmlPage, link: ResolvedLink.Video): VideoDetail? {
        if (videoLink(page.location)?.id != link.id) throw parseError("详情跳转到了其他作品")
        return detailParser(link.id).decode(page.html, page.frame) {
            val base = readBase(page.location)
            val canonical = if (flag()) {
                videoLink(VideoSiteSupport.resolveAbsolute(base, text()))?.takeIf { it.id == link.id }
                    ?: throw parseError("详情地址与所选视频不匹配")
            } else link
            require(status() == 0)
            val sources = List(count(4)) { text() }
            val fallbackTitle = text()
            val cover = cdnUrl(text(), base)
            val description = text()
            val record = readRecord()
            require(record.id == link.id)
            val url = streamUrl(base, sources, record.path) ?: throw parseError("详情未提供有效的 MP4 地址")
            val title = record.caption.ifBlank { fallbackTitle }.ifBlank { "视频 ${link.id}" }
            val work = record.media(canonical, title, cover)
            VideoDetail(
                item = work, description = description, streams = listOf(mp4(url, "原画")), tags = work.tags,
                related = readCards(base).map { it.item }.filterNot { it.id == link.id },
            )
        }
    }

    private data class Record(
        val id: String, val caption: String, val title: String, val path: String, val thumbnail: String,
        val date: String?, val seconds: Int?, val views: Long?, val likes: Long?, val tags: List<TagRef>,
    ) {
        fun media(link: ResolvedLink.Video, heading: String, cover: String) = MediaItem(
            siteId, link.id, link.canonicalUrl, MediaKind.VIDEO, heading,
            coverUrl = cover.ifBlank { cdnUrl(thumbnail, CDN_ROOT) },
            durationSeconds = seconds, views = views, likes = likes, dateLabel = date, tags = tags,
        )
    }

    private fun RustParsers.Frame.readRecord() = Record(
        text(), text(), text(), text(), text(), text().ifBlank { null },
        int().takeIf { it > 0 }, long().takeIf { it >= 0 }, long().takeIf { it >= 0 },
        List(count(4)) {
            val slug = text()
            TagRef(slug, url = "$BASE_URL/tag/${HtmlUrlCleaner.encodePathSegment(slug)}")
        },
    )

    private fun RustParsers.Frame.readCards(location: String): List<PublicCard> {
        val byId = buildMap<String, Record> {
            repeat(count(48)) {
                val record = readRecord()
                put(record.id, record)
            }
        }
        return buildList<PublicCard> {
            while (hasRemaining()) {
                val href = text()
                val heading = text()
                val image = text()
                val link = videoLink(VideoSiteSupport.resolveAbsolute(location, href)) ?: continue
                val row = byId[link.id] ?: continue
                val title = heading.ifBlank { row.caption }.ifBlank { row.title }
                if (title.isBlank()) continue
                add(PublicCard(row.media(link, title, cdnUrl(image, location)), publicFile(row.path)))
            }
        }.distinctBy { it.item.id }
    }

    fun feed(document: Document): List<PublicCard> {
        if (document.selectFirst("app-medias-album") == null) {
            val angularShell = document.getElementById("ng-state") != null ||
                document.selectFirst("app-search, app-tag, app-models-album") != null
            val docText = document.text()
            val explicitEmpty = emptyMarkers.any { docText.contains(it, ignoreCase = true) }
            if (isSearchOrTag(document.location()) && (angularShell || explicitEmpty)) return emptyList()
            throw parseError("未找到视频列表")
        }
        val transfer = state(document)
        val records = transfer.values.asSequence().flatMap { value ->
            val items = when (value) {
                is JsonArray -> value
                is JsonObject -> value["items"] as? JsonArray
                else -> null
            }
            items.orEmpty().asSequence().filterIsInstance<JsonObject>()
        }.filter { it["is_video"] is JsonPrimitive }.toList()
        if (records.isEmpty() && document.selectFirst(CARD) != null) throw parseError("列表缺少可识别的媒体数据")
        val cards = cards(document, records)
        if (cards.isEmpty() && records.any { it.isVideo() } && document.selectFirst(CARD) != null) {
            throw parseError("列表卡片与视频数据不匹配")
        }
        return cards
    }

    fun detail(document: Document, link: ResolvedLink.Video): VideoDetail {
        if (videoLink(document.location())?.id != link.id) throw parseError("详情跳转到了其他作品")
        val canonical = document.selectFirst("link[rel=canonical][href]")?.let { node ->
            videoLink(node.absUrl("href"))?.takeIf { it.id == link.id }
                ?: throw parseError("详情地址与所选视频不匹配")
        } ?: link
        val record = state(document).values.filterIsInstance<JsonObject>()
            .firstOrNull { it.mediaId() == link.id && it.isVideo() }
            ?: throw parseError("详情缺少匹配的视频数据")
        val stream = streamUrl(
            document.baseUri(), document.select("""video > source[type="video/mp4"][src]""").map { it.attr("src") },
            record.text("file_path"),
        ) ?: throw parseError("详情未提供有效的 MP4 地址")
        val title = clean(record.text("caption_title")).ifBlank { docTitle(document) }.ifBlank { "视频 ${link.id}" }
        val poster = cdnUrl(document.selectFirst("meta[property=og:image]")?.attr("content").orEmpty(), document.baseUri())
        val work = item(canonical, title, poster, record)
        val suggestions = (record["suggested_media"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        return VideoDetail(
            item = work,
            description = clean(record.text("caption_description")),
            streams = listOf(mp4(stream, "原画")),
            tags = work.tags,
            related = cards(document, suggestions).map { it.item }.filter { it.id != link.id },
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

    private fun cards(document: Document, records: List<JsonObject>): List<PublicCard> {
        val distinct = records.distinct()
        val byId = checkNotNull(RustParsers.request(130, {
            int(distinct.size)
            distinct.forEach { record ->
                text(record.mediaId().orEmpty())
                int(if (record.isVideo()) 1 else 0)
            }
        }) {
            indices(distinct.size).associate { index ->
                val record = distinct[index]
                record.mediaId() to record
            }
        }) { "Rust op 130 unavailable" }
        val rows = document.select(CARD).mapNotNull { card ->
            val link = videoLink(card.absUrl("href")) ?: return@mapNotNull null
            val record = byId[link.id] ?: return@mapNotNull null
            Triple(card, link, record)
        }
        fun result(index: Int, title: String): PublicCard {
            val (card, link, record) = rows[index]
            val cover = cdnUrl(card.selectFirst(".thumbnail-container img[src]")?.attr("src").orEmpty(), document.baseUri())
            return PublicCard(item(link, title, cover, record), publicFile(record.text("file_path")))
        }
        return checkNotNull(RustParsers.request(180, {
            int(rows.size)
            rows.forEach { (card, link, record) ->
                text(link.id)
                text(card.selectFirst("p.media-title")?.text().orEmpty())
                text(record.text("caption_title"))
                text(record.text("title"))
            }
        }) {
            buildList<PublicCard> {
                while (hasRemaining()) add(result(int().also { require(it in rows.indices) }, text()))
            }
        }) { "Rust op 180 unavailable" }
    }

    // The index supplies a relative file name, never an arbitrary URL or a preview-derived path.
    private fun publicFile(path: String): String? {
        if (!path.endsWith(".mp4", ignoreCase = true)) return null
        if (path.any { it !in 'a'..'z' && it !in 'A'..'Z' && it !in '0'..'9' && it !in "/_-." }) return null
        if (path.split('/').any { it.isEmpty() || it == "." || it == ".." }) return null
        return cdnUrl(path, CDN_ROOT).takeIf { it.isNotEmpty() }
    }

    private fun mp4(url: String, label: String) =
        VideoStream(quality = "source", label = label, url = url, mimeTypeHint = "video/mp4")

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
        tags = (record["tags"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .mapNotNull { entry ->
                entry.text("slug").takeIf { it.isNotBlank() }?.let { slug ->
                    TagRef(slug, url = "$BASE_URL/tag/${HtmlUrlCleaner.encodePathSegment(slug)}")
                }
            }.distinctBy(TagRef::slug),
    )

    private fun streamUrl(location: String, sources: List<String>, filePath: String): String? {
        val expectedPath = httpsUri(cdnUrl(filePath, CDN_ROOT))?.rawPath?.takeIf { it.endsWith(".mp4", ignoreCase = true) }
            ?: return null
        // Use the player source only when the site's media record describes that same file.
        return sources.firstNotNullOfOrNull { source ->
            val url = cdnUrl(source, location)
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
