package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.Base62Packer
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.JsExtractor
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.publicMediaUrl
import com.raven.app.core.sitespi.safePrimitiveContent
import com.raven.app.core.sitespi.safeString
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal enum class GuruMirror(
    val key: String,
    val host: String,
    val domains: Set<String>,
    val via: String? = null,
    val prefix: String = "/hls2/",
    val extract: suspend JavGuruMedia.(String, String) -> String?,
) {
    SB("x", "javclan.com", setOf("premilkyway.com"), extract = { _, html -> packedSource(html, sbLinks) }),
    VO("t", "allisonargueworker.com", setOf("latencywriter-uplink.com"), "javlesbians.com", "/engine/",
        extract = { code, html -> voeSource(code, html) }),
    LU("e", "streamhihi.com", setOf("tnmr.org"), extract = { _, html -> packedSource(html, luSource) }),
    VI("c", "vidara.to", setOf("s1q2105.com", "97bf1.com"), prefix = "/hls/",
        extract = { code, html -> vidaraSource(code, html) }),
    DD("h", "playmogo.com", setOf("cloudatacdn.com"), "vide0.net", prefix = "/",
        extract = { _, html -> doodSource(html) }),
    JK("o", "maxstream.org", setOf("maxstream.org"), extract = { _, html -> packedSource(html, jkSource) }),
}

internal class JavGuruMedia(private val site: SiteDescriptor, private val http: HttpClientAdapter) {
    suspend fun siteRequest(url: String, kind: SiteRequestKind) = request(url, kind, isolated = false)

    private suspend fun request(
        url: String,
        kind: SiteRequestKind = SiteRequestKind.PAGE,
        isolated: Boolean = true,
        json: String? = null,
        range: String? = null,
    ): SiteHttpResponse {
        val response = http.execute(
            SiteHttpRequest(
                url = url, siteId = site.id, kind = kind, followRedirects = false,
                method = if (json == null) SiteHttpMethod.GET else SiteHttpMethod.POST,
                body = json?.encodeToByteArray(), contentType = json?.let { "application/json; charset=utf-8" },
                allowCache = false, allowRetry = false, allowCookies = !isolated, rangeHeader = range,
                sessionScope = if (isolated) RequestSessionScope.ISOLATED else RequestSessionScope.SITE,
                timeoutMs = 6_000L, maxResponseBytes = if (range == null) 256 * 1024L else 32L,
            ),
        )
        if (UrlSanitizer.parseUriOrNull(response.finalUrl) != UrlSanitizer.parseUriOrNull(url)) {
            throw SiteException.ParseError("播放入口发生了额外跳转", site.id)
        }
        return response
    }

    suspend fun resolve(mirror: GuruMirror, target: String): List<VideoStream> {
        val uri = UrlSanitizer.parseUriOrNull(target) ?: return emptyList()
        val pattern = if (mirror == GuruMirror.JK) jkPath else embedPath
        val code = pattern.matchEntire(uri.rawPath ?: return emptyList())?.groupValues?.get(1) ?: return emptyList()
        val embed = "https://${mirror.host}${uri.rawPath}"
        if (target != embed) {
            if (mirror.via == null || target != "https://${mirror.via}${uri.rawPath}") return emptyList()
            val hop = request(target)
            if (hop.code !in 301..302 || hop.header("Location") != embed) return emptyList()
        }
        val page = request(embed)
        val html = VideoSiteSupport.ensureSuccess(page, site.id, recognizesPage = { "eval(function(p,a,c,k,e," in it || "/pass_md5/" in it })
        val raw = mirror.extract(this, code, html) ?: return emptyList()
        val url = mirror.mediaUrl(embed, raw) ?: return emptyList()
        if (mirror == GuruMirror.DD) return mp4(url)
        val master = UrlSanitizer.parseUriOrNull(url) ?: return emptyList()
        val signature = if (mirror == GuruMirror.VI) "token" else "t"
        if (!master.rawPath.endsWith("/master.m3u8") || VideoSiteSupport.queryParam(master, signature).isNullOrBlank()) {
            return emptyList()
        }
        val playlist = request(url, SiteRequestKind.MEDIA)
        return mirror.streams(url, VideoSiteSupport.ensureSuccess(playlist, site.id))
    }

    suspend fun vidaraSource(code: String, html: String): String? {
        if ("/api/stream" !in html || "streaming_url" !in html) return null
        val body = """{"filecode":"$code","device":"android","codecs":[]}"""
        val response = request("https://${GuruMirror.VI.host}/api/stream", SiteRequestKind.API, json = body)
        val data = Json.parseToJsonElement(VideoSiteSupport.ensureSuccess(response, site.id)) as? JsonObject
        return data?.takeIf { it.safeString("filecode") == code }?.safeString("streaming_url")
    }

