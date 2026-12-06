package com.raven.app.sites.comic

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteHttpResponse
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

internal fun ComicLanguage.languageKeys(): List<String> = when (this) {
    ComicLanguage.ALL -> emptyList()
    ComicLanguage.CHINESE -> listOf("chinese")
    ComicLanguage.JAPANESE -> listOf("japanese")
    ComicLanguage.CHINESE_AND_JAPANESE -> listOf("chinese", "japanese")
}

internal fun SiteHttpResponse.throwIfNotSuccessful(siteId: SiteId, siteName: String) {
    if (isSuccessful) return
    when (code) {
        429 -> throw SiteException.RateLimited(
            retryAfterSeconds = retryAfterSeconds,
            message = "$siteName 请求频率已达限制，请稍后重试",
            siteId = siteId,
        )
        401 -> throw SiteException.AuthRequired(
            message = "$siteName 需要登录验证",
            siteId = siteId,
        )
        403 -> {
            val isChallenge = isChallengeResponse()
            throw SiteException.Forbidden(
                isChallenge = isChallenge,
                message = if (isChallenge) "$siteName 触发浏览器验证挑战" else "$siteName 拒绝访问（HTTP 403）",
                siteId = siteId,
            )
        }
        404 -> throw SiteException.NotFound(
            message = "$siteName 资源不存在或已被移除（HTTP 404）",
            siteId = siteId,
        )
        503 -> if (isChallengeResponse()) {
            throw SiteException.Forbidden(
                isChallenge = true,
                message = "$siteName 触发浏览器验证挑战",
                siteId = siteId,
            )
        } else {
            throw SiteException.Network(message = "$siteName 请求失败：HTTP $code", siteId = siteId)
        }
        509 -> throw SiteException.QuotaExceeded(
            message = "$siteName 图片配额已用尽（HTTP 509）",
            siteId = siteId,
        )
        else -> throw SiteException.Network(
            message = "$siteName 请求失败：HTTP $code",
            siteId = siteId,
        )
    }
}

private fun SiteHttpResponse.isChallengeResponse(): Boolean {
    if (header("cf-mitigated").equals("challenge", ignoreCase = true)) return true
    val body = bodyText()
    return body.contains("cf-challenge", ignoreCase = true) ||
        body.contains("Just a moment", ignoreCase = true) ||
        body.contains("Checking your browser", ignoreCase = true) ||
        body.contains("DDoS-Guard", ignoreCase = true)
}

internal fun JsonElement?.safePrimitiveContent(): String? =
    (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull

internal fun JsonObject.safeString(name: String): String =
    this[name].safePrimitiveContent()?.trim().orEmpty()

internal fun JsonObject.safeInt(name: String): Int? =
    (this[name] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.intOrNull

internal fun JsonObject.safeLong(name: String): Long? =
    (this[name] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.longOrNull

internal fun JsonObject.safeObject(name: String): JsonObject? =
    this[name] as? JsonObject

internal fun JsonObject.safeArray(name: String): JsonArray? =
    this[name] as? JsonArray
