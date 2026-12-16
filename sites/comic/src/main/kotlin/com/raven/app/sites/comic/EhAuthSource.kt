package com.raven.app.sites.comic

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteRequestKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Session/authentication helpers for [EhSharedEngine] (WebView cookies and cookie import).
 */

internal fun EhSharedEngine.ehDefaultCookies(host: String): Map<String, String> =
    if (descriptor.matchesHost(host)) mapOf("nw" to "1") else emptyMap()

internal suspend fun EhSharedEngine.ehCurrentAuthState(): AuthState {
    val cookies = sessionStore.getCookies(accountSiteId)
    val authenticated = EhSharedEngine.hasValidIdentity(cookies)
    val username = if (authenticated) {
        cookies["ipb_member_id"]?.let { "UID $it" }
    } else {
        null
    }
    return AuthState(
        isAuthenticated = authenticated,
        username = username,
        sessionExpired = sessionStore.sessionExpired(accountSiteId),
        epoch = sessionStore.authEpoch(accountSiteId),
    )
}

internal suspend fun EhSharedEngine.ehLogout() {
    sessionStore.clearSite(accountSiteId)
    previewPageCache.clear()
}

internal suspend fun EhSharedEngine.ehImportCookies(cookies: Map<String, String>): AuthState {
    val expectedEpoch = sessionStore.authEpoch(accountSiteId)
    val candidate = sanitizeAndValidateCookies(cookies).toMutableMap()
    val verifyUrl = resolveFeedUrl(FeedRequest(siteId = siteId, section = "latest"))
    val cookieHeader = buildString {
        candidate.forEach { (k, v) ->
            if (isNotEmpty()) append("; ")
            append(k).append('=').append(v)
        }
        if (isNotEmpty()) append("; ")
        append("nw=1")
    }

    val response = try {
        httpClient.execute(
            SiteHttpRequest(
                url = verifyUrl,
                siteId = siteId,
                method = SiteHttpMethod.GET,
                kind = SiteRequestKind.PAGE,
                headers = mapOf("Cookie" to cookieHeader),
                allowCookies = false,
                authEpoch = expectedEpoch,
                allowCache = false,
                allowRetry = false,
            ),
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: SiteException) {
        if (requiresAuthGate && e is SiteException.Forbidden && !e.isChallenge) {
            throw SiteException.AuthRequired(EX_ACCESS_DENIED, siteId, e)
        }
        throw e
    } catch (e: Exception) {
        throw SiteException.Network("${descriptor.displayName} 网络暂不可用，请稍后重试", siteId, e)
    }
    requireEhSuccessfulResponse(response, descriptor, requiresAuthGate)

    // Parse and validate that the session can actually access a gallery listing
    // (prevents persisting invalid/Sad-Panda sessions on ExHentai).
    parseFeed(
        body = response.bodyText(),
        baseUrl = verifyUrl,
        page = 1,
        clientLanguage = ComicLanguage.ALL,
        heading = "最新画廊",
    )

    // Merge any refreshed allowed cookies (e.g., igneous / sk) returned by Set-Cookie
    for (rawSetCookie in response.headers("Set-Cookie")) {
        val pair = rawSetCookie.substringBefore(';').split('=', limit = 2)
        if (pair.size != 2) continue
        val name = pair[0].trim()
        val value = pair[1].trim()
        if (name in EhSharedEngine.ALLOWED_SESSION_COOKIES && EhSharedEngine.isValidCookieValue(value)) {
            if (name == "igneous" && (value.equals("mystery", ignoreCase = true) || value.equals("expired", ignoreCase = true))) {
                continue
            }
            candidate[name] = value
        }
    }

    currentCoroutineContext().ensureActive()
    val saved = sessionStore.storeSessionSnapshotIfEpoch(
        siteId = accountSiteId,
        expectedEpoch = expectedEpoch,
        cookies = candidate,
        secrets = emptyMap(),
        bumpEpoch = true,
    )
    if (!saved) throw SiteException.Cancelled("共享账号会话已切换", siteId = siteId)
    previewPageCache.clear()
    return ehCurrentAuthState()
}

internal suspend fun EhSharedEngine.ehImportCookieHeader(rawHeader: String): AuthState =
    ehImportCookies(EhSharedEngine.parseCookieHeader(rawHeader))

internal fun EhSharedEngine.sanitizeAndValidateCookies(rawCookies: Map<String, String>): Map<String, String> {
    val filtered = LinkedHashMap<String, String>()
    for ((rawName, rawValue) in rawCookies) {
        val name = rawName.trim()
        val value = rawValue.trim()
        if (name in EhSharedEngine.ALLOWED_SESSION_COOKIES && value.isNotEmpty()) {
            filtered[name] = value
        }
    }
    if (!EhSharedEngine.hasValidIdentity(filtered)) {
        throw SiteException.AuthRequired(
            message = "请填写有效的 ipb_member_id 和 ipb_pass_hash，ExHentai 可同时填写 igneous",
            siteId = siteId,
        )
    }
    if (!filtered.values.all { EhSharedEngine.isValidCookieValue(it) }) {
        throw SiteException.AuthRequired(
            message = "Cookie 字段格式无效，请重新复制",
            siteId = siteId,
        )
    }
    return filtered
}
