package com.raven.app.feature.settings.auth

import com.raven.app.core.common.RustParsers
import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal const val CHALLENGE_HOST = "challenges.cloudflare.com"

internal fun String.isHCaptchaHost(): Boolean =
    checkNotNull(
        RustParsers.request(783, {
            text("IS_HCAPTCHA_HOST")
            text(this@isHCaptchaHost)
        }) { flag() },
    ) { "Rust hCaptcha host check (op 783) unavailable" }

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
    val host = authHttpsUrl(url)?.host
    return checkNotNull(
        RustParsers.request(783, {
            text("ALLOWS_AUTH_RESOURCE")
            text(method)
            text(url)
            flag(host != null)
            text(host.orEmpty())
            strings(firstPartyHosts)
            flag(allowChallenge)
            strings(mediaHosts)
            flag(allowHCaptcha)
        }) { flag() },
    ) { "Rust auth resource policy (op 783) unavailable" }
}

internal fun authDocumentPolicies(
    firstPartyHosts: Set<String>,
    allowChallenge: Boolean,
    formHosts: Set<String>,
    mediaHosts: Set<String> = emptySet(),
    allowHCaptcha: Boolean = false,
): Map<String, String> = checkNotNull(
    RustParsers.request(783, {
        text("AUTH_DOCUMENT_POLICIES")
        strings(firstPartyHosts)
        flag(allowChallenge)
        strings(formHosts)
        strings(mediaHosts)
        flag(allowHCaptcha)
    }) {
        val count = count(Int.SIZE_BYTES * 2)
        LinkedHashMap<String, String>(count).apply {
            repeat(count) {
                val origin = text()
                val csp = text()
                put(origin, csp)
            }
        }
    },
) { "Rust auth CSP policy (op 783) unavailable" }
