package com.raven.app.core.sitespi

import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

suspend fun SiteSessionStore.completeLogin(site: SiteId, epoch: Long, result: SiteLoginResult): AuthState {
    currentCoroutineContext().ensureActive()
    if (!commitSiteLogin(site, epoch, result)) throw SiteException.Cancelled("登录期间账号已切换", site)
    return AuthState(isAuthenticated = true, username = result.username, epoch = epoch + 1)
}

/** Pin the account before reading credentials, including for later pages and verification requests. */
suspend fun <T> SiteSessionStore.readAccount(site: SiteId, read: suspend (Long) -> T): T {
    val epoch = authEpoch(site)
    if (!hasSession(site)) throw SiteException.AuthRequired("请先登录原站账号", site)
    val result = try {
        read(epoch)
    } catch (failure: SiteException) {
        if (authEpoch(site) != epoch && !sessionExpired(site)) throw SiteException.Cancelled(siteId = site)
        throw failure
    }
    currentCoroutineContext().ensureActive()
    if (authEpoch(site) != epoch) throw SiteException.Cancelled(siteId = site)
    return result
}

/** Only use for an explicit rejection of the current session, never an access gate or a network error. */
fun SiteSessionStore.rejectSession(site: SiteId, epoch: Long): Nothing {
    if (!clearIfCurrent(site, epoch, expired = true) && authEpoch(site) != epoch) throw SiteException.Cancelled(siteId = site)
    throw SiteException.AuthRequired("登录状态已失效，请重新登录", site)
}

/** Personal routes never fall back to a public catalog, search or another mirror. */
fun FeedSource.withAccountLists(
    descriptor: SiteDescriptor,
    load: suspend (SiteSectionSpec, FeedRequest) -> FeedPage,
): FeedSource = object : FeedSource by this {
    private val lists = descriptor.sections.filter { it.requiresAuth && it.accountList != null }.associateBy { it.id }

    override suspend fun loadFeed(request: FeedRequest): FeedPage {
        val section = lists[request.section] ?: return this@withAccountLists.loadFeed(request)
        if (request.siteId != descriptor.id || request.page < 1) {
            throw SiteException.ParseError("账号列表请求无效", descriptor.id)
        }
        return load(section, request)
    }

    override fun supportedSorts(request: FeedRequest): List<FeedSort> =
        lists[request.section]?.let { listOf(it.defaultSort) } ?: this@withAccountLists.supportedSorts(request)
}

suspend fun SiteSessionStore.accountJson(
    http: HttpClientAdapter,
    site: SiteId,
    epoch: Long,
    urls: List<String>,
    headers: Map<String, String>,
): JsonObject {
    // Only transport failures may retry on another built-in API origin.
    val filter = currentCoroutineContext()[AccountQueryFilter]?.takeIf { it.site == site }
    val targets = filter?.let { urls.map(it::applyTo) } ?: urls
    val response = targets.firstNotNullOfOrNull { url ->
        if (authEpoch(site) != epoch) throw SiteException.Cancelled(siteId = site)
        val result = try {
            http.execute(SiteHttpRequest(
                url = url, siteId = site, kind = SiteRequestKind.API, headers = headers, timeoutMs = 10_000,
                authEpoch = epoch, allowCache = false, allowCookies = false, followRedirects = false, allowRetry = false,
            ))
        } catch (error: SiteException.Network) {
            if (url == targets.last()) throw error
            return@firstNotNullOfOrNull null
        }
        if (authEpoch(site) != epoch) throw SiteException.Cancelled(siteId = site)
        if (result.finalUrl != url || result.fromCache) throw SiteException.ParseError("账号列表响应来源异常", site)
        result
    } ?: throw SiteException.Network("没有可用的原站接口", site)
    if (response.header("cf-mitigated").equals("challenge", true)) throw SiteException.Forbidden(true, siteId = site)
    if (response.code == 401) rejectSession(site, epoch)
    if (response.code == 429) throw SiteException.RateLimited(response.retryAfterSeconds, siteId = site)
    if (response.code == 403) throw SiteException.Forbidden(false, siteId = site)
    if (!response.isSuccessful) throw SiteException.Network("无法读取原站账号列表", site)
    return try {
        Json.parseToJsonElement(response.bodyText()) as? JsonObject
    } catch (error: IllegalArgumentException) {
        throw SiteException.ParseError("原站账号列表格式异常", site)
    } ?: throw SiteException.ParseError("原站未返回账号列表", site)
}
