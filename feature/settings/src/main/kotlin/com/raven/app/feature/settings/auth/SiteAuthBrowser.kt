package com.raven.app.feature.settings.auth

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Official forum login requires JavaScript; ZERO native JS interfaces are exposed,
 * file/content access and third-party cookies are disabled, mixed content is blocked,
 * and every TLS error is rejected unconditionally.
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun SiteAuthSession.createSecureWebView(): WebView? = try {
    if (verificationMode == VerificationMode.LOGIN &&
        !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    ) {
        updatePhase(SiteAuthPhase.FORUM)
        updateStatus(
            "当前设备的 Android System WebView 版本过低（不支持安全脚本隔离）。请前往应用商店更新 Android System WebView，或点击「用浏览器打开」登录后返回使用「手动导入 Cookie」。",
            isError = true,
        )
        return null
    }
    val web = WebView(activity).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        @Suppress("DEPRECATION")
        settings.allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        settings.allowUniversalAccessFromFileURLs = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.cacheMode = WebSettings.LOAD_NO_CACHE
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)

        // Install before loading any page in LOGIN mode. Challenge mode keeps main-frame
        // navigation locked via shouldInterceptRequest/shouldOverrideUrlLoading so Cloudflare's
        // visual challenge form can submit cleanly within the site origin.
        if (verificationMode == VerificationMode.LOGIN) {
            val activePolicy = requireNotNull(policy)
            WebViewCompat.addDocumentStartJavaScript(
                this,
                """
                    (() => {
                        if (window !== window.top) return;
                        const install = () => {
                            if (!document.head) return false;
                            const policy = document.createElement('meta');
                            policy.httpEquiv = 'Content-Security-Policy';
                            policy.content = ${org.json.JSONObject.quote(activePolicy.formActionPolicy)};
                            document.head.prepend(policy);
                            return true;
                        };
                        if (!install()) {
                            const observer = new MutationObserver(() => {
                                if (install()) observer.disconnect();
                            });
                            observer.observe(document, {childList: true, subtree: true});
                        }
                    })();
                """.trimIndent(),
                setOf("*"),
            )
        }

        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (view != null && isCurrent(view)) {
                    pageProgress = if (newProgress >= 100) 0 else newProgress.coerceIn(1, 99)
                }
            }
        }

        webViewClient = navigationClient()
    }

    browser = web
    cookieManager = CookieManager.getInstance().apply {
        setAcceptCookie(true)
        setAcceptThirdPartyCookies(web, false)
    }
    restoreOrStart(web)
    web
} catch (_: RuntimeException) {
    browser?.let(::releaseBrowser)
    val message = if (verificationMode == VerificationMode.CHALLENGE) {
        updatePhase(SiteAuthPhase.TARGET_FAILED)
        "系统 WebView 不可用，请更新 Android System WebView，或点击「用浏览器打开」。"
    } else {
        updatePhase(SiteAuthPhase.FORUM)
        "系统 WebView 不可用，请更新 Android System WebView，或改用外部浏览器登录后手动导入 Cookie。"
    }
    updateStatus(message, isError = true)
    null
}

internal fun SiteAuthSession.releaseBrowser(web: WebView) {
    if (browser === web) {
        browser = null
        pendingLoadJob?.cancel()
        pendingLoadJob = null
        verificationJob?.cancel()
        verificationJob = null
        pageProgress = 0
        if (phase == SiteAuthPhase.VERIFYING) {
            updatePhase(SiteAuthPhase.TARGET_READY)
            resumeVerification = true
        }
    }
    runCatching {
        web.stopLoading()
        web.clearCache(true)
        web.clearHistory()
        web.clearFormData()
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
    }
}
