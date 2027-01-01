package com.raven.app.feature.settings.auth

import android.app.Activity
import android.webkit.WebView
import androidx.lifecycle.lifecycleScope
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.sitespi.ChallengeSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal fun SiteAuthSession.collectChallengeClearance(currentUrl: String): String? {
    val activeChallenge = challengePolicy ?: return null
    if (!activeChallenge.isAllowedMainFrameUrl(currentUrl)) return null
    val manager = cookieManager ?: return null
    return activeChallenge.extractClearanceCookie(listOf(manager.getCookie(currentUrl)))
}

internal fun completeChallengeTransaction(
    flushCookies: () -> Unit,
    releaseVisibleBrowser: () -> Unit,
    saveSession: () -> Unit,
    finishSuccess: () -> Unit,
) {
    try {
        flushCookies()
    } catch (error: RuntimeException) {
        RavenLog.w("SiteAuth", "Unable to flush WebView cookies (${error.javaClass.simpleName})")
    }
    releaseVisibleBrowser()
    saveSession()
    finishSuccess()
}

internal fun SiteAuthSession.completeChallenge() {
    val web = browser?.takeIf(::isCurrent) ?: return
    if (challengeLoadFailed) return
    val pageUrl = web.url ?: return
    val page = authHttpsUrl(pageUrl) ?: return
    val store = sessionStore
    val manager = cookieManager
    val clearance = collectChallengeClearance(pageUrl)
    val userAgent = runCatching { web.settings.userAgentString }.getOrNull().orEmpty().trim()
    if (clearance.isNullOrBlank() || userAgent.isBlank()) {
        updateStatus("尚未检测到 cf_clearance 验证凭证，请先在下方页面完成人工安全验证。", isError = true)
        return
    }
    if (store == null) {
        updateStatus("加密会话存储不可用，请重启应用后重试。", isError = true)
        return
    }
    val hints = challengeClientHints
    val session = ChallengeSession(
        clearanceCookie = clearance,
        userAgent = userAgent,
        updatedAt = System.currentTimeMillis(),
        issuingOrigin = page.newBuilder().encodedPath("/").query(null).fragment(null).build().toString(),
        secChUa = hints?.secChUa,
        secChUaMobile = hints?.secChUaMobile,
        secChUaPlatform = hints?.secChUaPlatform,
    )
    completeChallengeTransaction(
        flushCookies = { manager?.flush() },
        releaseVisibleBrowser = { releaseBrowser(web) },
        saveSession = {
            store.saveChallengeSession(siteId = plugin.id, session = session)
            reportVerifiedChallengeHost(page.host)
        },
        finishSuccess = {
            activity.setResult(Activity.RESULT_OK)
            activity.finish()
        },
    )
}

