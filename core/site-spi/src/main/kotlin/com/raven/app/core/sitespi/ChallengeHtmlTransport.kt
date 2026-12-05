package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteId

/**
 * HTML fetched through the browser engine that produced the user-verified challenge session.
 *
 * This is a read-only fallback for sites whose HTML routes reject the native HTTP stack
 * (e.g. a TLS/JA3 mismatch) even after the user completed a visible challenge. It never solves,
 * clicks, or bypasses a challenge; callers only reach it when a valid [ChallengeSession] already
 * exists and the native request was rejected.
 */
data class ChallengeHtmlFetch(
    val code: Int,
    val finalUrl: String,
    val html: String,
    val headers: Map<String, List<String>> = emptyMap(),
)

/**
 * Optional browser-engine transport implemented by the Android layer and injected into
 * `:core:network`. Returning `null` means "unavailable" so the caller keeps the native response.
 */
interface ChallengeHtmlTransport {
    suspend fun fetchPage(siteId: SiteId, url: String): ChallengeHtmlFetch?
}
