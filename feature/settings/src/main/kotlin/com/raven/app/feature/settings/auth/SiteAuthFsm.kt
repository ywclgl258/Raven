package com.raven.app.feature.settings.auth

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.AuthMode

/** The installed base declares alternative PHP/Laravel session names as optional cookies. */
internal fun sessionAlternatives(required: Set<String>, optional: Set<String>): Set<String> =
    checkNotNull(
        RustParsers.request(783, {
            text("SESSION_ALTERNATIVES")
            strings(required)
            strings(optional)
        }) {
            val n = count(Int.SIZE_BYTES)
            LinkedHashSet<String>(n).apply {
                repeat(n) { add(text()) }
            }
        },
    ) { "Rust auth session alternatives (op 783) unavailable" }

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

    fun allowsMainFrameRequest(phase: SiteAuthPhase, method: String, url: String): Boolean =
        checkNotNull(
            RustParsers.request(783, {
                text("ALLOWS_MAIN_FRAME_REQUEST")
                text(phase.name)
                text(method)
                flag(isTargetUrl(url))
                flag(acceptsPage(phase, url))
                flag(authHttpsUrl(url)?.host in loginHosts)
            }) { flag() },
        ) { "Rust auth main-frame request policy (op 783) unavailable" }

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
        val currentPath = authHttpsUrl(currentUrl)?.encodedPath?.trimEnd('/').orEmpty()
        return checkNotNull(
            RustParsers.request(783, {
                text("SHOULD_AUTO_ADVANCE")
                flag(hasRequiredIdentity(cookies))
                flag(sameHostLogin)
                text(loginPath)
                text(currentPath)
            }) { flag() },
        ) { "Rust auth auto-advance policy (op 783) unavailable" }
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
    fun onMainFrameNavigation(phase: SiteAuthPhase, url: String): SiteAuthNavigation =
        checkNotNull(
            RustParsers.request(783, {
                text("MAIN_FRAME_NAV")
                text(phase.name)
                flag(isTargetUrl(url))
                flag(acceptsPage(phase, url))
            }) {
                when (int()) {
                    0 -> SiteAuthNavigation.ALLOW
                    1 -> SiteAuthNavigation.BLOCK
                    2 -> SiteAuthNavigation.FAIL_TARGET
                    else -> error("Invalid Rust auth navigation code")
                }
            },
        ) { "Rust auth main-frame navigation policy (op 783) unavailable" }

    /**
     * Decides whether a main-frame network or HTTP error belongs to the active FSM phase.
     */
    fun handlesMainFrameError(
        phase: SiteAuthPhase,
        url: String,
        targetVisitStarted: Boolean,
    ): Boolean = checkNotNull(
        RustParsers.request(783, {
            text("HANDLES_MAIN_FRAME_ERROR")
            text(phase.name)
            flag(acceptsPage(phase, url))
            flag(targetVisitStarted)
            flag(isAllowedUrl(url))
        }) { flag() },
    ) { "Rust auth main-frame error policy (op 783) unavailable" }

    /**
     * Decides whether a cancelled TLS/SSL error belongs to the active main-frame navigation.
     */
    fun handlesSslError(
        phase: SiteAuthPhase,
        errorUrl: String,
        currentUrl: String?,
        targetVisitStarted: Boolean,
    ): Boolean = checkNotNull(
        RustParsers.request(783, {
            text("HANDLES_SSL_ERROR")
            text(phase.name)
            flag(acceptsPage(phase, errorUrl))
            flag(targetVisitStarted)
            text(errorUrl)
            flag(currentUrl != null)
            text(currentUrl.orEmpty())
            text(loginUrl)
        }) { flag() },
    ) { "Rust auth SSL error policy (op 783) unavailable" }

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
        fun parseAndFilterCookies(
            rawInputs: List<String?>,
            allowedNames: Set<String>,
        ): Map<String, String> {
            val nonNullInputs = rawInputs.filterNotNull()
            if (nonNullInputs.isEmpty() || allowedNames.isEmpty()) return emptyMap()
            return checkNotNull(
                RustParsers.request(783, {
                    text("PARSE_FILTER_COOKIES")
                    strings(nonNullInputs)
                    strings(allowedNames)
                }) {
                    val entryCount = count(Int.SIZE_BYTES * 2)
                    LinkedHashMap<String, String>(entryCount).apply {
                        repeat(entryCount) {
                            val name = text()
                            val value = text()
                            put(name, value)
                        }
                    }
                },
            ) { "Rust auth cookie parser (op 783) unavailable" }
        }

        fun validateRequiredCookies(
            cookies: Map<String, String>,
            requiredNames: Set<String>,
            optionalNames: Set<String> = emptySet(),
        ): List<String> = checkNotNull(
            RustParsers.request(783, {
                text("VALIDATE_REQUIRED_COOKIES")
                int(cookies.size)
                cookies.forEach { (name, value) ->
                    text(name)
                    text(value)
                }
                strings(requiredNames)
                strings(optionalNames)
            }) {
                val n = count(Int.SIZE_BYTES)
                List(n) { text() }
            },
        ) { "Rust auth cookie validator (op 783) unavailable" }

        internal fun isSafeCookieValue(value: String): Boolean =
            checkNotNull(
                RustParsers.request(783, {
                    text("IS_SAFE_COOKIE_VALUE")
                    text(value)
                }) { flag() },
            ) { "Rust auth cookie safety check (op 783) unavailable" }
    }
}
