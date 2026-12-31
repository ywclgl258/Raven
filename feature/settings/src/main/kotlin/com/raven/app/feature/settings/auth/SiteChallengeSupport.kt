package com.raven.app.feature.settings.auth

import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.feature.settings.parseAllowedBrowserCookies
import java.util.Locale

/**
 * Mode selector for [SiteAuthActivity].
 *
 * - [LOGIN]: 7-state official WebView account login FSM ([com.raven.app.core.sitespi.AuthMode.WebViewCookie]).
 * - [CHALLENGE]: Strategy C1 visible human security verification channel for sites declaring
 *   [SiteCapability.CHALLENGE_VERIFICATION]. Never solves challenges automatically; captures only
 *   the single non-identity `cf_clearance` cookie and matching WebView `User-Agent` after the user
 *   completes verification.
 */
enum class VerificationMode {
    LOGIN,
    CHALLENGE,
}

/**
 * Pure-Kotlin navigation & cookie extraction policy for [VerificationMode.CHALLENGE].
 */
internal data class ChallengeClientHints(
    val secChUa: String? = null,
    val secChUaMobile: String? = null,
    val secChUaPlatform: String? = null,
)

/** Pure predicate: a challenge page has finished only when its title/DOM no longer show a widget. */
internal object ChallengeAutoSaveProbe {
    private val challengeTitles = listOf(
        "just a moment",
        "checking your browser",
        "attention required",
        "请稍候",
        "請稍候",
        "稍等片刻",
        "正在验证",
        "正在驗證",
        "安全检查",
        "安全檢查",
    )

    fun isClean(title: String, hasChallengeForm: Boolean, hasTurnstile: Boolean): Boolean {
        val normalized = title.trim().lowercase(Locale.ROOT)
        return normalized.isNotEmpty() &&
            challengeTitles.none { normalized.contains(it) } &&
            !hasChallengeForm && !hasTurnstile
    }

    fun isHardBlocked(
        title: String,
        bodySnippet: String,
        hasChallengeForm: Boolean,
        hasTurnstile: Boolean,
    ): Boolean {
        if (hasChallengeForm || hasTurnstile) return false
        val normalizedTitle = title.trim().lowercase(Locale.ROOT)
        val normalizedBody = bodySnippet.lowercase(Locale.ROOT)
        val hasBlockCopy = normalizedBody.contains("sorry, you have been blocked") ||
            (normalizedBody.contains("you are unable to access") && normalizedTitle.contains("attention required")) ||
            (normalizedBody.contains("error 1020") && normalizedBody.contains("cloudflare"))
        val hasProvider = normalizedTitle.contains("attention required") ||
            normalizedTitle.contains("cloudflare") ||
            normalizedBody.contains("cloudflare")
        return hasBlockCopy && hasProvider
    }
}

internal class SiteChallengePolicy(
    val descriptor: SiteDescriptor,
    requestedTargetUrl: String? = null,
) {
    val allowedHosts: Set<String> = normalizeAuthHosts(descriptor.allHosts) - CHALLENGE_HOST
    /** Same-eTLD image hosts allowed for read-only previews. */
    val mediaHosts: Set<String> = normalizeAuthHosts(descriptor.networkProfile.mediaDomains)
    val startUrl: String = requestedTargetUrl?.let(::authHttpsUrl)
        ?.takeIf { it.host in allowedHosts }
        ?.toString()
        ?: "${descriptor.baseUrl}/"

    internal val documentPolicies =
        authDocumentPolicies(allowedHosts, allowChallenge = true, formHosts = allowedHosts, mediaHosts = mediaHosts)

    /**
     * Main-frame navigation stays strictly confined to the site's official HTTPS hosts.
     */
    fun isAllowedMainFrameUrl(url: String): Boolean = authHttpsUrl(url)?.host in allowedHosts

    fun allowsMainFrameRequest(method: String, url: String): Boolean {
        if (!isAllowedMainFrameUrl(url)) return false
        return when (method.uppercase(Locale.ROOT)) {
            "GET", "HEAD", "POST" -> true
            else -> false
        }
    }

    internal fun allowsResource(method: String, url: String): Boolean =
        allowsAuthResource(method, url, allowedHosts, allowChallenge = true, mediaHosts = mediaHosts)

    /**
     * Extracts ONLY the single non-identity `cf_clearance` cookie value from raw WebView cookie
     * strings. Account/identity cookies are strictly ignored.
     */
    fun extractClearanceCookie(rawCookieHeaders: List<String?>): String? {
        for (raw in rawCookieHeaders) {
            if (raw.isNullOrBlank()) continue
            for (segment in raw.split(';')) {
                val trimmed = segment.trim()
                val eq = trimmed.indexOf('=')
                if (eq <= 0) continue
                val name = trimmed.substring(0, eq).trim()
                if (name.equals(ChallengeSession.COOKIE_NAME, ignoreCase = true)) {
                    val value = trimmed.substring(eq + 1).trim()
                    if (value.isNotEmpty()) return value
                }
            }
        }
        return null
    }

    /**
     * Parses a user-supplied `cf_clearance` token, Cookie header, JSON export, or Netscape
     * `cookies.txt` export strictly for [allowedHosts], discarding every other cookie.
     */
    fun extractManualClearance(raw: String, fromFile: Boolean = false): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val parsed = parseAllowedBrowserCookies(
            raw = trimmed,
            allowedNames = setOf(ChallengeSession.COOKIE_NAME),
            allowedHosts = allowedHosts,
            fromFile = fromFile,
        )
        parsed[ChallengeSession.COOKIE_NAME]?.takeIf { it.isNotBlank() }?.let { return it }
        if (fromFile) return null
        val bare = trimmed.removePrefix("Cookie:").removePrefix("cookie:").trim()
        if ('=' in bare || ';' in bare || '\n' in bare || '\r' in bare) return null
        return bare.takeIf(SiteAuthPolicy::isSafeCookieValue)
    }

    companion object {
        private const val MAX_USER_AGENT_LENGTH = 512

        fun supportsChallenge(descriptor: SiteDescriptor): Boolean =
            SiteCapability.CHALLENGE_VERIFICATION in descriptor.capabilities

        fun sanitizeManualUserAgent(raw: String?, fallback: String): String? {
            val candidate = raw?.trim().orEmpty().ifEmpty { fallback.trim() }
            if (candidate.isEmpty() || candidate.length > MAX_USER_AGENT_LENGTH) return null
            if (candidate.any(Char::isISOControl)) return null
            return candidate
        }
    }
}
