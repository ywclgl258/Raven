package com.raven.app.desktop

import com.raven.app.shared.bridge.port.AuthBrowserNavigation
import com.raven.app.shared.bridge.port.AuthBrowserPhase
import com.raven.app.shared.bridge.port.AuthBrowserRequest
import java.net.URI
import java.util.Locale

private const val CHALLENGE_HOST = "challenges.cloudflare.com"
private val PASS_HASH_REGEX = Regex("^[A-Za-z0-9_-]{16,128}$")

internal fun normalizeAuthHosts(hosts: Set<String>): Set<String> =
    hosts.mapNotNullTo(linkedSetOf()) { raw ->
        raw.trim().lowercase(Locale.ROOT).trimEnd('.').takeIf { it.isNotEmpty() }
    }

internal fun parseAuthHttpsUri(url: String): URI? {
    val parsed = runCatching { URI(url.trim()) }.getOrNull() ?: return null
    val scheme = parsed.scheme?.lowercase(Locale.ROOT) ?: return null
    val host = parsed.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return null
    if (scheme != "https" || host.isEmpty()) return null
    return parsed
}

internal fun sessionAlternatives(required: Set<String>, optional: Set<String>): Set<String> =
    if (required.singleOrNull()?.endsWith("_session") == true) {
        optional.intersect(setOf("PHPSESSID", "laravel_session"))
    } else {
        emptySet()
    }

/**
 * Pure-Kotlin, zero-site-branching security policy mirroring v1 `SiteAuthFsm.kt`
 * for the Windows WebView2 isolated 7-state authentication flow.
 */
class WindowsSiteAuthPolicy(
    val request: AuthBrowserRequest,
) {
    val normalizedAllowedHosts: Set<String> = normalizeAuthHosts(request.allowedHosts)
    val allowedCookieNames: Set<String> = request.requiredCookies + request.optionalCookies

    private val documentHosts: Set<String> = normalizedAllowedHosts - CHALLENGE_HOST
    private val loginUri = parseAuthHttpsUri(request.loginUrl)
    private val loginHost = loginUri?.host?.lowercase(Locale.ROOT)
    private val loginPath = loginUri?.rawPath?.trimEnd('/').orEmpty()
    private val targetHost = parseAuthHttpsUri(request.targetUrl)?.host?.lowercase(Locale.ROOT)
    private val sameHostLogin = loginHost != null && targetHost != null &&
        loginHost.removePrefix("www.") == targetHost.removePrefix("www.")
    private val targetHosts: Set<String> = documentHosts.filterTo(linkedSetOf()) { host ->
        targetHost != null && host.removePrefix("www.") == targetHost.removePrefix("www.")
    }

    fun isAllowedUrl(url: String): Boolean =
        parseAuthHttpsUri(url)?.host?.lowercase(Locale.ROOT) in documentHosts

    fun isTargetUrl(url: String): Boolean =
        parseAuthHttpsUri(url)?.host?.lowercase(Locale.ROOT) in targetHosts

    fun onMainFrameNavigation(phase: AuthBrowserPhase, url: String): AuthBrowserNavigation = when (phase) {
        AuthBrowserPhase.LOADING_TARGET -> {
            if (isTargetUrl(url)) AuthBrowserNavigation.ALLOW else AuthBrowserNavigation.FAIL_TARGET
        }
        AuthBrowserPhase.FORUM -> {
            if (isAllowedUrl(url)) AuthBrowserNavigation.ALLOW else AuthBrowserNavigation.BLOCK
        }
        AuthBrowserPhase.TARGET_READY -> {
            if (isTargetUrl(url)) AuthBrowserNavigation.ALLOW else AuthBrowserNavigation.BLOCK
        }
        AuthBrowserPhase.RESETTING,
        AuthBrowserPhase.COPYING_IDENTITY,
        AuthBrowserPhase.TARGET_FAILED,
        AuthBrowserPhase.VERIFYING,
        -> AuthBrowserNavigation.BLOCK
    }

    fun shouldAutoAdvanceFromForum(currentUrl: String, cookies: Map<String, String>): Boolean {
        if (!hasRequiredIdentity(cookies)) return false
        if (!sameHostLogin || loginPath.isEmpty()) return true
        val currentPath = parseAuthHttpsUri(currentUrl)?.rawPath?.trimEnd('/').orEmpty()
        return currentPath != loginPath
    }

    fun extractAllowedCookies(rawInputs: List<String?>): Map<String, String> =
        parseAndFilterCookies(rawInputs, allowedCookieNames)

    fun hasRequiredIdentity(cookies: Map<String, String>): Boolean =
        missingOrInvalidRequiredCookies(cookies).isEmpty()

    fun missingOrInvalidRequiredCookies(cookies: Map<String, String>): List<String> =
        validateRequiredCookies(cookies, request.requiredCookies, request.optionalCookies)

    companion object {
        fun parseAndFilterCookies(
            rawInputs: List<String?>,
            allowedNames: Set<String>,
        ): Map<String, String> {
            val result = LinkedHashMap<String, String>()
            for (raw in rawInputs) {
                if (raw.isNullOrBlank()) continue
                val stripped = raw.trim().removePrefix("Cookie:").removePrefix("cookie:").trim()
                for (token in stripped.split(';', '\n', '\r')) {
                    val trimmed = token.trim()
                    val eqIdx = trimmed.indexOf('=')
                    if (eqIdx <= 0) continue
                    val name = trimmed.substring(0, eqIdx).trim()
                    val value = trimmed.substring(eqIdx + 1).trim()
                    if (name in allowedNames && isSafeCookieValue(value)) {
                        result[name] = value
                    }
                }
            }
            return result
        }

        fun validateRequiredCookies(
            cookies: Map<String, String>,
            requiredNames: Set<String>,
            optionalNames: Set<String> = emptySet(),
        ): List<String> {
            val alternatives = sessionAlternatives(requiredNames, optionalNames)
            if (alternatives.isNotEmpty()) {
                val names = requiredNames + alternatives
                return if (names.any { !cookies[it].isNullOrBlank() }) {
                    emptyList()
                } else {
                    listOf("请至少提供一种会话 Cookie：${names.joinToString("、")}")
                }
            }
            val issues = mutableListOf<String>()
            for (name in requiredNames) {
                val value = cookies[name]?.trim().orEmpty()
                if (value.isEmpty()) {
                    issues += "缺少必需 Cookie：$name"
                    continue
                }
                when (name) {
                    "ipb_member_id" -> {
                        val parsed = value.toLongOrNull()
                        if (parsed == null || parsed <= 0L) {
                            issues += "ipb_member_id 必须为正整数"
                        }
                    }
                    "ipb_pass_hash" -> {
                        if (!PASS_HASH_REGEX.matches(value)) {
                            issues += "ipb_pass_hash 格式无效（需为 16–128 位字母/数字/下划线/连字符）"
                        }
                    }
                }
            }
            return issues
        }

        internal fun isSafeCookieValue(value: String): Boolean =
            value.isNotEmpty() &&
                value.length <= 4096 &&
                value.all { it in '!'..'~' && it != ';' }
    }
}

