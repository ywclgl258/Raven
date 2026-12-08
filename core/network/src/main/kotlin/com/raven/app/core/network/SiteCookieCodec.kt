package com.raven.app.core.network

import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.ChallengeSession
import java.util.Locale
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Encodes/decodes persisted cookies preserving host-only vs domain-wide scope explicitly:
 * - Host-only: `h\u0001<host>\u0001<raw>`
 * - Domain: `d\u0001<raw>`
 */
internal object SiteCookieCodec {
    internal const val JAR_SECRET_KEY: String = "__raven_okhttp_cookie_jar_v1"
    private const val HOST_ONLY_PREFIX: String = "h\u0001"
    private const val DOMAIN_PREFIX: String = "d\u0001"

    fun sameCookieIdentity(a: Cookie, b: Cookie): Boolean =
        a.name == b.name &&
            a.domain.equals(b.domain, ignoreCase = true) &&
            a.path == b.path

    /** True when a plain-store value carries an explicit host-only/domain scope marker. */
    fun looksEncoded(raw: String): Boolean =
        raw.startsWith(HOST_ONLY_PREFIX) || raw.startsWith(DOMAIN_PREFIX)

    /**
     * Challenge-clearance cookies are owned by the challenge flow, never by the ordinary session
     * bucket, and only for descriptors that declare challenge verification.
     */
    fun isChallengeClearance(descriptor: SiteDescriptor, name: String): Boolean =
        name.equals(ChallengeSession.COOKIE_NAME, ignoreCase = true) &&
            descriptor.hasCapability(SiteCapability.CHALLENGE_VERIFICATION)

    fun encodeCookie(cookie: Cookie): String = if (cookie.hostOnly) {
        "$HOST_ONLY_PREFIX${cookie.domain}\u0001$cookie"
    } else {
        "$DOMAIN_PREFIX$cookie"
    }

    /**
     * Decodes an encoded cookie record and validates its domain against the account's hosts.
     * [acceptsHost] defaults to [descriptor]-only validation; aliased accounts pass a predicate
     * covering every hostname of the same login while still rejecting foreign domains.
     */
    fun decodeCookie(
        descriptor: SiteDescriptor,
        raw: String,
        acceptsHost: (String) -> Boolean = descriptor::matchesHost,
    ): Cookie? {
        if (raw.startsWith(HOST_ONLY_PREFIX)) {
            val parts = raw.split('\u0001', limit = 3)
            if (parts.size < 3) return null
            val host = parts[1].trim().lowercase(Locale.ROOT)
            val header = parts[2]
            if (!acceptsHost(host)) return null
            val url = "https://$host/".toHttpUrlOrNull() ?: return null
            return Cookie.parse(url, header)
                ?.takeIf { it.hostOnly && it.domain.equals(host, ignoreCase = true) }
        }

        val markedDomain = raw.startsWith(DOMAIN_PREFIX)
        val header = if (markedDomain) raw.removePrefix(DOMAIN_PREFIX) else raw
        val domainAttr = header.split(';')
            .drop(1)
            .lastOrNull { it.substringBefore('=').trim().equals("domain", ignoreCase = true) }
            ?.substringAfter('=', "")
            ?.trim()
            ?.removePrefix(".")
            ?.lowercase(Locale.ROOT)

        if (domainAttr.isNullOrEmpty()) {
            if (markedDomain) return null
            val baseUrl = descriptor.baseUrl.takeIf { it.isNotBlank() }?.toHttpUrlOrNull() ?: return null
            return Cookie.parse(baseUrl, header)?.takeIf { it.hostOnly }
        }

        if (!acceptsHost(domainAttr)) return null
        val url = "https://$domainAttr/".toHttpUrlOrNull() ?: return null
        return Cookie.parse(url, header)
            ?.takeIf { !it.hostOnly && it.domain.equals(domainAttr, ignoreCase = true) }
    }
}
