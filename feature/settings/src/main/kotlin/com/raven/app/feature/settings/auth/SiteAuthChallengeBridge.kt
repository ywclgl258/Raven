package com.raven.app.feature.settings.auth

import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.sitespi.ChallengeSession
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * When a [SiteCapability.CHALLENGE_VERIFICATION] site is signed in through the visible official
 * WebView, persist the non-identity `cf_clearance` + browser fingerprint to the isolated challenge
 * session store (and mirror ONLY `cf_clearance` into [CHALLENGE_WEB_PROFILE]) so subsequent page
 * loads and fallback HTML fetches reuse the user-completed verification without re-prompting.
 */
internal fun SiteAuthSession.persistLoginChallengeSession(
    web: WebView,
    values: Map<String, String>,
    pageUrl: String,
) {
    if (!plugin.descriptor.hasCapability(SiteCapability.CHALLENGE_VERIFICATION)) return
    val clearance = values[ChallengeSession.COOKIE_NAME]?.trim().orEmpty()
    val userAgent = runCatching { web.settings.userAgentString }.getOrNull().orEmpty().trim()
    val page = authHttpsUrl(pageUrl) ?: return
    val store = sessionStore ?: return
    if (clearance.isBlank() || userAgent.isBlank()) return

    val origin = page.newBuilder().encodedPath("/").query(null).fragment(null).build().toString()
    val hints = challengeClientHints
    store.saveChallengeSession(
        siteId = plugin.id,
        session = ChallengeSession(
            clearanceCookie = clearance,
            userAgent = userAgent,
            updatedAt = System.currentTimeMillis(),
            issuingOrigin = origin,
            secChUa = hints?.secChUa,
            secChUaMobile = hints?.secChUaMobile,
            secChUaPlatform = hints?.secChUaPlatform,
        ),
    )
    syncClearanceToChallengeProfile(origin, clearance)
}

internal fun syncClearanceToChallengeProfile(origin: String, clearance: String) {
    runCatching {
        val manager = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            ProfileStore.getInstance().getOrCreateProfile(CHALLENGE_WEB_PROFILE).cookieManager
        } else {
            CookieManager.getInstance()
        }
        manager.setCookie(origin, "${ChallengeSession.COOKIE_NAME}=$clearance; Path=/; Secure")
        manager.flush()
    }
}

/**
 * Reads the already-loaded target page's URL and outerHTML on the UI thread when OkHttp's
 * isolated verification request was blocked by a browser TLS/JA3 challenge.
 */
internal suspend fun SiteAuthSession.readVerifiedTargetPage(
    web: WebView,
    activePolicy: SiteAuthPolicy,
): Pair<String, String>? = withTimeoutOrNull(PAGE_READ_TIMEOUT_MS) {
    suspendCancellableCoroutine { continuation ->
        if (!isCurrent(web)) {
            continuation.resume(null)
            return@suspendCancellableCoroutine
        }
        val currentUrl = web.url?.takeIf { activePolicy.isTargetUrl(it) }
        if (currentUrl == null) {
            continuation.resume(null)
            return@suspendCancellableCoroutine
        }
        web.evaluateJavascript(OUTER_HTML_JS) { raw ->
            if (!continuation.isActive) return@evaluateJavascript
            val html = if (raw.isNullOrBlank() || raw == "null") {
                ""
            } else {
                runCatching { (JSONTokener(raw).nextValue() as? String).orEmpty() }.getOrDefault("")
            }
            continuation.resume(if (html.isNotBlank()) currentUrl to html else null)
        }
    }
}

private const val PAGE_READ_TIMEOUT_MS = 5_000L
private const val OUTER_HTML_JS = "(document.documentElement ? document.documentElement.outerHTML : '')"
