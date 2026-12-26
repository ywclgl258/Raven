package com.raven.app.sites.audio

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.toSiteException as mapHttpStatusToSiteException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.IOException

private const val EMPTY_SEARCH_RESPONSE: String = """{"works":[],"pagination":{"totalCount":0}}"""

// ---- transport ----

internal data class AudioJson(val text: String, val frame: ByteArray? = null)

internal suspend fun Asmr100SitePlugin.getApiPage(url: String, parser: SitePageParser? = null): AudioJson =
    requestJson(url, body = null, allowCache = true, parser = parser)

internal suspend fun Asmr100SitePlugin.postApiJson(path: String, body: String, allowCache: Boolean): String =
    requestJson(path, body.encodeToByteArray(), allowCache).text

private fun nextOrigin(preferred: Int, attempt: Int, search: Boolean, error: SiteException?): Int {
    val count = Asmr100Constants.API_BASE_CANDIDATES.size
    val origin = RustParsers.request(34, {
        int(count)
        int(preferred)
        int(attempt)
        flag(search)
        int(when (error) {
            is SiteException.AuthRequired -> 401
            is SiteException.NotFound -> 404
            else -> 0
        })
    }) {
        int().also { require(it in -2 until count) }
    }
    return checkNotNull(origin) { "Rust op 34 unavailable" }
}

private suspend fun Asmr100SitePlugin.requestJson(
    target: String, body: ByteArray?, allowCache: Boolean, parser: SitePageParser? = null,
): AudioJson {
    val hosts = Asmr100Constants.API_BASE_CANDIDATES
    val preferred = hosts.indexOf(preferredApiBase).coerceAtLeast(0)
    val search = body != null && target == "/api/search/"
    val template = SiteHttpRequest(
        url = if (body == null) target else Asmr100Constants.API_BASE + target,
        siteId = id, kind = SiteRequestKind.API, allowCache = allowCache,
        method = if (body == null) SiteHttpMethod.GET else SiteHttpMethod.POST,
        headers = if (body == null) emptyMap() else mapOf("Content-Type" to "application/json"),
        body = body,
    )
    var lastError: SiteException? = null
    for (attempt in 0..hosts.size) {
        val index = nextOrigin(preferred, attempt, search, lastError)
        if (index == -2 && search && lastError is SiteException.NotFound) return AudioJson(EMPTY_SEARCH_RESPONSE)
        val host = hosts.getOrNull(index) ?: break
        val url = template.url.replaceFirst(Asmr100Constants.API_BASE, host)
        lastError = try {
            val request = template.copy(url = url)
            val result = parser?.fetch(http, request)
            val response = result?.response ?: http.execute(request)
            if (response.isSuccessful) {
                val text = response.bodyText()
                if (result?.parsedFrame != null || Asmr100SitePlugin.looksLikeJson(text)) {
                    preferredApiBase = host
                    return AudioJson(text, result?.parsedFrame)
                }
                RavenLog.w("Asmr100", "non-JSON API response from $host")
                SiteException.ParseError("音声 API 节点 $host 返回了非 JSON 内容", siteId = id)
            } else toSiteException(response)
        } catch (ce: CancellationException) {
            throw ce
        } catch (se: SiteException) {
            se
        } catch (io: IOException) {
            SiteException.Network("音声 API 请求失败：${io.message.orEmpty()}", siteId = id, cause = io)
        }
    }
    throw lastError ?: SiteException.Network("音声 API 全部节点不可用", siteId = id)
}

internal fun Asmr100SitePlugin.toSiteException(response: SiteHttpResponse): SiteException =
    response.mapHttpStatusToSiteException(
        siteId = Asmr100SitePlugin.SITE_ID,
        displayName = "音声 API",
        challengeDetector = { _, _ -> false },
        customError = { code, resp, _ ->
            when (code) {
                401 -> SiteException.AuthRequired(
                    message = if (asmrAuthProvider.hasBearerToken()) {
                        "ASMR Online 登录状态已失效，请重新登录 (HTTP 401)"
                    } else {
                        "该接口需要登录 ASMR Online 账号后访问 (HTTP 401)"
                    },
                    siteId = Asmr100SitePlugin.SITE_ID,
                )
                429 -> SiteException.RateLimited(
                    retryAfterSeconds = resp.retryAfterSeconds,
                    message = "音声 API 限流，请稍后重试 (HTTP 429)",
                    siteId = Asmr100SitePlugin.SITE_ID,
                )
                403 -> SiteException.Forbidden(
                    isChallenge = false,
                    message = "访问被拒绝 (HTTP 403)",
                    siteId = Asmr100SitePlugin.SITE_ID,
                )
                404 -> SiteException.NotFound("目标内容不存在 (HTTP 404)", siteId = Asmr100SitePlugin.SITE_ID)
                else -> SiteException.Network("音声 API 请求失败：HTTP $code", siteId = Asmr100SitePlugin.SITE_ID)
            }
        },
    )

internal fun Asmr100SitePlugin.parseJsonObject(text: String): JsonObject =
    try {
        Json.parseToJsonElement(text).jsonObject
    } catch (error: IllegalArgumentException) {
        RavenLog.w("Asmr100", "invalid JSON object, length=${text.length}")
        throw SiteException.ParseError("音声 API 响应不是合法 JSON", siteId = Asmr100SitePlugin.SITE_ID, cause = error)
    }

internal fun Asmr100SitePlugin.parseJsonArray(text: String): JsonArray =
    try {
        Json.parseToJsonElement(text).jsonArray
    } catch (error: IllegalArgumentException) {
        RavenLog.w("Asmr100", "invalid JSON array, length=${text.length}")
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
        RavenLog.w("Asmr100", "invalid JSON, length=${text.length}")
        throw SiteException.ParseError("音声 API 响应不是合法 JSON", siteId = Asmr100SitePlugin.SITE_ID, cause = error)
    }
