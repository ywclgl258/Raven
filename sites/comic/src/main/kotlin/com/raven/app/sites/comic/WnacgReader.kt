package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.JsExtractor

internal fun WnacgSitePlugin.parseReaderImageUrls(body: String, readerUrl: String): List<String> {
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

    val stripped = if (rawUrls.lastOrNull() == WnacgSitePlugin.FAVORITE_REMINDER_PATH) {
        rawUrls.dropLast(1)
    } else {
        rawUrls
    }
    if (stripped.isEmpty()) {
        throw SiteException.ParseError("WNACG 图页列表为空", siteId = SiteId.WNACG)
    }

    val base = ComicUrl.requireParse(readerUrl, SiteId.WNACG)
    return stripped.map { raw ->
        if (raw == WnacgSitePlugin.FAVORITE_REMINDER_PATH) {
            throw SiteException.ParseError("WNACG 图页列表含有非法占位图", siteId = SiteId.WNACG)
        }
        validateMediaUrl(base, raw, WnacgSitePlugin.IMAGE_HOSTS)
            ?: throw SiteException.ParseError("WNACG 图页列表含有无效的图片地址：$raw", siteId = SiteId.WNACG)
    }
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
