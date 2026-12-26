package com.raven.app.sites.video

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HostRouter
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.retryWithLease
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.IOException

internal data class ValidatedVideoPage(val response: SiteHttpResponse, val text: String, val frame: ByteArray?) {
    fun asText() = response to text
}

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
        parser: SitePageParser? = null,
    ): ValidatedVideoPage = fetch(
        http, siteId, SiteHttpRequest(
            url = url, siteId = siteId, kind = SiteRequestKind.PAGE, headers = headers,
            allowCookies = allowCookies, allowCache = allowCache, authEpoch = authEpoch,
        ), rateLimitBackoffMs, recognizesPage, parser,
    )

    internal fun nativeOrigins(hosts: List<String>): List<String>? =
        RustParsers.request(425, { strings(hosts) }) { indices(hosts.size).map(hosts::get) }

    suspend fun fetchHtmlWithMirror(
        http: HttpClientAdapter,
        router: HostRouter,
        siteId: SiteId,
        url: String,
        headers: Map<String, String> = emptyMap(),
        allowCache: Boolean = true,
        rateLimitBackoffMs: Long = 1_000L,
        recognizesPage: ((String) -> Boolean)? = null,
        parser: SitePageParser? = null,
    ): ValidatedVideoPage {
        val candidates = router.candidateHosts()
        val routeKey = http.currentRouteKey(candidates.map { "https://$it" })
        val preferredHost = router.activeHost(routeKey)
        val hosts = listOf(preferredHost) + candidates
        val orderedHosts = nativeOrigins(hosts) ?: hosts.filter(String::isNotBlank).distinct()
        if (orderedHosts.isEmpty()) {
            return fetchHtml(http, siteId, url, headers, allowCache, rateLimitBackoffMs, recognizesPage, parser = parser)
        }

        return router.retryWithLease(
            routeKey = routeKey,
            hosts = orderedHosts,
            shouldReportFailure = { error ->
                error is SiteException.Forbidden || error is SiteException.Network || error is SiteException.TlsError
            },
            shouldContinue = { error ->
                error is SiteException.Forbidden || error is SiteException.Network || error is SiteException.TlsError
            },
            preferFirstError = true,
            fallbackError = { SiteException.Network("所有镜像节点均不可用", siteId = siteId) },
        ) { host ->
            val targetUrl = router.rewriteUrl(url, host)
            fetchHtml(http, siteId, targetUrl, headers, allowCache, rateLimitBackoffMs, recognizesPage, parser = parser)
        }
    }

    suspend fun fetchApiText(
        http: HttpClientAdapter,
        siteId: SiteId,
        url: String,
        headers: Map<String, String> = emptyMap(),
        allowCache: Boolean = true,
        authEpoch: Long? = null,
        rateLimitBackoffMs: Long = 1_000L,
    ): Pair<SiteHttpResponse, String> = fetch(
        http, siteId, SiteHttpRequest(
            url = url, siteId = siteId, kind = SiteRequestKind.API, headers = headers,
            allowCache = allowCache, authEpoch = authEpoch,
        ), rateLimitBackoffMs, null,
    ).asText()

    // A negative decision preserves the upstream error. Zero retries immediately.
    internal fun nativeRetry(attempt: Int, retryAfter: Long?, backoff: Long): Long? =
        RustParsers.request(424, {
            int(attempt)
            long(retryAfter ?: -1L)
            long(backoff)
        }) { long().also { require(it >= -1L && (attempt == 1 || it == -1L)) } }

    internal suspend fun fetch(
        http: HttpClientAdapter,
        siteId: SiteId,
        request: SiteHttpRequest,
        backoff: Long,
        recognizesPage: ((String) -> Boolean)?,
        parser: SitePageParser? = null,
    ): ValidatedVideoPage {
        val api = request.kind == SiteRequestKind.API
        for (attempt in 1..2) {
            val result = try {
                parser?.fetch(http, request) ?: com.raven.app.core.sitespi.SiteParsedResponse(http.execute(request), null)
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: SiteException) {
                throw se
            } catch (io: IOException) {
                val message = if (api) "API 请求失败" else "网络请求失败"
                throw SiteException.Network("$message：${io.message.orEmpty()}", siteId = siteId, cause = io)
            }
            val response = result.response
            if (api && request.authEpoch != null) {
                if (!request.allowCache && (response.finalUrl != request.url || response.fromCache)) {
                    throw SiteException.ParseError("无法验证账号响应来源", siteId)
                }
                if (response.header("cf-mitigated").equals("challenge", true)) {
                    throw SiteException.Forbidden(true, siteId = siteId)
                }
            }
            if (response.code == 429) {
                val after = response.retryAfterSeconds
                val wait = nativeRetry(attempt, after, backoff) ?: when {
                    attempt > 1 -> -1L
                    after == null -> backoff.coerceAtLeast(0L)
                    else -> after.coerceIn(0L, 120L) * 1_000L
                }
                if (wait >= 0L) {
                    if (wait > 0L) delay(wait)
                    continue
                }
            }
            val text = VideoSiteResponse.ensureSuccess(
                response, siteId, checkChallenge = !api, recognizesPage = recognizesPage,
            )
            return ValidatedVideoPage(response, text, result.parsedFrame)
        }
        throw SiteException.RateLimited(
            message = if (api) "API 请求触发限流，建议切换代理路线/节点或稍后重试" else "站点请求触发限流，建议切换代理路线/节点或稍后重试",
            siteId = siteId,
        )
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
