package com.raven.app.sites.comic

import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal suspend fun NhentaiSitePlugin.fetchCdn(forceRefresh: Boolean): NhentaiSitePlugin.NhentaiCdn =
    cdnMutex.withLock {
        if (!forceRefresh) {
            cdnCache.get(NhentaiSitePlugin.CDN_CACHE_KEY)?.let { return@withLock it }
        }
        val element = fetchJson("${descriptor.baseUrl}/api/v2/cdn", forceRefresh)
        val parsed = parseCdn(element.asObjectOrThrow("nhentai CDN 响应格式无效"))
        cdnCache.put(NhentaiSitePlugin.CDN_CACHE_KEY, parsed)
        parsed
    }

internal suspend fun NhentaiSitePlugin.fetchGalleryInfo(id: String, forceRefresh: Boolean): JsonObject {
    if (!forceRefresh) {
        galleryCache.get(id)?.let { return it }
    }
    val element = fetchJson("${descriptor.baseUrl}/api/v2/galleries/$id", forceRefresh)
    val obj = element.asObjectOrThrow("nhentai 画廊详情格式无效")
    galleryCache.put(id, obj)
    return obj
}

internal suspend fun NhentaiSitePlugin.fetchRelatedGalleries(
    id: String,
    cdn: NhentaiSitePlugin.NhentaiCdn,
): List<MediaItem> =
    runCatching {
        val element = fetchJson("${descriptor.baseUrl}/api/v2/galleries/$id/related")
        val array = when (element) {
            is JsonArray -> element
            is JsonObject -> element["result"]?.asArrayOrNull()
            else -> null
        }.orEmpty()
        array.mapNotNull { el ->
            (el as? JsonObject)?.let { obj -> runCatching { parseMediaItem(obj, cdn) }.getOrNull() }
        }.filter { it.id != id }.distinctBy { it.id }
    }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())

internal suspend fun NhentaiSitePlugin.fetchJson(url: String, forceRefresh: Boolean = false): JsonElement =
    apiRequestMutex.withLock {
        if (!forceRefresh) {
            apiResponseCache.get(url)?.let { return@withLock it }
        }
        val element = requestJson(url, forceRefresh)
        apiResponseCache.put(url, element)
        element
    }

private suspend fun NhentaiSitePlugin.requestJson(url: String, forceRefresh: Boolean): JsonElement {
    val response = try {
        httpClient.getText(
            url = url,
            siteId = SiteId.NHENTAI,
            kind = SiteRequestKind.API,
            allowCache = !forceRefresh,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: SiteException) {
        throw e
    } catch (e: Exception) {
        throw SiteException.Network(
            message = "nhentai 网络请求失败：${e.message ?: "未知错误"}",
            siteId = SiteId.NHENTAI,
            cause = e,
        )
    }

    when (response.code) {
        429 -> throw SiteException.RateLimited(
            retryAfterSeconds = response.retryAfterSeconds,
            message = "nhentai 请求频率已达限制，请稍后重试",
            siteId = SiteId.NHENTAI,
        )
        401 -> throw SiteException.AuthRequired(
            message = "nhentai 需要登录验证",
            siteId = SiteId.NHENTAI,
        )
        403 -> {
            val isChallenge = isNhentaiChallenge(response)
            throw SiteException.Forbidden(
                isChallenge = isChallenge,
                message = if (isChallenge) "nhentai 触发浏览器验证挑战" else "nhentai 暂时拒绝访问，请稍后重试",
                siteId = SiteId.NHENTAI,
            )
        }
        404 -> throw SiteException.NotFound(
            message = "该画廊已被原站移除或不存在",
            siteId = SiteId.NHENTAI,
        )
        503 -> {
            val isChallenge = isNhentaiChallenge(response)
            if (isChallenge) {
                throw SiteException.Forbidden(
                    isChallenge = true,
                    message = "nhentai 触发浏览器验证挑战",
                    siteId = SiteId.NHENTAI,
                )
            }
            throw SiteException.Network("nhentai 服务暂时不可用：HTTP 503", siteId = SiteId.NHENTAI)
        }
    }
    if (!response.isSuccessful) {
        throw SiteException.Network("nhentai 读取失败：HTTP ${response.code}", siteId = SiteId.NHENTAI)
    }
    return try {
        json.parseToJsonElement(response.bodyText())
    } catch (e: Exception) {
        throw SiteException.ParseError("nhentai JSON 解析失败：${e.message}", siteId = SiteId.NHENTAI, cause = e)
    }
}

private fun NhentaiSitePlugin.isNhentaiChallenge(response: com.raven.app.core.sitespi.SiteHttpResponse): Boolean {
    if (response.header("cf-mitigated").equals("challenge", ignoreCase = true)) return true
    val body = response.bodyText()
    return body.contains("cf-challenge", ignoreCase = true) ||
        body.contains("Just a moment", ignoreCase = true) ||
        body.contains("Checking your browser", ignoreCase = true) ||
        body.contains("DDoS-Guard", ignoreCase = true)
}