    suspend fun doodSource(html: String): String? {
        val path = doodPath.find(html)?.groupValues?.get(1) ?: return null
        val response = request("https://${GuruMirror.DD.host}$path", SiteRequestKind.API)
        return VideoSiteSupport.ensureSuccess(response, site.id).trim()
    }

    private suspend fun mp4(url: String): List<VideoStream> {
        val response = request(url, SiteRequestKind.MEDIA, range = "bytes=0-31")
        if (response.code != 206 || response.contentRange?.startsWith("bytes 0-31/") != true ||
            response.header("Content-Type")?.substringBefore(';') != "video/mp4" ||
            response.body.size != 32 || response.body.decodeToString(4, 8) != "ftyp"
        ) return emptyList()
        return listOfNotNull(nativeVideoStream(url, "video/mp4"))
    }

    private fun GuruMirror.mediaUrl(base: String, raw: String): String? {
        val url = site.publicMediaUrl(base, raw) ?: return null
        val uri = UrlSanitizer.parseUriOrNull(url) ?: return null
        return url.takeIf {
            domains.any { UrlSanitizer.hostMatchesDomain(uri.host, it) } && uri.rawPath.startsWith(prefix) &&
                (this == GuruMirror.DD || uri.rawPath.endsWith(".m3u8"))
        }
    }

    private fun GuruMirror.streams(master: String, playlist: String): List<VideoStream> {
        val lines = playlist.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        if (lines.firstOrNull() != "#EXTM3U") return emptyList()
        val refs = lines.asSequence().filter { it.startsWith("#EXT-X-") }.flatMap { uriAttribute.findAll(it) }
        if (refs.any { mediaUrl(master, it.groupValues[1]) == null }) return emptyList()
        val variants = lines.zipWithNext().filter { it.first.startsWith("#EXT-X-STREAM-INF:") }
        if (variants.isEmpty()) return emptyList()
        val fixed = variants.mapNotNull { (info, path) ->
            val url = mediaUrl(master, path) ?: return emptyList()
            // A video-only rendition would lose the external audio group.
            if ("AUDIO=" in info) return@mapNotNull null
            val height = resolution.find(info)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
            val bps = bandwidth.find(info)?.groupValues?.get(1)?.toLongOrNull()
            nativeVideoStream(url, quality = "${height}p")?.copy(bandwidthBps = bps)
        }.distinctBy { it.quality }.sortedByDescending { VideoSiteSupport.parseStreamHeight(it.quality) }
        return listOfNotNull(nativeVideoStream(master)) + fixed
    }
}

private val embedPath = Regex("""/e/([a-zA-Z0-9_-]{1,128})""")
private val jkPath = Regex("""/embed-([a-zA-Z0-9_-]{1,128})\.html""")
private val doodPath = Regex("""\$\.get\(\s*['"](/pass_md5/[\w-]+/[\w-]+)['"]""")
private val sbLinks = Regex("""\bvar\s+links\s*=\s*\{[^;{\}]*?["']hls2["']\s*:\s*["']([^"']+)["']""")
private val luSource = Regex("""jwplayer\(["']vplayer["']\)\.setup\(\{\s*sources\s*:\s*\[\s*\{\s*file\s*:\s*["']([^"']+)["']""")
private val jkSource = Regex("""\bnew\s+Playerjs\(\{[^;{\}]*?\bfile\s*:\s*["']([^"']+)["']""")
private val resolution = Regex("""[:,]RESOLUTION=\d+x(\d{3,4})\b""")
private val bandwidth = Regex("""[:,]BANDWIDTH=(\d+)\b""")
private val uriAttribute = Regex("""\bURI="([^"]+)"""")

private fun packedSource(html: String, field: Regex): String? =
    Base62Packer.unpackAll(html).firstNotNullOfOrNull { script ->
        field.find(script)?.groupValues?.get(1)?.let(JsExtractor::unescapeJsString)
    }

// VO stores a JSON array of encoded player settings alongside unrelated advertising scripts.
private fun voeSource(code: String, html: String): String? {
    val script = voeSettingsScript(html)
    if (script.isNullOrEmpty()) return null
    val settings = Json.parseToJsonElement(script) as? JsonArray ?: return null
    val encoded = settings.firstOrNull().safePrimitiveContent() ?: return null
    val base64 = buildString {
        encoded.forEach { c ->
            when (c) {
                in 'a'..'m', in 'A'..'M' -> append(c + 13)
                in 'n'..'z', in 'N'..'Z' -> append(c - 13)
                in '0'..'9', '+', '/', '=' -> append(c)
            }
        }
    }
    val payload = Base64.decode(base64).reversedArray()
    for (i in payload.indices) payload[i] = (payload[i] - 3).toByte()
    val data = Json.parseToJsonElement(Base64.decode(payload).decodeToString()) as? JsonObject
    return data?.takeIf { it.safeString("file_code") == code }?.safeString("source")
}

private fun voeSettingsScript(html: String): String? =
    RustParsers.request(429, { int(0); text(html) }) { if (hasRemaining()) text() else "" }
