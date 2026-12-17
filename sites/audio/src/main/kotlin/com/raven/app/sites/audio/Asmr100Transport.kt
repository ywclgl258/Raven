package com.raven.app.sites.audio

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.IOException

private const val MAX_RETRY_DELAY_MS: Long = 10_000L
private const val EMPTY_SEARCH_RESPONSE: String = """{"works":[],"pagination":{"totalCount":0}}"""

// ---- transport ----

internal suspend fun Asmr100SitePlugin.getApiJson(url: String): String {
    var lastError: SiteException? = null
    for (host in Asmr100SitePlugin.API_BASE_CANDIDATES) {
        val target = if (host == Asmr100SitePlugin.API_BASE) {
            url
        } else {
            url.replaceFirst(Asmr100SitePlugin.API_BASE, host)
        }
        try {
            val response = http.execute(
                SiteHttpRequest(
                    url = target,
                    siteId = Asmr100SitePlugin.SITE_ID,
                    method = SiteHttpMethod.GET,
                    kind = SiteRequestKind.API,
                    allowCache = true,
                ),
            )
            if (response.isSuccessful) {
                val text = response.bodyText()
                if (Asmr100SitePlugin.looksLikeJson(text)) return text
                RavenLog.w(
                    "Asmr100",
                    "non-JSON API response from $target: ${text.take(160)}",
                )
                lastError = SiteException.ParseError(
                    "音声 API 节点 $host 返回了非 JSON 内容",
                    siteId = Asmr100SitePlugin.SITE_ID,
                )
                continue
            }
            lastError = this.toSiteException(response)
            if (response.code == 401 || response.code == 404) throw lastError
        } catch (ce: CancellationException) {
            throw ce
        } catch (se: SiteException) {
            if (se is SiteException.NotFound || se is SiteException.AuthRequired) throw se
            lastError = se
        } catch (io: IOException) {
            lastError = SiteException.Network(
                "音声 API 请求失败：${io.message.orEmpty()}",
                siteId = Asmr100SitePlugin.SITE_ID,
                cause = io,
            )
        }
    }
    throw lastError ?: SiteException.Network("音声 API 全部节点不可用", siteId = Asmr100SitePlugin.SITE_ID)
}

internal suspend fun Asmr100SitePlugin.postApiJson(
    path: String,
    body: String,
    allowCache: Boolean,
): String {
    var lastError: SiteException? = null
    val isSearch = path == "/api/search/"
    for (host in Asmr100SitePlugin.API_BASE_CANDIDATES) {
        try {
            val response = http.execute(
                SiteHttpRequest(
                    url = "$host$path",
                    siteId = Asmr100SitePlugin.SITE_ID,
                    method = SiteHttpMethod.POST,
                    kind = SiteRequestKind.API,
                    headers = mapOf("Content-Type" to "application/json"),
                    body = body.encodeToByteArray(),
                    allowCache = allowCache,
                ),
            )
            if (response.isSuccessful) {
                val text = response.bodyText()
                if (Asmr100SitePlugin.looksLikeJson(text)) return text
                RavenLog.w(
                    "Asmr100",
                    "non-JSON POST response from $host$path: ${text.take(160)}",
                )
                lastError = SiteException.ParseError(
                    "音声 API 节点 $host 返回了非 JSON 内容",
                    siteId = Asmr100SitePlugin.SITE_ID,
                )
                continue
            }
            lastError = this.toSiteException(response)
            if (response.code == 401) throw lastError
            if (response.code == 404) {
                if (isSearch) continue
                throw lastError
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (se: SiteException) {
            if (se is SiteException.AuthRequired) throw se
            if (se is SiteException.NotFound && !isSearch) throw se
            lastError = se
        } catch (io: IOException) {
            lastError = SiteException.Network(
                "音声 API 请求失败：${io.message.orEmpty()}",
                siteId = Asmr100SitePlugin.SITE_ID,
                cause = io,
            )
        }
    }
    if (isSearch && lastError is SiteException.NotFound) return EMPTY_SEARCH_RESPONSE
    throw lastError ?: SiteException.Network("音声 API 全部节点不可用", siteId = Asmr100SitePlugin.SITE_ID)
}

internal fun Asmr100SitePlugin.computeRetryDelayMs(retryAfterSeconds: Long?): Long {
    if (rateLimitBackoffMs <= 0L) return 0L
    val retryMs = retryAfterSeconds?.takeIf { it > 0L }?.times(1_000L)
    return (retryMs ?: rateLimitBackoffMs).coerceAtMost(MAX_RETRY_DELAY_MS)
}

internal fun Asmr100SitePlugin.toSiteException(response: SiteHttpResponse): SiteException = when (response.code) {
    401 -> SiteException.AuthRequired(
        message = if (asmrAuthProvider.hasBearerToken()) {
            "ASMR Online 登录状态已失效，请重新登录 (HTTP 401)"
        } else {
            "该接口需要登录 ASMR Online 账号后访问 (HTTP 401)"
        },
        siteId = Asmr100SitePlugin.SITE_ID,
    )
    429 -> SiteException.RateLimited(
        retryAfterSeconds = response.retryAfterSeconds,
        message = "音声 API 限流，请稍后重试 (HTTP 429)",
        siteId = Asmr100SitePlugin.SITE_ID,
    )
    403 -> SiteException.Forbidden(
        isChallenge = false,
        message = "访问被拒绝 (HTTP 403)",
        siteId = Asmr100SitePlugin.SITE_ID,
    )
    404 -> SiteException.NotFound("目标内容不存在 (HTTP 404)", siteId = Asmr100SitePlugin.SITE_ID)
    else -> SiteException.Network("音声 API 请求失败：HTTP ${response.code}", siteId = Asmr100SitePlugin.SITE_ID)
}

internal fun Asmr100SitePlugin.parseJsonObject(text: String): JsonObject =
    try {
        Json.parseToJsonElement(text).jsonObject
    } catch (error: IllegalArgumentException) {
        RavenLog.w("Asmr100", "invalid JSON object payload: ${text.take(300)}")
        throw SiteException.ParseError("音声 API 响应不是合法 JSON", siteId = Asmr100SitePlugin.SITE_ID, cause = error)
    }

internal fun Asmr100SitePlugin.parseJsonArray(text: String): JsonArray =
    try {
        Json.parseToJsonElement(text).jsonArray
    } catch (error: IllegalArgumentException) {
        RavenLog.w("Asmr100", "invalid JSON array payload: ${text.take(300)}")
        throw SiteException.ParseError(
            "音声目录 API 响应不是合法 JSON 数组",
            siteId = Asmr100SitePlugin.SITE_ID,
            cause = error,
        )
    }

/** 音轨树根：对象包装成单元素列表，数组直接展开为根节点列表。 */
internal fun Asmr100SitePlugin.parseJsonNodes(text: String): List<JsonObject> =
    try {
        when (val element = Json.parseToJsonElement(text)) {
            is JsonObject -> listOf(element)
            is JsonArray -> element.mapNotNull { it as? JsonObject }
            else -> emptyList()
        }
    } catch (error: IllegalArgumentException) {
        RavenLog.w("Asmr100", "invalid JSON payload: ${text.take(300)}")
        throw SiteException.ParseError("音声 API 响应不是合法 JSON", siteId = Asmr100SitePlugin.SITE_ID, cause = error)
    }