internal fun SiteAuthSession.importManualChallenge(rawCookie: String, rawUserAgent: String): String? {
    if (verificationMode != VerificationMode.CHALLENGE) return "当前模式不支持导入安全验证凭证。"
    val activeChallenge = challengePolicy ?: return "当前站点不支持安全验证凭证导入。"
    val clearance = try {
        activeChallenge.extractManualClearance(rawCookie, fromFile = false)
    } catch (error: IllegalArgumentException) {
        return error.message ?: "Cookie 内容格式无效，请重新粘贴或导出。"
    }
    if (clearance.isNullOrBlank()) {
        return "未检测到有效的 cf_clearance 凭证，请粘贴 cf_clearance 或选择本站导出的 cookies.txt / JSON 文件。"
    }
    val fallbackUa = runCatching { browser?.settings?.userAgentString }.getOrNull().orEmpty().trim()
        .ifEmpty { SiteNetworkProfile.DEFAULT_MOBILE_UA }
    val userAgent = SiteChallengePolicy.sanitizeManualUserAgent(rawUserAgent, fallbackUa)
        ?: return "User-Agent 格式无效，请检查后重试。"
    val store = sessionStore ?: return "加密会话存储不可用，请重启应用后重试。"
    val origin = authHttpsUrl(activeChallenge.startUrl)
        ?.newBuilder()?.encodedPath("/")?.query(null)?.fragment(null)?.build()?.toString()
        ?: "${plugin.descriptor.baseUrl.trimEnd('/')}/"
    val hints = if (rawUserAgent.isBlank() && browser != null) challengeClientHints else null
    val session = ChallengeSession(
        clearanceCookie = clearance,
        userAgent = userAgent,
        updatedAt = System.currentTimeMillis(),
        issuingOrigin = origin,
        secChUa = hints?.secChUa,
        secChUaMobile = hints?.secChUaMobile,
        secChUaPlatform = hints?.secChUaPlatform,
    )
    val currentWeb = browser
    val manager = cookieManager
    completeChallengeTransaction(
        flushCookies = {
            syncClearanceToChallengeProfile(origin, clearance)
            manager?.flush()
        },
        releaseVisibleBrowser = {
            if (currentWeb != null) releaseBrowser(currentWeb)
            else ChallengeWebSessionGate.visibleActive = false
        },
        saveSession = {
            store.saveChallengeSession(siteId = plugin.id, session = session)
            reportVerifiedChallengeHost(authHttpsUrl(origin)?.host)
        },
        finishSuccess = {
            manualImportOpen = false
            activity.setResult(Activity.RESULT_OK)
            activity.finish()
        },
    )
    return null
}

/** Best-effort `Sec-CH-UA*` capture; silently skipped when the WebView exposes no UA client hints. */
internal fun SiteAuthSession.captureChallengeClientHints(web: WebView) {
    web.evaluateJavascript(CLIENT_HINTS_JS) { raw ->
        if (!isCurrent(web)) return@evaluateJavascript
        challengeClientHints = parseClientHints(raw)
    }
}

internal fun SiteAuthSession.scheduleChallengeAutoSave(web: WebView, url: String) {
    if (challengeAutoSavePending) return
    challengeAutoSavePending = true
    web.postDelayed({
        if (!isCurrent(web) || challengeLoadFailed) {
            challengeAutoSavePending = false
            return@postDelayed
        }
        web.evaluateJavascript(CHALLENGE_STATE_JS) { raw ->
            if (!isCurrent(web)) return@evaluateJavascript
            val clean = parseChallengeClean(raw)
            val clearance = collectChallengeClearance(web.url ?: url)
            if (clean && clearance != null) {
                completeChallenge()
            } else {
                challengeAutoSavePending = false
            }
        }
    }, AUTO_SAVE_DELAY_MS)
}

private fun parseClientHints(raw: String?): ChallengeClientHints? {
    val obj = runCatching { raw?.takeIf { it.isNotBlank() && it != "null" }?.let(::JSONObject) }.getOrNull() ?: return null
    val brands = obj.optJSONArray("b")
    val secChUa = buildString {
        if (brands != null) {
            for (i in 0 until brands.length()) {
                val brand = brands.optJSONObject(i) ?: continue
                val name = brand.optString("brand").trim()
                val version = brand.optString("version").trim()
                if (name.isEmpty() || version.isEmpty()) continue
                if (isNotEmpty()) append(", ")
                append('"').append(name).append("\";v=\"").append(version).append('"')
            }
        }
    }.takeIf { it.isNotBlank() }
    return ChallengeClientHints(
        secChUa = secChUa,
        secChUaMobile = if (obj.optBoolean("m")) "?1" else "?0",
        secChUaPlatform = obj.optString("p").trim().takeIf { it.isNotEmpty() }?.let { "\"$it\"" },
    )
}

