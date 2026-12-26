package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.MirrorLeaseRouter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.SiteParsedResponse
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.retryWithLease
import com.raven.app.core.sitespi.safeInt
import com.raven.app.core.sitespi.safeString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject

internal suspend fun Manwa2SitePlugin.fetchApiPage(
    url: String,
    host: String,
    allowCache: Boolean = true,
    parser: SitePageParser? = null,
): SiteParsedResponse {
    val result = try {
        val request = SiteHttpRequest(
            url = url,
            siteId = SiteId.MANWA2,
            kind = SiteRequestKind.API,
            headers = apiHeaders(host),
            allowCache = allowCache,
        )
        parser?.fetch(httpClient, request) ?: SiteParsedResponse(httpClient.execute(request), null)
    } catch (ce: CancellationException) {
        throw ce
    } catch (se: SiteException) {
        throw se
    } catch (e: Exception) {
        throw SiteException.Network(
            message = "漫蛙2接口请求失败：${e.message ?: "未知错误"}",
            siteId = SiteId.MANWA2,
            cause = e,
        )
    }
    result.response.throwIfNotSuccessful(SiteId.MANWA2, descriptor.displayName)
    return result
}

internal fun Manwa2SitePlugin.parseApiData(body: String): JsonElement {
    val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
        ?: throw SiteException.ParseError("漫蛙2接口响应格式异常", siteId = SiteId.MANWA2)
    val code = root.safeInt("code") ?: 200
    if (code != 200) {
        throw SiteException.ParseError(
            "漫蛙2接口返回 $code：${root.safeString("msg").ifBlank { "未知错误" }}",
            siteId = SiteId.MANWA2,
        )
    }
    return root["data"] ?: throw SiteException.ParseError("漫蛙2接口缺少 data 字段", siteId = SiteId.MANWA2)
}

internal suspend fun Manwa2SitePlugin.resolveActualHost(): String {
    val mirrors = mirrorRouter.candidateHosts()
    val routeKey = httpClient.currentRouteKey(mirrors.map { "https://$it/cate?page=1" })
    fun cachedHost(): String? = resolvedHost
        ?.takeIf { it.mirrors === mirrors && it.routeKey == routeKey && clockMs() < it.expiresAtMs }
        ?.host
    cachedHost()?.let { return it }
    return hostResolveMutex.withLock {
        cachedHost()?.let { return@withLock it }
        val preferred = mirrorRouter.activeHost(routeKey)
        val ordered = buildList {
            if (preferred.isNotBlank()) add(preferred)
            mirrors.forEach { if (it !in this) add(it) }
        }.take(4)

        val resolved = runCatching {
            mirrorRouter.retryWithLease(
                routeKey = routeKey,
                hosts = ordered,
                accept = { it != null },
                fallbackError = { SiteException.Network("漫蛙2镜像探测失败", siteId = SiteId.MANWA2) },
            ) { candidate ->
                val resp = httpClient.execute(
                    com.raven.app.core.sitespi.SiteHttpRequest(
                        url = "https://$candidate/cate?page=1",
                        siteId = SiteId.MANWA2,
                        kind = SiteRequestKind.PAGE,
                        timeoutMs = 5_000L,
                    ),
                )
                if (!resp.isSuccessful) return@retryWithLease null
                ComicUrl.parseStrictHttps(resp.finalUrl)
                    ?.takeIf { descriptor.matchesHost(it.host) || it.host in mirrors }
                    ?.host
            }
        }.onFailure { if (it is CancellationException || it is SiteException.Cancelled) throw it }.getOrNull()
        if (resolved != null) {
            resolvedHost = Manwa2SitePlugin.ResolvedHost(
                resolved, routeKey, mirrors, clockMs() + MirrorLeaseRouter.DEFAULT_LEASE_DURATION_MS,
            )
            return@withLock resolved
        }
        val fallback = preferred.ifBlank { Manwa2SitePlugin.ALL_SITE_HOSTS.first() }
        resolvedHost = Manwa2SitePlugin.ResolvedHost(fallback, routeKey, mirrors, clockMs() + 60_000L)
        fallback
    }
}

internal suspend fun Manwa2SitePlugin.refreshAesKeyIfNeeded() {
    val now = clockMs()
    if (now - lastKeyRefreshAtMs < Manwa2SitePlugin.KEY_REFRESH_COOLDOWN_MS) return
    if (!keyRefreshMutex.tryLock()) return
    try {
        if (clockMs() - lastKeyRefreshAtMs < Manwa2SitePlugin.KEY_REFRESH_COOLDOWN_MS) return
        lastKeyRefreshAtMs = clockMs()
        val host = resolveActualHost()
        val resp = runCatching {
            httpClient.getText(
                url = "https://$host/static/assets/js/base.js",
                siteId = SiteId.MANWA2,
                kind = SiteRequestKind.PAGE,
                headers = mapOf("Referer" to "https://$host/"),
            )
        }.onFailure { if (it is CancellationException || it is SiteException.Cancelled) throw it }.getOrNull() ?: return
        if (resp.isSuccessful) {
            ManwaImageAesProtocol.extractAesKeyFromJs(resp.bodyText())?.let { extracted ->
                currentAesKey = extracted
            }
        }
    } finally {
        keyRefreshMutex.unlock()
    }
}

internal fun Manwa2SitePlugin.apiHeaders(host: String): Map<String, String> = mapOf(
    "Accept" to "*/*",
    "Origin" to "https://$host",
    "Referer" to "https://$host/cate?page=1",
    "X-Requested-With" to "XMLHttpRequest",
)
