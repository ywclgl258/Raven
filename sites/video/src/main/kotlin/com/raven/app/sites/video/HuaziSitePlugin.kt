package com.raven.app.sites.video

import com.raven.app.core.sitespi.SiteRequestKind

import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.VideoEpisode
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.numberedFeedPage
import com.raven.app.core.sitespi.pageUriOrNull
import com.raven.app.core.sitespi.publicMediaUrl
import com.raven.app.core.sitespi.safeArray
import com.raven.app.core.sitespi.safeBool
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeObject
import com.raven.app.core.sitespi.safeString
import java.net.URI
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class HuaziSitePlugin(http: HttpClientAdapter) : SitePlugin by Huazi(http)

internal class Huazi(http: HttpClientAdapter) : AnimeSite(
    http, SiteId.HUAZIDM, "花子动漫", "www.huazidm.com",
    listOf(
        SiteSectionSpec("latest", "最新更新"), SiteSectionSpec("20", "连载动画"),
        SiteSectionSpec("1", "TV 动画"), SiteSectionSpec("2", "剧场"), SiteSectionSpec("4", "美漫"),
        SiteSectionSpec("3", "特摄"),
    ),
    setOf(
        "qpic.cn", "p0.meituan.net", "gimg0.baidu.com", "cos.hxx2023.cc", "r2.anibt.net", "mapp.alicdn.com",
        "gd1.alicdn.com", "m.ykimg.com", "p4-ad.adukwai.com", "v16.akamaized.net", "h2.static.yximgs.com",
    ),
) {
    override fun feedUrl(request: FeedRequest): String? {
        VideoFeedRoute.Huazi.url(request, base) {
            text(section(request.section)?.id.orEmpty())
        }?.let { return it }
        val query = request.query?.trim().orEmpty()
        if (query.isNotEmpty()) return "$base/search?q=${HtmlUrlCleaner.encodeQueryParam(query)}"
        val key = section(request.section)?.id ?: return null
        return if (key == "latest") "$base/catalog" else "$base/catalog/$key"
    }

    override fun listing(uri: URI): FeedRequest? {
        val path = VideoSiteSupport.pathSegments(uri)
        if (path == listOf("search")) {
            val query = VideoSiteSupport.queryParam(uri, "q")?.takeIf(String::isNotBlank) ?: return null
            return FeedRequest(id, query = query)
        }
        if (path.isNotEmpty() && (path.first() != "catalog" || path.size > 2)) return null
        return FeedRequest(id, section(path.getOrNull(1))?.id ?: return null)
    }

    override fun videoLink(uri: URI): AnimeLink? {
        val path = VideoSiteSupport.pathSegments(uri)
        if (path.size != 2 || path.first() !in listOf("anime", "play", "vod")) return null
        val key = path.last().toIntOrNull()?.takeIf { it > 0 } ?: return null
        val source = VideoSiteSupport.queryParam(uri, "from").orEmpty()
        if (!source.all { it.isLetterOrDigit() || it == '-' || it == '_' }) return null
        val ep = VideoSiteSupport.queryParam(uri, "ep") ?: "1"
        return AnimeLink(key.toString(), source, ep.toIntOrNull()?.takeIf { it > 0 } ?: return null)
    }

    override fun videoUrl(link: AnimeLink): String {
        val url = "$base/anime/${link.series}"
        if (link.source.isEmpty() && link.episode == 1) return url
        return "$url?from=${HtmlUrlCleaner.encodeQueryParam(link.source)}&ep=${link.episode}"
    }

    private fun response(body: String): JsonObject {
        if (body.trimStart().startsWith("<")) {
            if (VideoSiteSupport.isChallengeHtml(body) || "验证码" in body || "系统安全验证" in body) {
                throw SiteException.Forbidden(true, "花子动漫要求在原站完成验证", id)
            }
            throw SiteException.ParseError("番剧数据解析失败", id)
        }
        val json = parseJson(body)
        if (json.safeInt("code") == 4001 || "验证码" in json.safeString("message")) {
            throw SiteException.Forbidden(true, "花子动漫要求在原站完成验证", id)
        }
        return json
    }

    private suspend fun catalog(path: String, operation: Int): ValidatedVideoPage {
        val result = VideoSiteHttp.fetch(
            http, id, SiteHttpRequest("$base/api/catalog/$path", id, kind = SiteRequestKind.API),
            backoff = 1_000L, recognizesPage = null, parser = SitePageParser(operation),
        )
        val reply = result.response
        if (reply.finalUrl.isNotBlank() && descriptor.pageUriOrNull(reply.finalUrl) == null) {
            throw SiteException.ParseError("花子动漫接口跳转到了站外", id)
        }
        return result
    }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        requireFeedUrl(request)
        val query = request.query?.trim().orEmpty()
        val page = request.page.coerceAtLeast(1)
        val section = section(request.section)
        val route = if (query.isNotEmpty()) "query?q=${HtmlUrlCleaner.encodeQueryParam(query)}&" else {
            val type = section?.id?.toIntOrNull()
            if (type == null) "items?" else "items?typeId=$type&"
        }
        val (reply, body, frame) = catalog("${route}page=$page&pageSize=24", 176)
        val feed = SitePageParser(176).decode(body.ifEmpty { " " }, frame) {
            val pages = int()
            if (pages == 0) invalidFeed(body)
            val items = buildList {
                while (hasRemaining()) {
                    val key = int().also { require(it > 0) }.toString()
                    val title = text()
                    val poster = text()
                    val label = text()
                    val subject = int().takeIf { it > 0 }
                    add(item(key, title, poster, subject, label))
                }
            }
            numberedFeedPage(items, page, pages, query.ifBlank { section?.title }, reply.fromCache)
        }
        if (feed == null) invalidFeed(body)
        return feed
    }

    private fun invalidFeed(body: String): Nothing {
        // Preserve HTML and JSON challenge classification before reporting a malformed list.
        response(body)
        throw SiteException.ParseError("番剧列表格式异常", id)
    }

    private fun card(data: JsonObject): MediaItem? {
        val key = data.safeInt("vodId")?.takeIf { it > 0 }?.toString() ?: return null
        val title = data.safeString("vodName").ifBlank { return null }
        val image = data.safeString("vodPic").let { if (it.startsWith("http://")) "https://" + it.removePrefix("http://") else it }
        val subject = data.safeInt("vodBgmId")?.takeIf { it > 0 }
        return item(key, title, image, subject, data.safeString("vodRemarks"))
    }

    private fun item(key: String, title: String, image: String, subject: Int?, remarks: String): MediaItem {
        return MediaItem(
            id, key, videoUrl(AnimeLink(key)), MediaKind.VIDEO, title,
            coverUrl = descriptor.publicMediaUrl(base, image).orEmpty(),
            dateLabel = remarks,
            extra = subject?.let { mapOf(VideoEpisode.BANGUMI_SUBJECT to it.toString()) }.orEmpty(),
        )
    }

    internal fun nativeSeries(body: String, key: String, frame: ByteArray? = null): AnimeSeries? =
        SitePageParser(420).decode(body, frame) {
            require(int().toString() == key)
            val title = text()
            val poster = text()
            val remarks = text()
            val subject = int().takeIf { it > 0 }
            AnimeSeries(item(key, title, poster, subject, remarks), text(), episodes(key))
        }

    override suspend fun series(key: String): AnimeSeries {
        val (_, body, frame) = catalog("item/$key", 420)
        nativeSeries(body, key, frame)?.let { return it }
        val data = response(body).safeObject("data") ?: throw SiteException.NotFound("未找到番剧", id)
        val item = card(data)?.takeIf { it.id == key } ?: throw SiteException.ParseError("番剧详情不匹配", id)
        val sources = data.safeArray("playSources").orEmpty().filterIsInstance<JsonObject>()
        val episodes = sources.flatMap { nativeEpisodes(key, it) }.distinctBy { it.link }
        val intro = data.safeString("vodContent").ifBlank { data.safeString("vodBlurb") }
        val description = checkNotNull(RustParsers.request(429, { int(1); text(intro) }) { text() }) {
            "Rust op 429 unavailable"
        }
        return AnimeSeries(item, description, episodes)
    }

    private fun nativeEpisodes(key: String, source: JsonObject): List<Episode> {
        val code = source.safeString("sourceCode").ifEmpty { return emptyList() }
        val line = source.safeString("sourceName").ifEmpty { code }
        val list = source.safeArray("episodes").orEmpty()
        // Keep strings local. Each slot costs 4 request bytes and at most 24 result
        // bytes (index, length and 第2147483647集), regardless of source/title size.
        val slotsPerPacket = ((2 shl 20) / Int.SIZE_BYTES) - 3
        return buildList<Episode> {
            for (offset in list.indices step slotsPerPacket) {
                val count = minOf(slotsPerPacket, list.size - offset)
                val names = List(count) { (list[offset + it] as? JsonObject)?.safeString("name") }
                val batch = checkNotNull(RustParsers.request(129, {
                    int(-1) // Single source with a zero-based offset and title references.
                    int(offset)
                    int(count)
                    names.forEach { name ->
                        int(when (name) {
                            null -> 0
                            "" -> 1
                            else -> 2
                        })
                    }
                }) {
                    buildList<Episode> {
                        while (hasRemaining()) {
                            val number = int()
                            require(number > offset && number <= offset + count)
                            val name = requireNotNull(names[number - offset - 1])
                            val defaultTitle = text()
                            add(Episode(AnimeLink(key, code, number), line, name.ifEmpty { defaultTitle }))
                        }
                    }
                }) { "Rust op 129 unavailable" }
                addAll(batch)
            }
        }
    }

    internal fun nativePlaybackRequest(link: AnimeLink): String? =
        RustParsers.request(422, {
            int(link.series.toInt())
            text(link.source)
            int(link.episode)
        }) { text() }

    internal fun nativePlayback(body: String): Pair<String, String>? =
        RustParsers.parseText(423, body) {
            if (hasRemaining()) NativeVideoResult(text() to text()) else NativeVideoResult.invalid(423)
        }?.value

    override suspend fun stream(link: AnimeLink): VideoStream? {
        val payload = nativePlaybackRequest(link) ?: buildJsonObject {
            put("vodId", link.series.toInt())
            put("sourceCode", link.source)
            put("ep", link.episode)
        }.toString()
        val reply = http.postJson("$base/api/stream/open", payload, id)
        val body = VideoSiteSupport.ensureSuccess(reply, id, checkChallenge = false)
        nativePlayback(body)?.let { (url, type) -> return if (url.isBlank()) null else media(url, type) }
        val data = response(body)
        if (!data.safeBool("ok")) return null
        val type = mapOf("mp4" to "video/mp4", "m3u8" to HLS_VIDEO_MIME)[data.safeString("kind")]
        return media(data.safeString("playUrl"), type.orEmpty())
    }
}