internal fun SiteAuthSession.inspectChallengeBlockedPage(web: WebView, expectedUrl: String) {
    web.evaluateJavascript(CHALLENGE_STATE_JS) { raw ->
        if (!isCurrent(web) || challengeLoadFailed || web.url != expectedUrl) return@evaluateJavascript
        val state = parseChallengeState(raw) ?: return@evaluateJavascript
        if (ChallengeAutoSaveProbe.isHardBlocked(
                title = state.title,
                bodySnippet = state.bodySnippet,
                hasChallengeForm = state.hasChallengeForm,
                hasTurnstile = state.hasTurnstile,
            )
        ) {
            val message = if (plugin.descriptor.allHosts.size > 1) {
                HARD_BLOCKED_MULTI_HOST_MESSAGE
            } else {
                HARD_BLOCKED_SINGLE_HOST_MESSAGE
            }
            updateStatus(message, isError = true)
        }
    }
}

private data class ChallengePageState(
    val title: String,
    val hasChallengeForm: Boolean,
    val hasTurnstile: Boolean,
    val bodySnippet: String,
)

private fun parseChallengeState(raw: String?): ChallengePageState? {
    val obj = runCatching { raw?.takeIf { it.isNotBlank() && it != "null" }?.let(::JSONObject) }.getOrNull() ?: return null
    return ChallengePageState(
        title = obj.optString("t"),
        hasChallengeForm = obj.optBoolean("c"),
        hasTurnstile = obj.optBoolean("u"),
        bodySnippet = obj.optString("b"),
    )
}

private fun parseChallengeClean(raw: String?): Boolean {
    val state = parseChallengeState(raw) ?: return false
    return ChallengeAutoSaveProbe.isClean(
        title = state.title,
        hasChallengeForm = state.hasChallengeForm,
        hasTurnstile = state.hasTurnstile,
    )
}

private const val AUTO_SAVE_DELAY_MS = 400L
private const val HARD_BLOCKED_MULTI_HOST_MESSAGE =
    "当前网络路线或地区 IP（部分站点可能屏蔽日本等地区节点）已被安全策略直接拦截（无验证框），请切换非受限地区代理节点、尝试上方镜像线路后重试，或用浏览器打开后点击「手动导入凭证」。"
private const val HARD_BLOCKED_SINGLE_HOST_MESSAGE =
    "当前网络路线或地区 IP（部分站点可能屏蔽日本等地区节点）已被安全策略直接拦截（无验证框），请切换非受限地区代理节点后点「重新加载」，或用浏览器打开后点击「手动导入凭证」。"
private const val CLIENT_HINTS_JS =
    "(() => { try { const d = navigator.userAgentData; " +
        "return d ? {b: d.brands || [], m: !!d.mobile, p: d.platform || ''} : null; } catch (e) { return null; } })()"
private const val CHALLENGE_STATE_JS =
    "(() => { try { return {t: document.title || '', " +
        "c: !!document.querySelector('#challenge-form,#cf-challenge-running,#challenge-stage,#challenge-error-text'), " +
        "u: !!document.querySelector('#turnstile-wrapper,.cf-turnstile,[name=\"cf-turnstile-response\"],iframe[src*=\"challenges.cloudflare.com\"]'), " +
        "b: (document.body && document.body.innerText ? document.body.innerText.slice(0, 2048) : '')}; } catch (e) { return null; } })()"

internal fun SiteAuthSession.collectLoginCookies(): Map<String, String> {
    val activeAuth = authMode ?: return emptyMap()
    val activePolicy = policy ?: return emptyMap()
    return activePolicy.extractAllowedCookies(
        listOf(
            cookieManager?.getCookie(activeAuth.targetUrl),
            cookieManager?.getCookie(activeAuth.loginUrl),
        ),
    )
}

internal fun SiteAuthSession.completeLogin() {
    val web = browser?.takeIf(::isCurrent) ?: return
    when (phase) {
        SiteAuthPhase.FORUM -> copyIdentityToTarget(web, collectLoginCookies())
        SiteAuthPhase.TARGET_FAILED -> retryTarget(web)
        SiteAuthPhase.TARGET_READY -> verifyTarget(web)
        else -> Unit
    }
}

