package com.raven.app.sites.comic

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.MirrorProbePlan
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SitePageParser
import com.raven.app.core.sitespi.SiteParsedResponse
import com.raven.app.core.sitespi.SiteRequestKind
import com.raven.app.core.sitespi.isChallengeResponse
import com.raven.app.core.sitespi.isRateLimitHtml
import kotlinx.coroutines.CancellationException

internal suspend fun <T> JmcomicSitePlugin.withMirror(
    preferredHost: String? = null,
    block: suspend (host: String) -> T,
): T {
    val routeKey = httpClient.currentRouteKey(mirrorProbeUrls)
    synchronized(routeLock) {
        if (lastObservedRouteKey != null && lastObservedRouteKey != routeKey) {
            mirrorRouter.invalidate()
        }
        lastObservedRouteKey = routeKey
    }
    val attempted = LinkedHashSet<String>()
    var lastError: Throwable? = null
    val orderedCandidates = ArrayDeque<String>(JmcomicSitePlugin.ALL_HOSTS.size)
    val candidates = mirrorRouter.candidateHosts()
    orderedCandidates += preferredHost?.takeIf { it in candidates } ?: mirrorRouter.activeHost(routeKey, ::probeMirrors)
    candidates.forEach { candidate ->
        if (candidate !in orderedCandidates) orderedCandidates += candidate
    }

    while (orderedCandidates.isNotEmpty()) {
        val host = orderedCandidates.removeFirst()
        if (!attempted.add(host)) continue
        try {
            val result = block(host)
            mirrorRouter.reportHostSuccess(host, routeKey)
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (e: SiteException.NotFound) {
            throw e
        } catch (e: SiteException) {
            if (isRetryableMirrorFailure(e)) {
                lastError = e
                mirrorRouter.reportHostFailure(host, routeKey, e)
            } else {
                throw e
            }
        } catch (e: Exception) {
            lastError = e
            mirrorRouter.reportHostFailure(host, routeKey, e)
        }
    }

    throw (lastError as? SiteException) ?: SiteException.Network(
        message = "当前系统网络未找到可用的禁漫天堂公开镜像",
        siteId = SiteId.JMCOMIC,
        cause = lastError,
    )
}

internal fun JmcomicSitePlugin.isRetryableMirrorFailure(error: SiteException): Boolean = when (error) {
    is SiteException.Network,
    is SiteException.TlsError,
    is SiteException.RateLimited,
    -> true
    is SiteException.Forbidden -> true
    else -> false
}

internal suspend fun JmcomicSitePlugin.probeMirror(host: String): Boolean {
    return try {
        val page = fetchPublicPage(
            canonicalUrl = "${descriptor.baseUrl}/albums?o=mr",
            host = host,
            kind = SiteRequestKind.PROBE,
        )
        validProbe(page)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        RavenLog.d("JmcomicRouting", "Mirror document unavailable")
        false
    }
}

private fun JmcomicSitePlugin.validProbe(page: JmPublicPage): Boolean =
    parseSiteUrl(page.location) != null && htmlParser.nativeFeed(page, FeedRequest(SiteId.JMCOMIC), "") != null

internal suspend fun JmcomicSitePlugin.probeMirrors(plan: MirrorProbePlan): List<Int>? {
    val requests = plan.hosts.map { publicRequest("https://$it/albums?o=mr", it, SiteRequestKind.PROBE) }
    val result = htmlParser.feedParser(search = false).probeMirrors(httpClient, plan, requests) ?: return null
    val host = plan.hosts[result.attempted.last()]
    // Reuse the received first hop. Redirects still pass through the site's
    // original destination and catalogue identity checks.
    val page = fetchPublicPage(
        canonicalUrl = "${descriptor.baseUrl}/albums?o=mr",
        host = host,
        kind = SiteRequestKind.PROBE,
        firstHop = result.page,
    )
    if (!validProbe(page)) throw SiteException.Network("禁漫天堂未返回可识别的漫画列表", siteId = SiteId.JMCOMIC)
    if (plan.routeKey != httpClient.currentRouteKey(mirrorProbeUrls)) throw SiteException.Cancelled(siteId = id)
    return result.attempted
}

private fun publicRequest(url: String, host: String, kind: SiteRequestKind) = SiteHttpRequest(
    url = url,
    siteId = SiteId.JMCOMIC,
    method = SiteHttpMethod.GET,
    kind = kind,
    headers = mapOf("Referer" to "https://$host/"),
    followRedirects = false,
    allowCookies = false,
    allowCache = false,
    allowRetry = false,
    timeoutMs = JmcomicSitePlugin.MIRROR_TIMEOUT_MS,
    maxResponseBytes = if (kind == SiteRequestKind.PROBE) JmcomicSitePlugin.MAX_DOCUMENT_BYTES.toLong() else null,
)

internal class JmPublicPage(val body: String, val location: String, val parsedFrame: ByteArray? = null)

internal suspend fun JmcomicSitePlugin.fetchPublicPage(
    canonicalUrl: String,
    host: String,
    kind: SiteRequestKind = SiteRequestKind.PAGE,
    parser: SitePageParser? = null,
    firstHop: SiteParsedResponse? = null,
): JmPublicPage {
    val initial = ComicUrl.requireParse(canonicalUrl, SiteId.JMCOMIC).withHost(host)
    var current = initial

    repeat(JmcomicSitePlugin.MAX_REDIRECTS) { hop ->
        val result = if (hop == 0 && firstHop != null) firstHop else try {
            val request = publicRequest(current.toString(), current.host, kind)
            // A manual redirect may change a search into an album response.
            if (parser != null && hop == 0) parser.fetch(httpClient, request)
            else SiteParsedResponse(httpClient.execute(request), null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SiteException) {
            throw e
        } catch (e: Exception) {
            throw SiteException.Network(
                message = "禁漫天堂页面请求失败：${e.message ?: "网络异常"}",
                siteId = SiteId.JMCOMIC,
                cause = e,
            )
        }

        val response = result.response
        val body by lazy(LazyThreadSafetyMode.NONE) { response.bodyText() }
        val markers = when {
            response.code in JmcomicSitePlugin.CHALLENGE_STATUS_CODES -> JM_CHALLENGE_MARKERS
            response.isSuccessful && response.body.size <= JmcomicSitePlugin.MAX_DOCUMENT_BYTES -> JM_ACTIVE_CHALLENGES
            else -> emptyList()
        }
        val isChallenge = if (firstHop != null) {
            response.header("x-gatekeeper-challenge") != null || response.isChallengeResponse(body)
        } else {
            response.header("cf-mitigated").equals("challenge", ignoreCase = true) ||
                markers.any { body.contains(it, ignoreCase = true) }
        }
        if (isChallenge) {
            throw SiteException.Forbidden(
                isChallenge = true,
                message = "禁漫天堂要求完成浏览器验证",
                siteId = SiteId.JMCOMIC,
            )
        }
        if (firstHop != null && isRateLimitHtml(body)) {
            throw SiteException.RateLimited(response.retryAfterSeconds, "禁漫天堂请求频率受限", SiteId.JMCOMIC)
        }

        if (response.code in JmcomicSitePlugin.REDIRECT_CODES) {
            val location = response.header("Location")
                ?: throw SiteException.Network("禁漫天堂跳转缺少目标地址", siteId = SiteId.JMCOMIC)
            val target = current.resolve(location)
            if (target != null && isSiteUrl(target) && target.encodedPath.trimEnd('/') == "/login") {
                throw SiteException.AuthRequired("原站要求登录后访问", SiteId.JMCOMIC)
            }
            if (initial.encodedPath == JmcomicSitePlugin.SEARCH_PATH && target != null &&
                isSiteUrl(target) && target.encodedPath == "/error/invalid_search"
            ) {
                throw SiteException.Unsupported("站点不接受此搜索词，请尝试更完整的关键词", SiteId.JMCOMIC)
            }
            current = target?.takeIf { isRedirectAllowed(initial, it) }
                ?: throw SiteException.Network("禁漫天堂页面发生非预期跳转", siteId = SiteId.JMCOMIC)
            return@repeat
        }

        if (!response.isSuccessful) {
            when (response.code) {
                404 -> throw SiteException.NotFound("禁漫天堂资源不存在（HTTP 404）", siteId = SiteId.JMCOMIC)
                429 -> throw SiteException.RateLimited(
                    retryAfterSeconds = response.retryAfterSeconds,
                    message = "禁漫天堂请求频率受限",
                    siteId = SiteId.JMCOMIC,
                )
                401, 403 -> throw SiteException.Forbidden(
                    message = "禁漫天堂拒绝访问（HTTP ${response.code}）",
                    siteId = SiteId.JMCOMIC,
                )
                else -> throw SiteException.Network(
                    message = "禁漫天堂请求失败：HTTP ${response.code}",
                    siteId = SiteId.JMCOMIC,
                )
            }
        }

        if (response.body.size > JmcomicSitePlugin.MAX_DOCUMENT_BYTES) {
            throw SiteException.Network("禁漫天堂页面过大", siteId = SiteId.JMCOMIC)
        }
        if (response.body.isEmpty() && result.parsedFrame == null) {
            throw SiteException.Network("禁漫天堂返回空响应", siteId = SiteId.JMCOMIC)
        }
        val finalLocation = response.finalUrl.takeIf { it.isNotBlank() } ?: current.toString()
        return JmPublicPage(body, finalLocation, result.parsedFrame)
    }

    throw SiteException.Network("禁漫天堂页面跳转次数过多", siteId = SiteId.JMCOMIC)
}

private val JM_ACTIVE_CHALLENGES = listOf("Just a moment", "cf-challenge", "Checking your browser")
private val JM_CHALLENGE_MARKERS = JM_ACTIVE_CHALLENGES + listOf("challenge-platform", "DDoS-Guard")
