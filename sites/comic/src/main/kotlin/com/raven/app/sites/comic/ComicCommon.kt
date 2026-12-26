package com.raven.app.sites.comic

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.throwIfNotSuccessful as throwIfNotSuccessfulShared

internal fun RustParsers.Frame.feedRoute(base: ComicUrl): String {
    var url = base
    val segments = int()
    require(segments in 1..2)
    repeat(segments) { url = url.addPathSegment(text()) }
    while (hasRemaining()) url = url.addQueryParameter(text(), text())
    return url.toString()
}

internal fun ComicLanguage.languageKeys(): List<String> = when (this) {
    ComicLanguage.ALL -> emptyList()
    ComicLanguage.CHINESE -> listOf("chinese")
    ComicLanguage.JAPANESE -> listOf("japanese")
    ComicLanguage.CHINESE_AND_JAPANESE -> listOf("chinese", "japanese")
}

internal fun MutableMap<String, String>.markRestrictedChapter(label: String = "本章受限") {
    put("accessLabel", label)
    put("chapterRestricted", "true")
}

internal fun SiteHttpResponse.throwIfNotSuccessful(siteId: SiteId, siteName: String) {
    throwIfNotSuccessfulShared(
        siteId = siteId,
        displayName = siteName,
        customError = { code, _, _ ->
            if (code == 509) {
                SiteException.QuotaExceeded(
                    message = "$siteName 图片配额已用尽（HTTP 509）",
                    siteId = siteId,
                )
            } else {
                null
            }
        },
    )
}
