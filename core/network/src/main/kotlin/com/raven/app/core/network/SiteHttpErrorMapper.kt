package com.raven.app.core.network

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteAuthCancelledException
import com.raven.app.core.sitespi.SiteHttpResponse
import java.util.Locale
import kotlinx.coroutines.CancellationException

/**
 * Deterministic mapper from HTTP responses and transport exceptions to Raven's sealed [SiteException].
 */
object SiteHttpErrorMapper {
    private val contentMarkers = listOf(
        "article-fulltext",
        "items-row",
        "entry-title",
        "entry-content",
        "generate-columns",
        "post-thumbnail",
        "wp-content",
        "wp-block-post",
        "rt-holder",
        "post-item",
        "gallery-1",
        "gallery-item",
        "gallery-thumbs",
        "image-list",
        "photo-list",
        "__next_f",
        "chapter-list",
        "chapter-item",
        "book-list",
        "book-item",
        "novel-content",
        "reader-content",
        "directory-list",
        "directory-item",
        "listing-item",
        "item-list",
        "catalog-list",
        "<main",
        "<article",
        "id=\"content",
        "class=\"content",
        "video-card",
        "video-item-container",
        "video-img-box",
        "pcVideoListItem",
        "thumbnail group",
        "no results",
        "nothing found",
        "search-empty",
        "empty-state",
        "暂无结果",
        "暂无内容",
        "没有找到",
    )

    private val challengeDomMarkers = listOf(
        "cf-browser-verification",
        "challenge-platform",
        "cf_chl_opt",
        "turnstile",
        "DDoS-Guard",
    )

    private val titleRegex = Regex(
        "<title[^>]*>(.*?)</title>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    fun isChallengeHtml(body: String): Boolean =
        challengeEvidence(body, success = true, declaredHtml = false)

    private fun challengeEvidence(body: String, success: Boolean, declaredHtml: Boolean): Boolean {
        if (body.isBlank()) return false
        val json = body.firstOrNull { !it.isWhitespace() }.let { it == '{' || it == '[' }
        if (success && json) return false
        val title = hasChallengeTitle(body)
        val widget = !title && challengeDomMarkers.any { body.contains(it, ignoreCase = true) }
        val provider = !title && !widget && body.contains("cloudflare", ignoreCase = true)
        if (!title && !widget && !provider) return false
        val blocked = provider && (body.contains("Attention Required", ignoreCase = true) ||
            body.contains("you have been blocked", ignoreCase = true))
        val markup = body.contains("<html", ignoreCase = true) || body.contains("<!doctype", ignoreCase = true)
        val content = hasPageContent(body)
        return RustParsers.request(605, {
            flag(success)
            flag(declaredHtml)
            flag(markup)
            flag(json)
            flag(title)
            flag(widget)
            flag(provider)
            flag(blocked)
            flag(content)
        }) { flag() } ?: ((!success || (!json && (declaredHtml || markup))) &&
            !content && (title || widget || (provider && blocked)))
    }

    private fun hasChallengeTitle(body: String): Boolean {
        val title = titleRegex.find(body)?.groupValues?.getOrNull(1) ?: return false
        return title.contains("Just a moment", ignoreCase = true) ||
            title.contains("Checking your browser", ignoreCase = true)
    }

    fun isChallengeResponse(response: SiteHttpResponse, bodyText: String? = null): Boolean {
        if (response.header("cf-mitigated")?.equals("challenge", ignoreCase = true) == true) return true
        val contentType = response.header("Content-Type")?.lowercase(Locale.ROOT).orEmpty()
        if (isBinaryContentType(contentType) || "json" in contentType) return false
        // Avoid allocating a String for JSON, media and header-only rejections.
        return challengeEvidence(bodyText ?: response.bodyText(), response.isSuccessful, "html" in contentType)
    }

    private fun isBinaryContentType(contentType: String): Boolean =
        contentType.startsWith("image/") ||
            contentType.startsWith("video/") ||
            contentType.startsWith("audio/") ||
            contentType.startsWith("application/octet-stream")

    fun fromResponse(
        response: SiteHttpResponse,
        siteId: SiteId? = null,
        checkChallenge: Boolean = false,
    ): SiteException? = errorFor(responsePlan(response.code, checkChallenge, false), response, siteId)

    internal fun errorFor(plan: HttpResponsePlan, response: SiteHttpResponse, siteId: SiteId?): SiteException? {
        if (plan.inspect && isChallengeResponse(response)) {
            return SiteException.Forbidden(
                isChallenge = true,
                message = if (response.isSuccessful) "站点要求浏览器验证，请稍后重试或调整网络"
                    else "站点触发浏览器验证挑战 (HTTP ${response.code})",
                siteId = siteId,
            )
        }
        return when (plan.outcome) {
            HttpOutcome.OK -> null
            HttpOutcome.AUTH -> SiteException.AuthRequired("需要登录验证 (HTTP 401)", siteId = siteId)
            HttpOutcome.FORBIDDEN -> SiteException.Forbidden(
                isChallenge = false, message = "访问被拒绝 (HTTP 403)", siteId = siteId,
            )
            HttpOutcome.MISSING -> SiteException.NotFound("目标资源不存在 (HTTP 404)", siteId = siteId)
            HttpOutcome.RATE_LIMIT -> SiteException.RateLimited(
                retryAfterSeconds = response.retryAfterSeconds,
                message = "当前路线已触发站点限流 (HTTP 429)，建议切换代理路线/节点或稍后重试",
                siteId = siteId,
            )
            HttpOutcome.QUOTA -> SiteException.QuotaExceeded("图片或流量配额已用尽 (HTTP 509)", siteId = siteId)
            HttpOutcome.NETWORK -> SiteException.Network("请求失败：HTTP ${response.code}", siteId = siteId)
        }
    }

    fun fromThrowable(error: Throwable, siteId: SiteId? = null): SiteException {
        if (error is CancellationException) throw error
        if (error is SiteException) return error
        // Interceptor-level cancellation (e.g. an authEpoch guard inside `decorateRequestHeaders`)
        // surfaces as IOException so OkHttp's dispatcher does not cancel the whole call and lose
        // the failure semantics. Unwrap it back into the typed Cancelled exception here.
        val failure = classifyFailure(error)
        when (val source = failure.source) {
            is SiteException -> return source
            is SiteAuthCancelledException -> return SiteException.Cancelled(
                source.message.orEmpty(), siteId = siteId ?: source.siteId, cause = error,
            )
        }
        if (failure.tls) {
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

    fun isTlsFailure(error: Throwable): Boolean = classifyFailure(error).tls

    private fun hasPageContent(body: String): Boolean =
        body.contains("</video", ignoreCase = true) ||
            body.contains("class=\"thumbs", ignoreCase = true) ||
            contentMarkers.any { body.contains(it, ignoreCase = true) }
}
