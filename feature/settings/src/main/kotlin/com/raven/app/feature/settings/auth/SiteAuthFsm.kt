package com.raven.app.feature.settings.auth

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.AuthMode
import java.util.Locale

/** The installed base declares alternative PHP/Laravel session names as optional cookies. */
internal fun sessionAlternatives(required: Set<String>, optional: Set<String>): Set<String> =
    if (required.singleOrNull()?.endsWith("_session") == true) optional.intersect(setOf("PHPSESSID", "laravel_session"))
    else emptySet()

/**
 * Pure-Kotlin, zero-site-branching security policy & transition evaluator for [AuthMode.WebViewCookie]
 * and [AuthMode.CookieImport] flows.
 */
class SiteAuthPolicy(
    val descriptor: SiteDescriptor,
    val loginUrl: String,
    val targetUrl: String,
    allowedHosts: Set<String>,
    val requiredCookies: Set<String>,
    val optionalCookies: Set<String> = emptySet(),
) {
    constructor(
        descriptor: SiteDescriptor,
        mode: AuthMode.WebViewCookie,
    ) : this(
        descriptor = descriptor,
        loginUrl = mode.loginUrl,
        targetUrl = mode.targetUrl,
        allowedHosts = mode.allowedHosts,
        requiredCookies = mode.requiredCookies,
        optionalCookies = mode.optionalCookies,
    )

    val normalizedAllowedHosts: Set<String> = normalizeAuthHosts(allowedHosts)

    val allowedCookieNames: Set<String> = requiredCookies + optionalCookies
    internal val identityCookieNames = requiredCookies + sessionAlternatives(requiredCookies, optionalCookies)

    private val documentHosts = normalizedAllowedHosts - CHALLENGE_HOST
    private val allowChallenge = CHALLENGE_HOST in normalizedAllowedHosts
    val allowsChallenge: Boolean get() = allowChallenge
    private val loginParsed = authHttpsUrl(loginUrl)
    private val loginHost = loginParsed?.host
    private val loginPath = loginParsed?.encodedPath?.trimEnd('/').orEmpty()
    private val targetHost = authHttpsUrl(targetUrl)?.host
    private val sameHostLogin = loginHost != null && targetHost != null &&
        loginHost.removePrefix("www.") == targetHost.removePrefix("www.")
    private val targetHosts = documentHosts.filterTo(mutableSetOf()) {
        it == targetHost || descriptor.matchesHost(it)
    }
    private val loginHosts = documentHosts.filterTo(mutableSetOf()) {
        it.removePrefix("www.") == loginHost?.removePrefix("www.")
    }

    private val allowHCaptcha = sameHostLogin && allowChallenge
    internal val documentPolicies = authDocumentPolicies(documentHosts, allowChallenge, loginHosts, allowHCaptcha = allowHCaptcha)

    /** Checks whether a URL is on a configured HTTPS login or target origin. */
    fun isAllowedUrl(url: String): Boolean = authHttpsUrl(url)?.host in documentHosts

    fun allowsMainFrameRequest(phase: SiteAuthPhase, method: String, url: String): Boolean {
        if (onMainFrameNavigation(phase, url) != SiteAuthNavigation.ALLOW) return false
        return when (method.uppercase(Locale.ROOT)) {
            "GET", "HEAD" -> true
            "POST" -> phase == SiteAuthPhase.FORUM && authHttpsUrl(url)?.host in loginHosts
            else -> false
        }
    }

    internal fun allowsResource(phase: SiteAuthPhase, method: String, url: String): Boolean {
        val hosts = when (phase) {
            SiteAuthPhase.FORUM -> loginHosts
            SiteAuthPhase.LOADING_TARGET, SiteAuthPhase.TARGET_READY, SiteAuthPhase.VERIFYING -> targetHosts
            else -> return false
        }
        return allowsAuthResource(method, url, hosts, allowChallenge, allowHCaptcha = allowHCaptcha && phase == SiteAuthPhase.FORUM)
    }

    /**
     * True when [SiteAuthPhase.FORUM] may auto-advance to target verification.
     * For same-host login flows (e.g. Laravel `/login` -> `/`), guest visits already receive a
     * session cookie on `/login`, so auto-advancing must wait until navigation leaves the login path.
     */
    fun shouldAutoAdvanceFromForum(currentUrl: String, cookies: Map<String, String>): Boolean {
        if (!hasRequiredIdentity(cookies)) return false
        if (!sameHostLogin || loginPath.isEmpty()) return true
        val currentPath = authHttpsUrl(currentUrl)?.encodedPath?.trimEnd('/').orEmpty()
        return currentPath != loginPath
    }

    /**
     * True only when [url] is an allowed HTTPS URL belonging to the target site's host(s).
     */
    fun isTargetUrl(url: String): Boolean = authHttpsUrl(url)?.host in targetHosts

    fun acceptsPage(phase: SiteAuthPhase, url: String): Boolean {
        val host = authHttpsUrl(url)?.host ?: return false
        return when (phase) {
            SiteAuthPhase.FORUM -> host in documentHosts
            SiteAuthPhase.LOADING_TARGET -> host in targetHosts
            else -> false
        }
    }

    /**
     * Main-frame navigation and redirect guard. Official HTTPS hosts are never bypassed; during
     * [SiteAuthPhase.LOADING_TARGET], any off-target or non-official redirect transitions cleanly to
     * [SiteAuthNavigation.FAIL_TARGET].
     */
    fun onMainFrameNavigation(phase: SiteAuthPhase, url: String): SiteAuthNavigation {
        return when (phase) {
            SiteAuthPhase.LOADING_TARGET -> {
                if (isTargetUrl(url)) SiteAuthNavigation.ALLOW else SiteAuthNavigation.FAIL_TARGET
            }
            SiteAuthPhase.FORUM -> if (acceptsPage(phase, url)) SiteAuthNavigation.ALLOW else SiteAuthNavigation.BLOCK
            SiteAuthPhase.TARGET_READY -> if (isTargetUrl(url)) SiteAuthNavigation.ALLOW else SiteAuthNavigation.BLOCK
            SiteAuthPhase.RESETTING,
            SiteAuthPhase.COPYING_IDENTITY,
            SiteAuthPhase.TARGET_FAILED,
            SiteAuthPhase.VERIFYING,
            -> SiteAuthNavigation.BLOCK
        }
    }

    /**
     * Decides whether a main-frame network or HTTP error belongs to the active FSM phase.
     */
    fun handlesMainFrameError(
        phase: SiteAuthPhase,
        url: String,
        targetVisitStarted: Boolean,
    ): Boolean = when (phase) {
        SiteAuthPhase.LOADING_TARGET -> acceptsPage(phase, url) || targetVisitStarted || !isAllowedUrl(url)
        SiteAuthPhase.FORUM -> acceptsPage(phase, url)
        else -> false
    }

    /**
     * Decides whether a cancelled TLS/SSL error belongs to the active main-frame navigation.
     */
    fun handlesSslError(
        phase: SiteAuthPhase,
        errorUrl: String,
        currentUrl: String?,
        targetVisitStarted: Boolean,
    ): Boolean = when (phase) {
        SiteAuthPhase.LOADING_TARGET -> {
            acceptsPage(phase, errorUrl) || (targetVisitStarted && errorUrl == currentUrl)
        }
        SiteAuthPhase.FORUM -> {
            acceptsPage(phase, errorUrl) && (
                errorUrl == currentUrl ||
                    currentUrl.isNullOrBlank() ||
                    errorUrl == loginUrl
                )
        }
        else -> false
    }

    /**
     * Parses raw `Cookie` headers or multi-line `key=value` text, retaining ONLY keys declared in
     * [requiredCookies] + [optionalCookies] with clean, control-character-free values.
     */
    fun extractAllowedCookies(rawHeaders: List<String?>): Map<String, String> =
        parseAndFilterCookies(rawHeaders, allowedCookieNames)

    /**
     * Verifies the declared identity rule and format invariants (including numeric
     * `ipb_member_id > 0` and valid `ipb_pass_hash` token shape whenever declared required).
     */
    fun hasRequiredIdentity(cookies: Map<String, String>): Boolean =
        missingOrInvalidRequiredCookies(cookies).isEmpty()

    /**
     * Returns missing or malformed required cookie descriptions (empty list when valid).
     */
    fun missingOrInvalidRequiredCookies(cookies: Map<String, String>): List<String> =
        validateRequiredCookies(cookies, requiredCookies, optionalCookies)

    companion object {
        private val PASS_HASH_REGEX = Regex("^[A-Za-z0-9_-]{16,128}$")

        fun parseAndFilterCookies(
            rawInputs: List<String?>,
            allowedNames: Set<String>,
        ): Map<String, String> {
            val result = LinkedHashMap<String, String>()
            for (raw in rawInputs) {
                if (raw.isNullOrBlank()) continue
                val stripped = raw.trim().removePrefix("Cookie:").removePrefix("cookie:").trim()
                val tokens = stripped.split(';', '\n', '\r')
                for (token in tokens) {
                    val trimmed = token.trim()
                    if (trimmed.isEmpty()) continue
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
                return if (names.any { !cookies[it].isNullOrBlank() }) emptyList()
                else listOf("请至少提供一种会话 Cookie：${names.joinToString("、")}")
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
