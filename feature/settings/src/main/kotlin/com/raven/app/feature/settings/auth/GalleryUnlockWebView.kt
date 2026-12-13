package com.raven.app.feature.settings.auth

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RequiresApi
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.Locale

/**
 * Builds the unlock WebView. Hard boundaries mirror the visible challenge page: shared
 * `raven_site_challenge` profile (so cookies verified there are reused), JS on, no file access,
 * no mixed content, no popup windows, and no third-party cookies.
 *
 * Main-frame navigation is restricted to [allowedHosts] (the site's own hosts plus the Turnstile
 * host). Any other navigation, including non-HTTPS schemes, is cancelled. Sub-frame requests are
 * left to the page so the site's Cloudflare Turnstile challenge can still render. TLS errors are
 * left to the platform default (cancel) because the WebViewClient does not override
 * `onReceivedSslError`.
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun buildUnlockWebView(
    context: Context,
    allowedHosts: Set<String>,
    onRendererGone: (WebView) -> Unit,
    onLoaded: (WebView) -> Unit,
): WebView {
    val web = WebView(context)
    if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        WebViewCompat.setProfile(web, CHALLENGE_WEB_PROFILE)
    }
    CookieManager.getInstance().apply {
        setAcceptCookie(true)
        setAcceptThirdPartyCookies(web, false)
    }
    web.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        @Suppress("DEPRECATION")
        allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        allowUniversalAccessFromFileURLs = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        cacheMode = WebSettings.LOAD_DEFAULT
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(false)
    }
    web.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            return !isAllowedUnlockNavigation(request.url.toString(), allowedHosts)
        }

        override fun onPageFinished(view: WebView, url: String) = onLoaded(view)

        @RequiresApi(Build.VERSION_CODES.O)
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            onRendererGone(view)
            return true
        }
    }
    return web
}

/**
 * True only for an HTTPS main-frame URL on an allowed site host (or its `www.`/bare variant).
 * Rejects cleartext, non-443 ports, embedded credentials, and unknown hosts.
 */
internal fun isAllowedUnlockNavigation(url: String, allowedHosts: Set<String>): Boolean {
    val parsed = authHttpsUrl(url) ?: return false
    val host = parsed.host.lowercase(Locale.ROOT)
    return allowedHosts.any { allowed ->
        val known = allowed.trim().lowercase(Locale.ROOT)
        if (known.isEmpty()) return@any false
        val bare = known.removePrefix("www.")
        host == known || host == bare || host == "www.$bare"
    }
}

/** JS eval gives a JSON-quoted string; unwrap it to the raw payload. */
internal fun decodeEvaluatedString(raw: String?): String? {
    if (raw.isNullOrBlank() || raw == "null") return null
    return runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull()
}

internal fun String.hostLowercase(): String =
    runCatching { java.net.URI(this).host.orEmpty().lowercase(java.util.Locale.ROOT) }.getOrDefault("")

internal fun String.albumIdLowercase(): String =
    runCatching {
        Regex("/album/([0-9a-fA-F-]{36})").find(this)?.groupValues?.get(1)?.lowercase(java.util.Locale.ROOT)
    }.getOrNull().orEmpty()
