package com.raven.app.core.sitespi

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId

/**
 * Shared Cloudflare / DDoS-Guard interstitial and rate-limit HTML markers reused across site plugins.
 */
object SiteChallengeMarkers {
    /** Markers that reliably indicate a browser challenge even without checking page content. */
    val STRICT_CHALLENGE_MARKERS: List<String> = listOf(
        "cf-challenge",
        "Just a moment",
        "Checking your browser",
        "cf-mitigated",
    )

    /** Markers that may also appear passively on valid pages and therefore require missing content. */
    val CONDITIONAL_CHALLENGE_MARKERS: List<String> = listOf(
        "DDoS-Guard",
        "challenge-platform",
        "cf-chl",
    )

    val CHALLENGE_MARKERS: List<String> = STRICT_CHALLENGE_MARKERS + CONDITIONAL_CHALLENGE_MARKERS

    val RATE_LIMIT_MARKERS: List<String> = listOf(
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
}

private fun nativeMarkers(
    operation: Int,
    body: String,
    extraMarkers: List<String>,
    validContentMarkers: List<String>,
): Boolean? = RustParsers.request(operation, {
    text(body)
    strings(extraMarkers)
    strings(validContentMarkers)
}) { flag() }

/**
 * Returns true if the response header or HTML body indicates a browser verification challenge.
 *
 * Passive markers in [SiteChallengeMarkers.CONDITIONAL_CHALLENGE_MARKERS] only trigger when none of
 * [validContentMarkers] are present in [body].
 */
fun isChallengeHtml(
    body: String,
    cfMitigatedHeader: String? = null,
    extraMarkers: List<String> = emptyList(),
    validContentMarkers: List<String> = emptyList(),
): Boolean {
    if (cfMitigatedHeader.equals("challenge", ignoreCase = true)) return true
    if (body.isBlank()) return false
    nativeMarkers(644, body, extraMarkers, validContentMarkers)?.let { return it }
    if (SiteChallengeMarkers.STRICT_CHALLENGE_MARKERS.any { body.contains(it, ignoreCase = true) } ||
        extraMarkers.any { body.contains(it, ignoreCase = true) }
    ) {
        return true
    }
    val hasContent = validContentMarkers.isNotEmpty() &&
        validContentMarkers.any { body.contains(it, ignoreCase = true) }
    return !hasContent && SiteChallengeMarkers.CONDITIONAL_CHALLENGE_MARKERS.any {
        body.contains(it, ignoreCase = true)
    }
}

/**
 * Returns true if [body] matches [SiteChallengeMarkers.RATE_LIMIT_MARKERS] or [extraMarkers]
 * while lacking any marker in [validContentMarkers].
 */
fun isRateLimitHtml(
    body: String,
    extraMarkers: List<String> = emptyList(),
    validContentMarkers: List<String> = emptyList(),
): Boolean {
    if (body.isBlank()) return false
    nativeMarkers(645, body, extraMarkers, validContentMarkers)?.let { return it }
    if (validContentMarkers.isNotEmpty() &&
        validContentMarkers.any { body.contains(it, ignoreCase = true) }
    ) {
        return false
    }
    return SiteChallengeMarkers.RATE_LIMIT_MARKERS.any { body.contains(it, ignoreCase = true) } ||
        extraMarkers.any { body.contains(it, ignoreCase = true) }
}

fun SiteHttpResponse.isChallengeResponse(
    bodyText: String = bodyText(),
    extraMarkers: List<String> = emptyList(),
    validContentMarkers: List<String> = emptyList(),
): Boolean = isChallengeHtml(
    body = bodyText,
    cfMitigatedHeader = header("cf-mitigated"),
    extraMarkers = extraMarkers,
    validContentMarkers = validContentMarkers,
)

/**
 * Maps a non-successful HTTP response into the canonical [SiteException] hierarchy.
 *
 * Callers can override challenge, rate-limit, and region-restriction detection or supply
 * [customError] for site-specific status codes and copy.
 */
fun SiteHttpResponse.toSiteException(
    siteId: SiteId,
    displayName: String,
    bodyText: String = if (isSuccessful) "" else bodyText(),
    challengeDetector: (SiteHttpResponse, String) -> Boolean = { resp, body -> resp.isChallengeResponse(body) },
    rateLimitDetector: ((SiteHttpResponse, String) -> Boolean)? = null,
    regionRestrictedDetector: ((SiteHttpResponse, String) -> Boolean)? = null,
    customError: ((Int, SiteHttpResponse, String) -> SiteException?)? = null,
): SiteException {
    customError?.invoke(code, this, bodyText)?.let { return it }
    return when (code) {
        401 -> SiteException.AuthRequired(
            message = "$displayName 需要登录验证 (HTTP 401)",
            siteId = siteId,
        )
        403 -> when {
            rateLimitDetector?.invoke(this, bodyText) == true -> SiteException.RateLimited(
                retryAfterSeconds = retryAfterSeconds,
                message = "$displayName 触发限流或风控 (HTTP 403)，建议切换代理路线/节点或稍后重试",
                siteId = siteId,
            )
            regionRestrictedDetector?.invoke(this, bodyText) == true -> SiteException.RegionRestricted(siteId)
            challengeDetector(this, bodyText) -> SiteException.Forbidden(
                isChallenge = true,
                message = "$displayName 触发浏览器验证挑战",
                siteId = siteId,
            )
            else -> SiteException.Forbidden(
                isChallenge = false,
                message = "$displayName 拒绝访问（HTTP 403）",
                siteId = siteId,
            )
        }
        404 -> SiteException.NotFound(
            message = "$displayName 资源不存在或已被移除（HTTP 404）",
            siteId = siteId,
        )
        429 -> SiteException.RateLimited(
            retryAfterSeconds = retryAfterSeconds,
            message = "$displayName 请求频率已达限制，请稍后重试 (HTTP 429)",
            siteId = siteId,
        )
        503 -> when {
            rateLimitDetector?.invoke(this, bodyText) == true -> SiteException.RateLimited(
                retryAfterSeconds = retryAfterSeconds,
                message = "$displayName 触发限流或过载 (HTTP 503)，建议切换代理路线/节点或稍后重试",
                siteId = siteId,
            )
            regionRestrictedDetector?.invoke(this, bodyText) == true -> SiteException.RegionRestricted(siteId)
            challengeDetector(this, bodyText) -> SiteException.Forbidden(
                isChallenge = true,
                message = "$displayName 触发浏览器验证挑战",
                siteId = siteId,
            )
            else -> SiteException.Network(
                message = "$displayName 服务暂不可用（HTTP 503）",
                siteId = siteId,
            )
        }
        else -> SiteException.Network(
            message = "$displayName 请求失败：HTTP $code",
            siteId = siteId,
        )
    }
}

/**
 * Throws the mapped [SiteException] when this HTTP response is not 2xx.
 */
fun SiteHttpResponse.throwIfNotSuccessful(
    siteId: SiteId,
    displayName: String,
    bodyText: String = if (isSuccessful) "" else bodyText(),
    challengeDetector: (SiteHttpResponse, String) -> Boolean = { resp, body -> resp.isChallengeResponse(body) },
    rateLimitDetector: ((SiteHttpResponse, String) -> Boolean)? = null,
    regionRestrictedDetector: ((SiteHttpResponse, String) -> Boolean)? = null,
    customError: ((Int, SiteHttpResponse, String) -> SiteException?)? = null,
) {
    if (isSuccessful) return
    throw toSiteException(
        siteId = siteId,
        displayName = displayName,
        bodyText = bodyText,
        challengeDetector = challengeDetector,
        rateLimitDetector = rateLimitDetector,
        regionRestrictedDetector = regionRestrictedDetector,
        customError = customError,
    )
}
