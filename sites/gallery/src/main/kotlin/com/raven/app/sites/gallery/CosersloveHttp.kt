package com.raven.app.sites.gallery

import com.raven.app.core.common.log.LogRedactor
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.RequestSessionScope
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * CosersLove HTML fetch. `allowCookies = false` keeps OkHttp's account `CookieJar` from
 * overwriting the isolated `cf_clearance` header attached by the challenge guard.
 */
internal class CosersloveHttp(
    private val httpClient: HttpClientAdapter,
    private val siteId: SiteId,
) {
    suspend fun fetchDocument(url: String): Pair<Document, Boolean> {
        val response = httpClient.execute(
            SiteHttpRequest(
                url = url,
                siteId = siteId,
                kind = SiteRequestKind.PAGE,
                followRedirects = true,
                allowCookies = false,
                allowCache = false,
                allowRetry = false,
                sessionScope = RequestSessionScope.SITE,
            ),
        )
        val body = response.bodyText()
        val safeUrl = LogRedactor.redactUrl(url)
        val challenged = GalleryUrlUtils.isChallengeHtml(body, response.header("cf-mitigated"))
        if (challenged || response.code == 403) {
            RavenLog.w(LOG_TAG, "HTTP ${response.code} challenge=$challenged url=$safeUrl")
            throw SiteException.Forbidden(
                isChallenge = challenged,
                message = if (challenged) {
                    "Cosers爱 触发 Cloudflare 安全验证，请点击「打开安全验证」手动完成"
                } else {
                    "访问被拒绝 (HTTP 403)"
                },
                siteId = siteId,
            )
        }
        when (response.code) {
            401 -> {
                RavenLog.w(LOG_TAG, "HTTP 401 url=$safeUrl")
                throw SiteException.AuthRequired("需要登录验证 (HTTP 401)", siteId)
            }
            404 -> {
                RavenLog.w(LOG_TAG, "HTTP 404 url=$safeUrl")
                throw SiteException.NotFound("目标内容不存在 (HTTP 404)", siteId)
            }
            429 -> {
                RavenLog.w(LOG_TAG, "HTTP 429 url=$safeUrl")
                throw SiteException.RateLimited(
                    response.retryAfterSeconds,
                    "请求过于频繁，请稍后重试 (HTTP 429)",
                    siteId,
                )
            }
        }
        if (!response.isSuccessful) {
            RavenLog.w(LOG_TAG, "HTTP ${response.code} url=$safeUrl")
            throw SiteException.Network("Cosers爱 请求失败 (HTTP ${response.code})", siteId)
        }
        val baseUri = response.finalUrl.takeIf { it.isNotBlank() } ?: url
        return Jsoup.parse(body, baseUri) to response.fromCache
    }

    private companion object {
        const val LOG_TAG = "CosersLove"
    }
}
