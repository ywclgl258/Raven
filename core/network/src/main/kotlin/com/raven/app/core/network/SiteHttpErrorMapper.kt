package com.raven.app.core.network

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteAuthCancelledException
import com.raven.app.core.sitespi.SiteHttpResponse
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

/**
 * Deterministic mapper from HTTP responses and transport exceptions to Raven's sealed [SiteException].
 */
object SiteHttpErrorMapper {
    private val contentMarkers = listOf(
        "article-fulltext",
        "items-row",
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
        "video-img-box",
        "pcVideoListItem",
        "thumbnail group",
    )

    fun isChallengeHtml(body: String): Boolean {
        if (body.contains("Checking your browser", ignoreCase = true)) return true
        if (body.contains("Just a moment", ignoreCase = true)) return true
        if (body.contains("cf-mitigated", ignoreCase = true)) return true
        if (isCloudflareBlockPage(body)) return true
        if (body.contains("DDoS-Guard", ignoreCase = true) && !body.contains("class=\"thumbs")) return true
        if (body.contains("challenge-platform", ignoreCase = true) && !hasPageContent(body)) return true
        return false
    }

    /**
     * Cloudflare's hard block page (`Attention Required!`) offers no interactive challenge, but a
     * verified browser session resolves it, so it must start the same browser fallback.
     */
    private fun isCloudflareBlockPage(body: String): Boolean {
        if (!body.contains("cloudflare", ignoreCase = true)) return false
        if (hasPageContent(body)) return false
        return body.contains("Attention Required", ignoreCase = true) ||
            body.contains("you have been blocked", ignoreCase = true)
    }

    fun isChallengeResponse(response: SiteHttpResponse, bodyText: String = response.bodyText()): Boolean {
        if (response.header("cf-mitigated")?.equals("challenge", ignoreCase = true) == true) return true
        return isChallengeHtml(bodyText)
    }

    fun fromResponse(
        response: SiteHttpResponse,
        siteId: SiteId? = null,
        checkChallenge: Boolean = false,
    ): SiteException? {
        if (response.isSuccessful) {
            if (checkChallenge && isChallengeResponse(response)) {
                return SiteException.Forbidden(
                    isChallenge = true,
                    message = "站点要求浏览器验证，请稍后重试或调整网络",
                    siteId = siteId,
                )
            }
            return null
        }
        return when (response.code) {
            401 -> SiteException.AuthRequired(
                message = "需要登录验证 (HTTP 401)",
                siteId = siteId,
            )
            403 -> {
                val challenge = isChallengeResponse(response)
                SiteException.Forbidden(
                    isChallenge = challenge,
                    message = if (challenge) "站点触发浏览器验证挑战 (HTTP 403)" else "访问被拒绝 (HTTP 403)",
                    siteId = siteId,
                )
            }
            404 -> SiteException.NotFound(
                message = "目标资源不存在 (HTTP 404)",
                siteId = siteId,
            )
            429 -> SiteException.RateLimited(
                retryAfterSeconds = response.retryAfterSeconds,
                message = "当前路线已触发站点限流 (HTTP 429)，建议切换代理路线/节点或稍后重试",
                siteId = siteId,
            )
            503 -> {
                if (isChallengeResponse(response)) {
                    SiteException.Forbidden(
                        isChallenge = true,
                        message = "站点触发浏览器验证挑战 (HTTP 503)",
                        siteId = siteId,
                    )
                } else {
                    SiteException.Network(
                        message = "请求失败：HTTP ${response.code}",
                        siteId = siteId,
                    )
                }
            }
            509 -> SiteException.QuotaExceeded(
                message = "图片或流量配额已用尽 (HTTP 509)",
                siteId = siteId,
            )
            else -> SiteException.Network(
                message = "请求失败：HTTP ${response.code}",
                siteId = siteId,
            )
        }
    }

    fun fromThrowable(error: Throwable, siteId: SiteId? = null): SiteException {
        if (error is SiteException) return error
        // Interceptor-level cancellation (e.g. an authEpoch guard inside `decorateRequestHeaders`)
        // surfaces as IOException so OkHttp's dispatcher does not cancel the whole call and lose
        // the failure semantics. Unwrap it back into the typed Cancelled exception here.
        if (error is SiteAuthCancelledException) {
            return SiteException.Cancelled(error.message.orEmpty(), siteId = siteId ?: error.siteId, cause = error)
        }
        findSiteExceptionCause(error)?.let { return it }
        if (isTlsFailure(error)) {
            return SiteException.TlsError(
                message = "TLS 安全连接失败：${error.message.orEmpty()}",
                siteId = siteId,
                cause = error,
            )
        }
        return SiteException.Network(
            message = "网络请求失败：${error.message.orEmpty()}",
            siteId = siteId,
            cause = error,
        )
    }

    private fun findSiteExceptionCause(error: Throwable): SiteException? {
        var current: Throwable? = error.cause
        var depth = 0
        while (current != null && current !== error && depth < 8) {
            if (current is SiteException) return current
            current = current.cause
            depth++
        }
        return null
    }

    fun isTlsFailure(error: Throwable): Boolean {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 12) {
            if (current is SSLException || current is CertificateException) {
                return true
            }
            current = current.cause
            depth++
        }
        return false
    }

    private fun hasPageContent(body: String): Boolean =
        body.contains("</video", ignoreCase = true) ||
            body.contains("class=\"thumbs", ignoreCase = true) ||
            contentMarkers.any { body.contains(it, ignoreCase = true) }
}