internal fun SiteAuthSession.copyIdentityToTarget(web: WebView, values: Map<String, String>) {
    val manager = cookieManager ?: return
    val activeAuth = authMode ?: return
    val activePolicy = policy ?: return
    if (!activePolicy.hasRequiredIdentity(values)) {
        updatePhase(SiteAuthPhase.FORUM)
        forumErrorShown = true
        updateStatus("尚未取得完整登录会话，请先在官方页面完成登录。", isError = true)
        return
    }
    updatePhase(SiteAuthPhase.COPYING_IDENTITY)
    updateStatus("正在同步会话并检查 ${plugin.descriptor.displayName} 访问权限…", isError = false)
    val requiredIdentity = values.filterKeys { it in activePolicy.identityCookieNames }
    if (requiredIdentity.isEmpty()) {
        openTargetSite(web)
        return
    }
    var pending = requiredIdentity.size
    var writeFailed = false
    requiredIdentity.forEach { (name, value) ->
        manager.setCookie(activeAuth.targetUrl, "$name=$value; Path=/; Secure; HttpOnly") { written ->
            if (!isCurrent(web) || phase != SiteAuthPhase.COPYING_IDENTITY) return@setCookie
            writeFailed = writeFailed || !written
            if (--pending == 0) {
                if (writeFailed) {
                    updatePhase(SiteAuthPhase.FORUM)
                    forumErrorShown = true
                    updateStatus("无法写入临时登录会话，请重试或改用手动导入 Cookie。", isError = true)
                } else {
                    openTargetSite(web)
                }
            }
        }
    }
}

internal fun SiteAuthSession.verifyTarget(web: WebView) {
    val activeAuth = authMode ?: return
    val activePolicy = policy ?: return
    val currentTargetUrl = web.url?.takeIf { activePolicy.isTargetUrl(it) }
    val values = activePolicy.extractAllowedCookies(
        listOf(
            cookieManager?.getCookie(activeAuth.targetUrl),
            currentTargetUrl?.let { cookieManager?.getCookie(it) },
        ),
    )
    if (!activePolicy.hasRequiredIdentity(values)) {
        updateStatus("尚未取得 ${plugin.descriptor.displayName} 必需会话 Cookie，请重新登录。", isError = true)
        return
    }

    updatePhase(SiteAuthPhase.VERIFYING)
    updateStatus("正在通过加密网络通道验证 ${plugin.descriptor.displayName} 权限…", isError = false)
    val pageUrlForChallenge = currentTargetUrl ?: activeAuth.targetUrl
    persistLoginChallengeSession(web, values, pageUrlForChallenge)
    verificationJob = activity.lifecycleScope.launch {
        try {
            try {
                withContext(dispatchers.io) {
                    plugin.authProvider.importCookies(values)
                }
            } catch (challenge: SiteException.Forbidden) {
                if (!challenge.isChallenge) throw challenge
                val verifiedPage = readVerifiedTargetPage(web, activePolicy) ?: throw challenge
                withContext(dispatchers.io) {
                    plugin.authProvider.importCookiesFromVerifiedPage(values, verifiedPage.first, verifiedPage.second)
                }
            }
            if (isCurrent(web)) {
                verificationJob = null
                releaseBrowser(web)
                activity.setResult(Activity.RESULT_OK)
                activity.finish()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            if (!isCurrent(web)) return@launch
            updatePhase(SiteAuthPhase.TARGET_READY)
            updateStatus(
                when (error) {
                    is SiteException.AuthRequired -> {
                        "官方登录已完成，但会话无效或此账号暂无 ${plugin.descriptor.displayName} 访问权限。可重新登录或手动导入有效 Cookie。"
                    }
                    else -> error.message ?: "会话验证失败，请重试。"
                },
                isError = true,
            )
        }
    }
}