/** Seven-state isolated authentication FSM for Windows WebView2 flows. */
class WindowsSiteAuthFsm(
    val policy: WindowsSiteAuthPolicy,
) {
    var phase: AuthBrowserPhase = AuthBrowserPhase.RESETTING
        private set

    var targetVisitStarted: Boolean = false
        private set

    var lastFailureReason: String? = null
        private set

    fun markResetComplete(): AuthBrowserPhase {
        check(phase == AuthBrowserPhase.RESETTING) { "Expected RESETTING, got $phase" }
        phase = AuthBrowserPhase.FORUM
        return phase
    }

    fun evaluateNavigation(url: String): AuthBrowserNavigation {
        val decision = policy.onMainFrameNavigation(phase, url)
        if (decision == AuthBrowserNavigation.FAIL_TARGET) {
            markTargetFailed("目标站点跳转越界：$url")
        }
        return decision
    }

    fun advanceToCopyIdentity(cookies: Map<String, String>): Boolean {
        if (phase != AuthBrowserPhase.FORUM) return false
        if (!policy.hasRequiredIdentity(cookies)) return false
        phase = AuthBrowserPhase.COPYING_IDENTITY
        return true
    }

    fun beginTargetLoad(): AuthBrowserPhase {
        check(phase == AuthBrowserPhase.COPYING_IDENTITY) { "Expected COPYING_IDENTITY, got $phase" }
        targetVisitStarted = true
        phase = AuthBrowserPhase.LOADING_TARGET
        return phase
    }

    fun markTargetReady(url: String): Boolean {
        if (phase != AuthBrowserPhase.LOADING_TARGET || !policy.isTargetUrl(url)) {
            markTargetFailed("目标页面未匹配允许域名：$url")
            return false
        }
        phase = AuthBrowserPhase.TARGET_READY
        return true
    }

    fun markTargetFailed(reason: String): AuthBrowserPhase {
        lastFailureReason = reason
        phase = AuthBrowserPhase.TARGET_FAILED
        return phase
    }

    fun beginVerification(): AuthBrowserPhase {
        check(phase == AuthBrowserPhase.TARGET_READY) { "Expected TARGET_READY, got $phase" }
        phase = AuthBrowserPhase.VERIFYING
        return phase
    }
}
