package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.Base62Packer
import com.raven.app.core.sitespi.HtmlUrlCleaner
import com.raven.app.core.sitespi.ResolvedLink
import java.net.URI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import org.jsoup.Jsoup

internal object AsmrPleasureParser {
    const val HOST = "asmrpleasure.com"
    const val ORIGIN = "https://$HOST"
    const val API_HOST = "api.asmrpleasure.com"

    /**
     * Public player domains. The site serves the embed and HLS hosts from rotating subdomains
     * (2026-12: `fashpi.asmr-eu.fyi` + `*.asmr-eu.fyi`; older works still use `shounen.xyz`).
     */
    internal val PLAYER_DOMAINS = listOf("asmr-eu.fyi", "shounen.xyz")
    private val embedPath = Regex("/v/[A-Za-z0-9]+/?")
    private val fileProperty = Regex("""['\"]?\bfile['\"]?\s*:\s*['\"]([^'\"]+)['\"]""")
    private val siteId get() = SiteId.ASMRPLEASURE

    data class Catalog(val items: List<MediaItem>, val totalPages: Int?)
    data class Detail(val item: MediaItem, val embedUrl: String)

    fun catalog(json: String): Catalog {
        val response = jsonObject(json)
        val videos = response["videos"] as? JsonArray ?: throw parseError("免费视频目录缺失")
        val items = videos.mapNotNull { entry ->
            val video = entry as? JsonObject ?: return@mapNotNull null
            val acf = video["acf"] as? JsonObject ?: return@mapNotNull null
            if (acf.flag("is_vip") != false) return@mapNotNull null
            val link = linkForSlug(video.text("slug")) ?: return@mapNotNull null
            val title = titleText((video["title"] as? JsonObject)?.text("rendered").orEmpty())
            if (title.isBlank()) return@mapNotNull null
            MediaItem(
                siteId = siteId, id = link.id, url = link.canonicalUrl, kind = MediaKind.VIDEO,
                title = title, coverUrl = coverUrl(acf.text("featured_media_url")),
                dateLabel = VideoSiteSupport.extractDateLabel(video.text("date_gmt")),
                views = acf.text("view_count").toLongOrNull()?.takeIf { it >= 0 },
            )
        }.distinctBy(MediaItem::id)
        val pages = (response["pagination"] as? JsonObject)?.text("totalPages")?.toIntOrNull()?.takeIf { it > 0 }
        return Catalog(items, pages)
    }

    fun detail(json: String, link: ResolvedLink.Video): Detail {
        val response = jsonObject(json)
        if (linkForSlug(response.text("slug"))?.id != link.id) throw parseError("详情与所选视频不匹配")
        if (response.flag("is_vip") != false || response.flag("user_has_access") != true) {
            throw SiteException.Unsupported("ASMRPleasure 仅支持公开的免费视频", siteId)
        }
        val embed = Jsoup.parseBodyFragment(response.text("video_embed_url"))
            .select("iframe[src]").firstNotNullOfOrNull { frame ->
                val url = frame.attr("src")
                url.takeIf { httpsUri(it)?.rawPath?.let(embedPath::matches) == true && isPlayerHost(it) }
            } ?: throw parseError("免费视频缺少支持的播放器")
        return Detail(
            MediaItem(
                siteId = siteId, id = link.id, url = link.canonicalUrl, kind = MediaKind.VIDEO,
                title = titleText(response.text("title")).ifBlank { link.id },
                coverUrl = coverUrl(response.text("thumbnail_url")),
                dateLabel = VideoSiteSupport.extractDateLabel(response.text("published_date")),
            ),
            embed,
        )
    }

    fun videoDetail(detail: Detail, embedPage: String): VideoDetail {
        // Unpack the public JW Player configuration as text and use the supplied HLS URL.
        val source = Base62Packer.unpackAll(embedPage).asSequence()
            .filter { it.contains("jw_player") && it.contains("sources") }
            .flatMap { fileProperty.findAll(it).map { match -> match.groupValues[1] } }
            .firstOrNull { url -> isPlayerHost(url) && httpsUri(url)?.rawPath?.startsWith("/hls/") == true }
            ?: throw parseError("播放器未提供有效的 HLS 片源")
        val stream = VideoStream(
            quality = "auto", label = "自动", url = HtmlUrlCleaner.stripFragment(source), isHls = true,
            mimeTypeHint = "application/vnd.apple.mpegurl", headers = mapOf("Referer" to originOf(detail.embedUrl)),
        )
        return VideoDetail(item = detail.item, streams = listOf(stream))
    }

    fun siteUri(url: String): URI? = httpsUri(url)?.takeIf { it.host.equals(HOST, ignoreCase = true) }

    fun videoLink(url: String): ResolvedLink.Video? {
        val path = siteUri(url)?.rawPath?.removeSuffix("/") ?: return null
        if (!path.startsWith("/video/")) return null
        return linkForSlug(path.removePrefix("/video/"))
    }

    fun matchesHost(url: String, host: String): Boolean = httpsUri(url)?.host.equals(host, ignoreCase = true)

    fun isApiHost(url: String): Boolean = matchesHost(url, API_HOST)

    /** True for the site's own player hosts, including any per-page subdomain of [PLAYER_DOMAINS]. */
    fun isPlayerHost(url: String): Boolean {
        val host = httpsUri(url)?.host?.lowercase() ?: return false
        return PLAYER_DOMAINS.any { domain -> host == domain || host.endsWith("." + domain) }
    }

    private fun linkForSlug(raw: String): ResolvedLink.Video? {
        val slug = HtmlUrlCleaner.decodePathSegment(raw)
        if (slug.isBlank() || slug == "." || slug == ".." || slug.any { it == '/' || it == '\\' || it.isISOControl() }) return null
        return ResolvedLink.Video(siteId, slug, "$ORIGIN/video/${HtmlUrlCleaner.encodePathSegment(slug)}")
    }

    private fun httpsUri(url: String): URI? = UrlSanitizer.parseUriOrNull(url)?.takeIf { uri ->
        uri.scheme.equals("https", ignoreCase = true) && uri.host != null && uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443)
    }

    private fun coverUrl(raw: String): String = raw.takeIf { matchesHost(it, API_HOST) }.orEmpty()

    private fun originOf(url: String): String = httpsUri(url)?.let { "https://" + it.host + "/" } ?: "$ORIGIN/"

    private fun titleText(raw: String): String = HtmlUrlCleaner.cleanText(Jsoup.parseBodyFragment(raw).text())

    private fun jsonObject(json: String): JsonObject {
        val value = try {
            Json.parseToJsonElement(json)
        } catch (error: IllegalArgumentException) {
            throw SiteException.ParseError("ASMRPleasure 返回的 JSON 格式异常", siteId, error)
        }
        return value as? JsonObject ?: throw parseError("API 返回的数据格式异常")
    }

    private fun JsonObject.text(key: String): String = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.flag(key: String): Boolean? = (get(key) as? JsonPrimitive)?.booleanOrNull
    private fun parseError(message: String) = SiteException.ParseError("ASMRPleasure $message", siteId)
}
