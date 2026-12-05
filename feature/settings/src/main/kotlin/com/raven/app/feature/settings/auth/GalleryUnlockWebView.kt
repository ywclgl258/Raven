package com.raven.app.feature.settings.auth

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Builds the unlock WebView. Hard boundaries mirror the visible challenge page: shared
 * `raven_site_challenge` profile (so cookies verified there are reused), JS on, no file access,
 * no mixed content, no popup windows. TLS errors are left to the platform default (cancel) because
 * the WebViewClient does not override `onReceivedSslError`.
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun buildUnlockWebView(context: Context, onPageFinished: (WebView, String) -> Unit): WebView {
    val web = WebView(context)
    if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        WebViewCompat.setProfile(web, CHALLENGE_WEB_PROFILE)
    }
    CookieManager.getInstance().apply {
        setAcceptCookie(true)
        setAcceptThirdPartyCookies(web, true)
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
        override fun onPageFinished(view: WebView, url: String) = onPageFinished(view, url)
    }
    return web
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
