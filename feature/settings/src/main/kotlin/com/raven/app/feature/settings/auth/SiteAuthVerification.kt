package com.raven.app.feature.settings.auth

import android.app.Activity
import android.webkit.WebView
import androidx.lifecycle.lifecycleScope
import com.raven.app.core.model.SiteException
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

internal fun SiteAuthSession.completeChallenge() {
    val web = browser?.takeIf(::isCurrent) ?: return
    if (challengeLoadFailed) return
    val pageUrl = web.url ?: return
    val page = authHttpsUrl(pageUrl) ?: return
    val store = sessionStore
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
    store.saveChallengeSession(
        siteId = plugin.id,
        session = ChallengeSession(
            clearanceCookie = clearance,
            userAgent = userAgent,
            updatedAt = System.currentTimeMillis(),
            issuingOrigin = page.newBuilder().encodedPath("/").query(null).fragment(null).build().toString(),
            secChUa = hints?.secChUa,
            secChUaMobile = hints?.secChUaMobile,
            secChUaPlatform = hints?.secChUaPlatform,
        ),
    )
    activity.setResult(Activity.RESULT_OK)
    activity.finish()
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

private fun parseChallengeClean(raw: String?): Boolean {
    val obj = runCatching { raw?.takeIf { it.isNotBlank() && it != "null" }?.let(::JSONObject) }.getOrNull() ?: return false
    return ChallengeAutoSaveProbe.isClean(
        title = obj.optString("t"),
        hasChallengeForm = obj.optBoolean("c"),
        hasTurnstile = obj.optBoolean("u"),
    )
}

private const val AUTO_SAVE_DELAY_MS = 400L
private const val CLIENT_HINTS_JS =
    "(() => { try { const d = navigator.userAgentData; " +
        "return d ? {b: d.brands || [], m: !!d.mobile, p: d.platform || ''} : null; } catch (e) { return null; } })()"
private const val CHALLENGE_STATE_JS =
    "(() => { try { return {t: document.title || '', " +
        "c: !!document.querySelector('#challenge-form,#cf-challenge-running,#challenge-stage,#challenge-error-text'), " +
        "u: !!document.querySelector('#turnstile-wrapper,.cf-turnstile,[name=\"cf-turnstile-response\"],iframe[src*=\"challenges.cloudflare.com\"]')}; } catch (e) { return null; } })()"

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
