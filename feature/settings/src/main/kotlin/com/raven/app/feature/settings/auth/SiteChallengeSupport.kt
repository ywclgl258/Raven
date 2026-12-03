package com.raven.app.feature.settings.auth

import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.ChallengeSession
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
internal class SiteChallengePolicy(
    val descriptor: SiteDescriptor,
    requestedTargetUrl: String? = null,
) {
    val allowedHosts: Set<String> = normalizeAuthHosts(descriptor.allHosts) - CHALLENGE_HOST
    val startUrl: String = requestedTargetUrl?.let(::authHttpsUrl)
        ?.takeIf { it.host in allowedHosts }
        ?.toString()
        ?: "${descriptor.baseUrl}/"

    internal val documentPolicies = authDocumentPolicies(allowedHosts, allowChallenge = true, formHosts = allowedHosts)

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
        allowsAuthResource(method, url, allowedHosts, allowChallenge = true)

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

    companion object {
        fun supportsChallenge(descriptor: SiteDescriptor): Boolean =
            SiteCapability.CHALLENGE_VERIFICATION in descriptor.capabilities
    }
}
