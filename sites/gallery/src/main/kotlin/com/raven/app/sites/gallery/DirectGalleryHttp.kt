package com.raven.app.sites.gallery

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteRequestKind
import org.jsoup.nodes.Document

/** Shared HTML fetch + status mapping for hand-written gallery plugins in this module. */
internal suspend fun fetchGalleryDocument(
    http: HttpClientAdapter,
    descriptor: SiteDescriptor,
    url: String,
    allowCache: Boolean = true,
): Pair<Document, Boolean> {
    val source = fetchGalleryPage(http, descriptor, url, allowCache)
    return source.document() to source.fromCache
}

internal suspend fun fetchGalleryPage(
    http: HttpClientAdapter,
    descriptor: SiteDescriptor,
    url: String,
    allowCache: Boolean = true,
): GalleryHttpPage {
    val response = http.getText(
        url = url,
        siteId = descriptor.id,
        kind = SiteRequestKind.PAGE,
        headers = mapOf("Referer" to "${descriptor.baseUrl}/"),
        allowCache = allowCache,
    )
    val body = response.bodyText()
    if (GalleryUrlUtils.isChallengeHtml(body, response.header("cf-mitigated"))) {
        throw SiteException.Forbidden(
            isChallenge = true,
            message = "${descriptor.displayName} 需安全验证 (HTTP ${response.code})",
            siteId = descriptor.id,
        )
    }
    when (response.code) {
        in 200..299 -> return GalleryHttpPage(body, response.finalUrl.ifBlank { url }, response.fromCache)
        404 -> throw SiteException.NotFound("目标内容不存在 (HTTP 404)", descriptor.id)
        401 -> throw SiteException.AuthRequired("需要登录验证 (HTTP 401)", descriptor.id)
        403 -> throw SiteException.Forbidden(
            isChallenge = false,
            message = "访问被拒绝 (HTTP 403)",
            siteId = descriptor.id,
        )
        429 -> throw SiteException.RateLimited(
            retryAfterSeconds = response.retryAfterSeconds,
            message = "请求过于频繁，请稍后重试 (HTTP 429)",
            siteId = descriptor.id,
        )
        else -> throw SiteException.Network(
            "${descriptor.displayName} 请求失败 (HTTP ${response.code})",
            descriptor.id,
        )
    }
}
