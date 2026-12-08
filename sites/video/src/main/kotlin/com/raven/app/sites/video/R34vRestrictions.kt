package com.raven.app.sites.video

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpResponse

/**
 * Rule34Video rate-limit / access-denied / login-gate inspection.
 */
internal object R34vRestrictions {
    private val titleTagRegex = Regex("<title[^>]*>([^<]*)</title>", RegexOption.IGNORE_CASE)

    private val rateLimitSignals = listOf(
        "error 1015",
        "you are being rate limited",
        "too many requests",
        "429 too many",
        "rate limit exceeded",
        "rate-limit exceeded",
        "rate limited",
        "request limit",
        "daily limit",
        "exceeded the limit",
        "too many connections",
        "temporarily blocked",
        "ip has been temporarily",
        "access temporarily restricted",
        "please slow down",
        "slow down",
        "请求过于频繁",
        "已被限流",
        "触发限流",
    )

    private val accessDeniedSignals = listOf(
        "error 1020",
        "access denied",
        "attention required",
        "your ip has been banned",
        "ip address has been banned",
        "you have been blocked",
    )

    private val loginPromptSignals = listOf(
        "members only",
        "only registered",
        "only for registered",
        "registered users",
        "must be logged in",
        "please log in",
        "please sign in",
        "login required",
        "log in to watch",
        "sign in to watch",
        "log in to view",
        "login to view",
        "private video",
        "friends only",
        "account required",
        "need to log in",
        "need to sign in",
    )

    private val globalPageChromeSignals = listOf(
        "<header",
        "class=\"header",
        "id=\"header",
        "class=\"popup",
        "class=\"modal",
        "login-modal",
        "login_popup",
    )

    fun isRateLimitNotice(text: String): Boolean =
        text.isNotBlank() && rateLimitSignals.any { text.contains(it, ignoreCase = true) }

    fun isRateLimitedHtml(html: String): Boolean {
        if (html.isBlank()) return false
        return VideoSiteSupport.isRateLimitHtml(html) ||
            rateLimitSignals.any { html.contains(it, ignoreCase = true) }
    }

    fun inspectPageRestriction(
        response: SiteHttpResponse,
        html: String,
        hasExpectedContent: Boolean,
        authRequiredMessage: String,
    ): SiteException? {
        if (hasExpectedContent) return null
        if (isRateLimitedHtml(html)) {
            return SiteException.RateLimited(
                retryAfterSeconds = response.retryAfterSeconds,
                message = "Rule34Video 已触发限流，建议切换代理路线/节点或稍后重试",
                siteId = SiteId.R34V,
            )
        }
        if (html.isBlank()) {
            return SiteException.RateLimited(
                retryAfterSeconds = response.retryAfterSeconds,
                message = "Rule34Video 返回空响应，可能已触发限流，建议切换代理路线/节点或稍后重试",
                siteId = SiteId.R34V,
            )
        }
        if (accessDeniedSignals.any { html.contains(it, ignoreCase = true) }) {
            return SiteException.Forbidden(
                isChallenge = false,
                message = "Rule34Video 当前节点访问受限或触发风控，建议切换代理路线/节点或稍后重试",
                siteId = SiteId.R34V,
            )
        }
        if (isExplicitLoginGate(response.finalUrl, html)) {
            return SiteException.AuthRequired(authRequiredMessage, siteId = SiteId.R34V)
        }
        return null
    }

    private fun isExplicitLoginGate(finalUrl: String, html: String): Boolean {
        val path = UrlSanitizer.parseUriOrNull(finalUrl)?.rawPath.orEmpty().lowercase()
        if (path == "/login" || path.startsWith("/login/")) return true
        if (!html.contains("id=\"login_username\"", ignoreCase = true)) return false
        val title = titleTagRegex.find(html)?.groupValues?.getOrNull(1).orEmpty()
        if (title.contains("login", ignoreCase = true) ||
            title.contains("log in", ignoreCase = true) ||
            title.contains("sign in", ignoreCase = true)
        ) {
            return true
        }
        if (loginPromptSignals.any { html.contains(it, ignoreCase = true) }) return true
        return globalPageChromeSignals.none { html.contains(it, ignoreCase = true) }
    }
}
