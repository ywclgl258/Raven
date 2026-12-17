package com.raven.app.sites.video

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpResponse

internal object VideoSiteResponse {
    private val contentMarkers = listOf(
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

    private val rateLimitMarkers = listOf(
        "error 1015",
        "you are being rate limited",
        "too many requests",
        "429 too many",
        "rate limit exceeded",
        "rate-limit exceeded",
        "rate limited",
        "request limit exceeded",
        "too many connections",
        "temporarily blocked",
        "ip has been temporarily",
        "access temporarily restricted",
        "please slow down",
    )

    fun isChallengeHtml(body: String): Boolean {
        if (body.contains("Checking your browser", ignoreCase = true)) return true
        if (body.contains("Just a moment", ignoreCase = true)) return true
        if (body.contains("cf-mitigated", ignoreCase = true)) return true
        if (body.contains("DDoS-Guard", ignoreCase = true) && !hasPageContent(body)) return true
        if (body.contains("challenge-platform", ignoreCase = true) && !hasPageContent(body)) return true
        return false
    }

    fun isChallengeResponse(response: SiteHttpResponse, bodyText: String = response.bodyText()): Boolean {
        if (response.header("cf-mitigated")?.equals("challenge", ignoreCase = true) == true) return true
        return isChallengeHtml(bodyText)
    }

    fun isRateLimitHtml(body: String): Boolean {
        if (body.isBlank() || hasPageContent(body)) return false
        return rateLimitMarkers.any { body.contains(it, ignoreCase = true) }
    }

    private fun hasPageContent(body: String): Boolean =
        body.contains("</video", ignoreCase = true) ||
            body.contains("class=\"thumbs", ignoreCase = true) ||
            body.contains("class=\"thumb", ignoreCase = true) ||
            body.contains("list-videos", ignoreCase = true) ||
            body.contains("flashvars", ignoreCase = true) ||
            contentMarkers.any { body.contains(it, ignoreCase = true) }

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
    ): SiteException = when (response.code) {
        401 -> SiteException.AuthRequired("访问需要登录认证 (HTTP 401)", siteId = siteId)
        403 -> when {
            isRateLimitHtml(bodyText) -> SiteException.RateLimited(
                retryAfterSeconds = response.retryAfterSeconds,
                message = "站点触发限流或风控 (HTTP 403)，建议切换代理路线/节点或稍后重试",
                siteId = siteId,
            )
            bodyText.length <= 512 && regionNotice.containsMatchIn(bodyText) -> SiteException.RegionRestricted(siteId)
            isChallengeResponse(response, bodyText) -> SiteException.Forbidden(
                isChallenge = true,
                message = "站点触发浏览器验证挑战 (HTTP 403)",
                siteId = siteId,
            )
            else -> SiteException.Forbidden(
                isChallenge = false,
                message = "原站拒绝访问（HTTP 403）。可在系统浏览器打开同一页面，确认原站是否可访问。",
                siteId = siteId,
            )
        }
        404 -> SiteException.NotFound("目标内容不存在 (HTTP 404)", siteId = siteId)
        429 -> SiteException.RateLimited(
            retryAfterSeconds = response.retryAfterSeconds,
            message = "站点请求触发限流 (HTTP 429)，建议切换代理路线/节点或稍后重试",
            siteId = siteId,
        )
        503 -> when {
            isRateLimitHtml(bodyText) -> SiteException.RateLimited(
                retryAfterSeconds = response.retryAfterSeconds,
                message = "站点触发限流或过载 (HTTP 503)，建议切换代理路线/节点或稍后重试",
                siteId = siteId,
            )
            bodyText.length <= 512 && regionNotice.containsMatchIn(bodyText) -> SiteException.RegionRestricted(siteId)
            isChallengeResponse(response, bodyText) -> SiteException.Forbidden(
                isChallenge = true,
                message = "站点触发浏览器验证挑战 (HTTP 503)",
                siteId = siteId,
            )
            else -> SiteException.Network("请求失败：HTTP ${response.code}", siteId = siteId)
        }
        else -> SiteException.Network("请求失败：HTTP ${response.code}", siteId = siteId)
    }
}
