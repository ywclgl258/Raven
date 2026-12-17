package com.raven.app.sites.video

import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.IOException

internal object VideoSiteHttp {
    suspend fun fetchHtml(
        http: HttpClientAdapter,
        siteId: SiteId,
        url: String,
        headers: Map<String, String> = emptyMap(),
        allowCache: Boolean = true,
        rateLimitBackoffMs: Long = 1_000L,
        recognizesPage: ((String) -> Boolean)? = null,
        allowCookies: Boolean = true,
        authEpoch: Long? = null,
    ): Pair<SiteHttpResponse, String> {
        for (attempt in 1..2) {
            val response = try {
                http.execute(
                    SiteHttpRequest(
                        url = url,
                        siteId = siteId,
                        method = SiteHttpMethod.GET,
                        kind = SiteRequestKind.PAGE,
                        headers = headers,
                        allowCookies = allowCookies,
                        allowCache = allowCache,
                        authEpoch = authEpoch,
                    ),
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: SiteException) {
                throw se
            } catch (io: IOException) {
                throw SiteException.Network("网络请求失败：${io.message.orEmpty()}", siteId = siteId, cause = io)
            }

            if (response.code == 429 && attempt == 1) {
                val waitMs = computeRetryWaitMs(response.retryAfterSeconds, rateLimitBackoffMs)
                if (waitMs > 0L) delay(waitMs)
                continue
            }
            val text = VideoSiteResponse.ensureSuccess(response, siteId, recognizesPage = recognizesPage)
            return response to text
        }
        throw SiteException.RateLimited(
            message = "站点请求触发限流，建议切换代理路线/节点或稍后重试",
            siteId = siteId,
        )
    }

    suspend fun fetchHtmlWithMirror(
        http: HttpClientAdapter,
        router: HostRouter,
        siteId: SiteId,
        url: String,
        headers: Map<String, String> = emptyMap(),
        allowCache: Boolean = true,
        rateLimitBackoffMs: Long = 1_000L,
        recognizesPage: ((String) -> Boolean)? = null,
    ): Pair<SiteHttpResponse, String> {
        val candidates = router.candidateHosts()
        val routeKey = http.currentRouteKey(candidates.map { "https://$it" })
        val preferredHost = router.activeHost(routeKey)
        val orderedHosts = buildList {
            if (preferredHost.isNotBlank()) add(preferredHost)
            candidates.forEach { host ->
                if (host.isNotBlank() && host !in this) add(host)
            }
        }
        if (orderedHosts.isEmpty()) {
            return fetchHtml(http, siteId, url, headers, allowCache, rateLimitBackoffMs, recognizesPage)
        }

        var firstError: SiteException? = null
        for (host in orderedHosts) {
            val targetUrl = router.rewriteUrl(url, host)
            for (attempt in 1..2) {
                try {
                    val response = http.execute(
                        SiteHttpRequest(
                            url = targetUrl,
                            siteId = siteId,
                            method = SiteHttpMethod.GET,
                            kind = SiteRequestKind.PAGE,
                            headers = headers,
                            allowCache = allowCache,
                        ),
                    )
                    if (response.code == 429 && attempt == 1) {
                        val waitMs = computeRetryWaitMs(response.retryAfterSeconds, rateLimitBackoffMs)
                        if (waitMs > 0L) delay(waitMs)
                        continue
                    }
                    val text = VideoSiteResponse.ensureSuccess(
                        response = response,
                        siteId = siteId,
                        checkChallenge = true,
                        recognizesPage = recognizesPage,
                    )
                    router.reportHostSuccess(host, routeKey)
                    return response to text
                } catch (ce: CancellationException) {
                    throw ce
                } catch (error: SiteException) {
                    val retryable = when (error) {
                        is SiteException.Forbidden,
                        is SiteException.Network,
                        is SiteException.TlsError -> true
                        else -> false
                    }
                    if (!retryable) throw error
                    router.reportHostFailure(host, routeKey, error)
                    if (firstError == null) firstError = error
                    break
                } catch (io: IOException) {
                    val wrapped = SiteException.Network("网络请求失败：${io.message.orEmpty()}", siteId = siteId, cause = io)
                    router.reportHostFailure(host, routeKey, wrapped)
                    if (firstError == null) firstError = wrapped
                    break
                }
            }
        }
        throw firstError ?: SiteException.Network("所有镜像节点均不可用", siteId = siteId)
    }

    suspend fun fetchApiText(
        http: HttpClientAdapter,
        siteId: SiteId,
        url: String,
        headers: Map<String, String> = emptyMap(),
        allowCache: Boolean = true,
        authEpoch: Long? = null,
        rateLimitBackoffMs: Long = 1_000L,
    ): Pair<SiteHttpResponse, String> {
        for (attempt in 1..2) {
            val response = try {
                http.execute(
                    SiteHttpRequest(
                        url = url,
                        siteId = siteId,
                        method = SiteHttpMethod.GET,
                        kind = SiteRequestKind.API,
                        headers = headers,
                        allowCache = allowCache,
                        authEpoch = authEpoch,
                    ),
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: SiteException) {
                throw se
            } catch (io: IOException) {
                throw SiteException.Network("API 请求失败：${io.message.orEmpty()}", siteId = siteId, cause = io)
            }
            if (authEpoch != null && !allowCache && (response.finalUrl != url || response.fromCache)) {
                throw SiteException.ParseError("无法验证账号响应来源", siteId)
            }
            if (authEpoch != null && response.header("cf-mitigated").equals("challenge", true)) {
                throw SiteException.Forbidden(true, siteId = siteId)
            }
            if (response.code == 429 && attempt == 1) {
                val waitMs = computeRetryWaitMs(response.retryAfterSeconds, rateLimitBackoffMs)
                if (waitMs > 0L) delay(waitMs)
                continue
            }
            val text = VideoSiteResponse.ensureSuccess(response, siteId, checkChallenge = false)
            return response to text
        }
        throw SiteException.RateLimited(
            message = "API 请求触发限流，建议切换代理路线/节点或稍后重试",
            siteId = siteId,
        )
    }

    private fun computeRetryWaitMs(retryAfterSeconds: Long?, defaultBackoffMs: Long): Long {
        if (retryAfterSeconds == null) return defaultBackoffMs.coerceAtLeast(0L)
        return retryAfterSeconds.coerceIn(0L, 120L) * 1000L
    }

    fun extractSetCookies(response: SiteHttpResponse): Map<String, String> {
        val rawHeaders = response.headers("Set-Cookie")
        if (rawHeaders.isEmpty()) return emptyMap()
        val cookies = LinkedHashMap<String, String>()
        for (header in rawHeaders) {
            val pair = header.substringBefore(';').trim()
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val name = pair.substring(0, eqIdx).trim()
            val value = pair.substring(eqIdx + 1).trim()
            val lowerHeader = header.lowercase()
            val expired = lowerHeader.contains("max-age=0") || value.equals("deleted", ignoreCase = true)
            if (name.isNotEmpty() && !expired) {
                cookies[name] = value
            }
        }
        return cookies
    }
}
