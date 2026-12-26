package com.raven.app.sites.video

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.isChallengeHtml as isSharedChallengeHtml
import com.raven.app.core.sitespi.isChallengeResponse as isSharedChallengeResponse
import com.raven.app.core.sitespi.isRateLimitHtml as isSharedRateLimitHtml
import com.raven.app.core.sitespi.toSiteException as mapHttpStatusToSiteException

internal object VideoSiteResponse {
    private val contentMarkers = listOf(
        "</video",
        "class=\"thumbs",
        "class=\"thumb",
        "list-videos",
        "flashvars",
        "entry-title",
        "generate-columns",
        "post-thumbnail",
        "wp-content",
        "<main",
        "<article",
        "id=\"content",
        "class=\"content",
        "video-card",
        "video-item-container",
        "video-item",
        "video-list-item",
        "video-img-box",
        "pcVideoListItem",
        "thumbnail group",
        "id=\"ng-state\"",
        "<app-search",
        "app-medias-album",
        "class=\"grid",
    )

    private val regionNotice = Regex(
        """(?i)\b(?:(?:your|this) (?:country|region)|(?:country|region) (?:is )?(?:restricted|blocked))\b""",
    )

    fun isChallengeHtml(body: String): Boolean =
        isSharedChallengeHtml(body = body, validContentMarkers = contentMarkers)

    fun isChallengeResponse(response: SiteHttpResponse, bodyText: String = response.bodyText()): Boolean =
        response.isSharedChallengeResponse(bodyText = bodyText, validContentMarkers = contentMarkers)

    fun isRateLimitHtml(body: String): Boolean =
        isSharedRateLimitHtml(body = body, validContentMarkers = contentMarkers)

    fun ensureSuccess(
        response: SiteHttpResponse,
        siteId: SiteId,
        checkChallenge: Boolean = true,
        recognizesPage: ((String) -> Boolean)? = null,
    ): String {
        val text = response.bodyText()
        if (response.isSuccessful) {
            val challengeHeader = response.header("cf-mitigated")?.equals("challenge", ignoreCase = true) == true
            val checkPage = checkChallenge && (challengeHeader || recognizesPage?.invoke(text) != true)
            if (checkPage && isRateLimitHtml(text)) {
                throw SiteException.RateLimited(
                    retryAfterSeconds = response.retryAfterSeconds,
                    message = "站点请求触发限流，建议切换代理路线/节点或稍后重试",
                    siteId = siteId,
                )
            }
            if (checkPage && isChallengeResponse(response, text)) {
                throw SiteException.Forbidden(
                    isChallenge = true,
                    message = "站点要求浏览器验证，请稍后重试或切换代理路线/节点",
                    siteId = siteId,
                )
            }
            return text
        }
        throw toSiteException(response, siteId, text)
    }

    fun toSiteException(
        response: SiteHttpResponse,
        siteId: SiteId,
        bodyText: String = response.bodyText(),
    ): SiteException = response.mapHttpStatusToSiteException(
        siteId = siteId,
        displayName = "站点",
        bodyText = bodyText,
        challengeDetector = { resp, body -> isChallengeResponse(resp, body) },
        rateLimitDetector = { _, body -> isRateLimitHtml(body) },
        regionRestrictedDetector = { _, body -> body.length <= 512 && regionNotice.containsMatchIn(body) },
        customError = { code, resp, body ->
            when (code) {
                401 -> SiteException.AuthRequired("访问需要登录认证 (HTTP 401)", siteId = siteId)
                403 -> if (!isRateLimitHtml(body) && !(body.length <= 512 && regionNotice.containsMatchIn(body)) &&
                    !isChallengeResponse(resp, body)
                ) {
                    SiteException.Forbidden(
                        isChallenge = false,
                        message = "原站拒绝访问（HTTP 403）。可在系统浏览器打开同一页面，确认原站是否可访问。",
                        siteId = siteId,
                    )
                } else null
                404 -> SiteException.NotFound("目标内容不存在 (HTTP 404)", siteId = siteId)
                429 -> SiteException.RateLimited(
                    retryAfterSeconds = resp.retryAfterSeconds,
                    message = "站点请求触发限流 (HTTP 429)，建议切换代理路线/节点或稍后重试",
                    siteId = siteId,
                )
                503 -> if (!isRateLimitHtml(body) && !(body.length <= 512 && regionNotice.containsMatchIn(body)) &&
                    !isChallengeResponse(resp, body)
                ) {
                    SiteException.Network("请求失败：HTTP $code", siteId = siteId)
                } else null
                else -> SiteException.Network("请求失败：HTTP $code", siteId = siteId)
            }
        },
    )
}
