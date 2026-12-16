package com.raven.app.feature.settings.auth

import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal const val CHALLENGE_HOST = "challenges.cloudflare.com"
private const val HCAPTCHA_HOST = "hcaptcha.com"
private const val HCAPTCHA_SOURCES = " https://$HCAPTCHA_HOST https://*.$HCAPTCHA_HOST"

internal fun String.isHCaptchaHost(): Boolean = this == HCAPTCHA_HOST || endsWith(".$HCAPTCHA_HOST")

internal fun authHttpsUrl(url: String): HttpUrl? = url.toHttpUrlOrNull()?.takeIf {
    it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty()
}

internal fun normalizeAuthHosts(hosts: Collection<String>): Set<String> = hosts.mapNotNullTo(mutableSetOf()) {
    val host = it.trim().lowercase(Locale.ROOT)
    authHttpsUrl("https://$host/")?.host?.takeIf { normalized -> normalized == host }
}

internal fun allowsAuthResource(
    method: String,
    url: String,
    firstPartyHosts: Set<String>,
    allowChallenge: Boolean,
    mediaHosts: Set<String> = emptySet(),
    allowHCaptcha: Boolean = false,
): Boolean {
    if (allowChallenge && (url == "about:blank" || url == "about:srcdoc")) {
        return method.equals("GET", ignoreCase = true)
    }
    val host = authHttpsUrl(url)?.host ?: return false
    if (host in mediaHosts) return method.uppercase(Locale.ROOT) in setOf("GET", "HEAD")
    if (host !in firstPartyHosts && !(allowChallenge && host == CHALLENGE_HOST) &&
        !(allowHCaptcha && host.isHCaptchaHost())
    ) return false
    return when (method.uppercase(Locale.ROOT)) {
        "GET", "HEAD", "POST", "OPTIONS" -> true
        else -> false
    }
}

internal fun authDocumentPolicies(
    firstPartyHosts: Set<String>,
    allowChallenge: Boolean,
    formHosts: Set<String>,
    mediaHosts: Set<String> = emptySet(),
    allowHCaptcha: Boolean = false,
): Map<String, String> = buildMap {
    for (host in firstPartyHosts) {
        val login = host in formHosts
        put("https://$host", authDocumentPolicy(allowChallenge, login, mediaHosts, allowHCaptcha && login))
    }
    if (allowChallenge) {
        put("https://$CHALLENGE_HOST", authDocumentPolicy(allowChallenge = false, allowsForm = true))
    }
}

private fun authDocumentPolicy(
    allowChallenge: Boolean,
    allowsForm: Boolean,
    mediaHosts: Set<String> = emptySet(),
    allowHCaptcha: Boolean = false,
): String {
    val captcha = if (allowHCaptcha) HCAPTCHA_SOURCES else ""
    val challengeSource = (if (allowChallenge) " https://$CHALLENGE_HOST" else "") + captcha
    val formSource = if (allowsForm) "'self'" else "'none'"
    val mediaSource = mediaHosts.joinToString("") { " https://$it" }
    // CSP checks redirect hops that WebViewClient misses. Blob workers inherit the document CSP.
    return "default-src 'self'; base-uri 'self'; object-src 'none'; " +
        "script-src 'self' 'unsafe-inline' 'unsafe-eval'$challengeSource; style-src 'self' 'unsafe-inline'$captcha; " +
        "frame-src 'self'$challengeSource; connect-src 'self'$challengeSource; worker-src blob:; " +
        "img-src 'self' data: blob:$mediaSource; font-src 'self' data:; form-action $formSource"
}
