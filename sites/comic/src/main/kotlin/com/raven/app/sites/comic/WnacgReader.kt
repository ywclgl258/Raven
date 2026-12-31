package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.JsExtractor
import com.raven.app.core.sitespi.SitePageParser

internal suspend fun WnacgSitePlugin.loadGalleryImageUrls(
    canonical: String,
    forceReload: Boolean,
    slides: Boolean? = null,
    expectedCount: Int? = null,
): List<String> {
    val chapter = WN_CHAPTER.matchEntire(canonical)
    val aid = chapter?.groupValues?.get(1) ?: extractGalleryId(canonical)
    val metadata = if (slides == null && chapter == null) fetchMetadata(canonical, allowCache = !forceReload) else null
    val useSlides = slides ?: if (chapter != null) {
        val parent = "${descriptor.baseUrl}/photos-index-aid-${chapter.groupValues[2]}.html"
        if (fetchMetadata(parent, allowCache = !forceReload).chapters.none { it.url == canonical }) {
            throw SiteException.ParseError("WNACG 章节与当前作品不匹配", SiteId.WNACG)
        }
        true
    } else requireNotNull(metadata).useSlides
    val route = if (useSlides) "item" else "gallery"
    val readerUrl = "${descriptor.baseUrl}/photos-$route-aid-$aid.html"
    val result = fetchDesktopHtml(readerUrl, SitePageParser(if (useSlides) 370 else 324), allowCache = !forceReload)
    val body = result.response.bodyText()
    var urls = if (useSlides) slideImageUrls(body, result.parsedFrame) else legacyImageUrls(body, result.parsedFrame)
    val declaredCount = expectedCount ?: metadata?.declaredCount
    if (useSlides && chapter == null && declaredCount != null && urls.size < declaredCount && body.contains("\"p_enc\"")) {
        val fallbackUrl = "${descriptor.baseUrl}/photos-gallery-aid-$aid.html"
        val fallback = fetchDesktopHtml(fallbackUrl, SitePageParser(324), allowCache = !forceReload)
        val legacyUrls = legacyImageUrls(fallback.response.bodyText(), fallback.parsedFrame)
        if (legacyUrls.size > urls.size) {
            urls = legacyUrls
        }
    }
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

internal fun nativeSlideImageUrls(body: String): List<String>? =
    slideResult(body)?.getOrNull()?.takeIf { it.isNotEmpty() }

private fun slideImageUrls(body: String, frame: ByteArray?): List<String> {
    val result = slideResult(body, frame)
    if (result == null) throw SiteException.ParseError("WNACG 未返回阅读数据", SiteId.WNACG)
    return result.getOrThrow()
}

private fun slideResult(body: String, frame: ByteArray? = null): Result<List<String>>? =
    SitePageParser(370).decode(body, frame) {
        val count = int()
        if (count >= 0) {
            require(count <= (frame?.size?.div(Int.SIZE_BYTES) ?: body.length))
            Result.success(buildList<String> { repeat(count) { add(text()) } })
        } else {
            val message = when (count) {
                -1 -> "WNACG 未返回阅读数据"
                -2 -> "WNACG 未提供图页数组"
                -3 -> "WNACG 图页数组格式异常"
                else -> throw IllegalArgumentException("Unknown WNACG slide status")
            }
            Result.failure(SiteException.ParseError(message, SiteId.WNACG))
        }
    }

internal fun nativeLegacyImageUrls(body: String, frame: ByteArray? = null): List<String>? =
    SitePageParser(324).decode(body.ifEmpty { " " }, frame) {
        if (!hasRemaining()) return@decode ComicResponse.rejected(324)
        ComicResponse(buildList<String> { while (hasRemaining()) add(text()) })
    }?.value

private fun WnacgSitePlugin.legacyImageUrls(body: String, frame: ByteArray?): List<String> {
    nativeLegacyImageUrls(body, frame)?.let { return it }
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
