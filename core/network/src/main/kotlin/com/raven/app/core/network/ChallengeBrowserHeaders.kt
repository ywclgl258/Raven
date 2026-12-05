package com.raven.app.core.network

import com.raven.app.core.sitespi.ChallengeSession
import okhttp3.Request

/**
 * Applies the verification session's exact browser shape (UA + optional UA client hints) so the
 * challenge-protected origin sees the same fingerprint the visible WebView used.
 */
internal fun applyChallengeHeaders(builder: Request.Builder, session: ChallengeSession) {
    builder.header("User-Agent", session.userAgent)
    listOf(
        "Sec-CH-UA" to session.secChUa,
        "Sec-CH-UA-Mobile" to session.secChUaMobile,
        "Sec-CH-UA-Platform" to session.secChUaPlatform,
    ).forEach { (name, value) ->
        value?.takeIf { it.isNotBlank() }?.let { builder.header(name, it) }
    }
}
