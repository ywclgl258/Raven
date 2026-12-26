package com.raven.app.sites.gallery

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.throwIfNotSuccessful

/** Shared HTML fetch + status mapping for hand-written gallery plugins in this module. */
internal suspend fun fetchGalleryPage(
    http: HttpClientAdapter,
    descriptor: SiteDescriptor,
    url: String,
    allowCache: Boolean = true,
    parser: SitePageParser? = null,
): GalleryHttpPage {
    val request = SiteHttpRequest(
        url = url,
        siteId = descriptor.id,
        kind = SiteRequestKind.PAGE,
        headers = mapOf("Referer" to "${descriptor.baseUrl}/"),
        allowCache = allowCache,
    )
    val result = parser?.fetch(http, request)
    val response = result?.response ?: http.execute(request)
    val body = response.bodyText()
    if (GalleryUrlUtils.isChallengeHtml(body, response.header("cf-mitigated"))) {
        throw SiteException.Forbidden(
            isChallenge = true,
            message = "${descriptor.displayName} 需安全验证 (HTTP ${response.code})",
            siteId = descriptor.id,
        )
    }
    response.throwIfNotSuccessful(
        siteId = descriptor.id,
        displayName = descriptor.displayName,
        bodyText = body,
        challengeDetector = { _, _ -> false },
        customError = { code, resp, _ ->
            when (code) {
                404 -> SiteException.NotFound("目标内容不存在 (HTTP 404)", descriptor.id)
                401 -> SiteException.AuthRequired("需要登录验证 (HTTP 401)", descriptor.id)
                403 -> SiteException.Forbidden(
                    isChallenge = false,
                    message = "访问被拒绝 (HTTP 403)",
                    siteId = descriptor.id,
                )
                429 -> SiteException.RateLimited(
                    retryAfterSeconds = resp.retryAfterSeconds,
                    message = "请求过于频繁，请稍后重试 (HTTP 429)",
                    siteId = descriptor.id,
                )
                else -> SiteException.Network("${descriptor.displayName} 请求失败 (HTTP $code)", descriptor.id)
            }
        },
    )
    return GalleryHttpPage(body, response.finalUrl.ifBlank { url }, response.fromCache, result?.parsedFrame)
}
