package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.JsExtractor
import kotlinx.serialization.SerializationException
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

internal suspend fun WnacgSitePlugin.loadGalleryImageUrls(
    canonical: String,
    forceReload: Boolean,
    detail: Document? = null,
): List<String> {
    val doc = detail ?: Jsoup.parse(fetchDesktopHtml(canonical, allowCache = !forceReload), canonical)
    val aid = extractGalleryId(canonical)
    val useSlides = doc.select("a[href*=photos-slide-aid-]").any {
        canonicalGalleryUrl(it.absUrl("href")) == canonical
    }
    val route = if (useSlides) "item" else "gallery"
    val readerUrl = "${descriptor.baseUrl}/photos-$route-aid-$aid.html"
    val body = fetchDesktopHtml(readerUrl, allowCache = !forceReload)
    val urls = if (useSlides) slideImageUrls(body) else legacyImageUrls(body)
    if (urls.isEmpty()) throw SiteException.ParseError("WNACG 图页列表为空", SiteId.WNACG)
    val base = ComicUrl.requireParse(readerUrl, SiteId.WNACG)
    return urls.map { raw ->
        val url = if (raw.startsWith("http://")) raw.removePrefix("http:") else raw
        if (url == WnacgSitePlugin.FAVORITE_REMINDER_PATH) {
            throw SiteException.ParseError("WNACG 图页列表含有非法占位图", SiteId.WNACG)
        }
        validateMediaUrl(base, url, WnacgSitePlugin.IMAGE_HOSTS)
            ?: throw SiteException.ParseError("WNACG 图页列表含有无效的图片地址", SiteId.WNACG)
    }
}

private fun WnacgSitePlugin.slideImageUrls(body: String): List<String> {
    val payload = JsExtractor.extractBraceObject(body, "mReader.initData(")
        ?: throw SiteException.ParseError("WNACG 未返回阅读数据", SiteId.WNACG)
    // Other fields in initData can be JavaScript expressions. Only page_url is JSON.
    val field = payload.substringAfter("\"page_url\"", "").trimStart()
    val value = field.takeIf { it.startsWith(':') }?.drop(1)?.trimStart()
    val pages = value?.let { JsExtractor.extractBalanced(it, 0, '[', ']') }
        ?: throw SiteException.ParseError("WNACG 未提供图页数组", SiteId.WNACG)
    return try {
        json.decodeFromString<List<String>>(pages)
    } catch (_: SerializationException) {
        throw SiteException.ParseError("WNACG 图页数组格式异常", SiteId.WNACG)
    }
}

private fun WnacgSitePlugin.legacyImageUrls(body: String): List<String> {
    val unpackedScript = unpackDocumentWriteln(body) ?: body
    val arrayLiteral = extractImgListArray(unpackedScript)
        ?: throw SiteException.ParseError("WNACG 未返回可识别的图页列表", siteId = SiteId.WNACG)

    val rawUrls = WnacgSitePlugin.IMAGE_ENTRY_REGEX.findAll(arrayLiteral).map { entry ->
        val token = WnacgSitePlugin.IMAGE_FIELD_REGEX.findAll(entry.groupValues[1])
            .mapNotNull { it.groups[1]?.value }
            .singleOrNull()
            ?: throw SiteException.ParseError("WNACG 图页列表含有无效的图片地址", siteId = SiteId.WNACG)
        val inner = token.substring(1, token.length - 1)
        JsExtractor.unescapeJsString(inner)
    }.toList()

    return if (rawUrls.lastOrNull() == WnacgSitePlugin.FAVORITE_REMINDER_PATH) rawUrls.dropLast(1) else rawUrls
}

internal fun WnacgSitePlugin.unpackDocumentWriteln(body: String): String? {
    val quoted = WnacgSitePlugin.WRITTEN_IMGLIST_REGEX.find(body)?.groupValues?.get(1) ?: return null
    return runCatching { json.decodeFromString<String>(quoted) }
        .getOrElse {
            JsExtractor.unescapeJsString(quoted.substring(1, quoted.length - 1))
        }
}

internal fun WnacgSitePlugin.extractImgListArray(script: String): String? {
    val match = WnacgSitePlugin.IMGLIST_DECLARATION_REGEX.find(script) ?: return null
    val bracketIdx = match.range.last
    val balanced = JsExtractor.extractBalanced(script, bracketIdx, '[', ']') ?: return null
    return balanced.substring(1, balanced.length - 1)
}
