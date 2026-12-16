package com.raven.app.feature.settings.auth

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.raven.app.core.common.log.RavenLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * The official login and challenge pages require JavaScript. The browser confines frames and
 * subresources to the configured HTTPS origins and rejects every TLS certificate error.
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun SiteAuthSession.createSecureWebView(): WebView? {
    if (!browserAvailable) return null
    return try {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            if (!browserData.claim()) {
                showBrowserUnavailable("已有站点正在验证，请返回原验证页面，或点击「用浏览器打开」。")
                return null
            }
            val web = WebView(activity).also { browser = it }
            cookieManager = browserData.attach(web, verificationMode).apply {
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
                @Suppress("DEPRECATION")
                saveFormData = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                cacheMode = WebSettings.LOAD_NO_CACHE
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
            }

            // Keep this call inside the positive AndroidX feature check for lint and older WebViews.
            val policies = requireNotNull(policy?.documentPolicies ?: challengePolicy?.documentPolicies)
            WebViewCompat.addDocumentStartJavaScript(web, documentPolicyScript(policies), policies.keys)
            web.webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (view != null && isCurrent(view)) {
                        pageProgress = if (newProgress >= 100) 0 else newProgress.coerceIn(1, 99)
                    }
                }
            }
            web.webViewClient = navigationClient()
            prepareBrowser(web)
            web.takeIf { browser === it }
        } else {
            showBrowserUnavailable("当前设备的 Android System WebView 版本过低，请更新系统 WebView，或点击「用浏览器打开」。")
            null
        }
    } catch (error: RuntimeException) {
        RavenLog.w("SiteAuth", "Unable to initialize WebView (${error.javaClass.simpleName})")
        browser?.let { releaseBrowser(it) }
        browserData.reset()
        showBrowserUnavailable("系统 WebView 不可用，请更新 Android System WebView，或点击「用浏览器打开」。")
        null
    }
}

private fun documentPolicyScript(policies: Map<String, String>): String = """
    (() => {
        const csp = ${JSONObject(policies)}[location.origin];
        if (!csp) return;
        const install = () => {
            if (!document.head) return false;
            const policy = document.createElement('meta');
            policy.httpEquiv = 'Content-Security-Policy';
            policy.content = csp;
            const referrer = document.createElement('meta');
            referrer.name = 'referrer';
            referrer.content = 'same-origin';
            document.head.prepend(policy, referrer);
            return true;
        };
        if (!install()) {
            const observer = new MutationObserver(() => {
                if (install()) observer.disconnect();
            });
            observer.observe(document, {childList: true, subtree: true});
        }
    })();
""".trimIndent()

private fun SiteAuthSession.prepareBrowser(web: WebView) {
    pendingLoadJob = activity.lifecycleScope.launch {
        try {
            browserData.prepare(verificationMode)
        } catch (error: CancellationException) {
            throw error
        } catch (_: RuntimeException) {
            if (browser === web) {
                releaseBrowser(web)
                showBrowserUnavailable("无法清空临时 WebView 数据，请重新尝试，或点击「用浏览器打开」。")
            }
            return@launch
        }
        lockCoordinator.state.first { it.lockInitialized && !it.isLocked }
        if (browser !== web || activity.isFinishing || activity.isDestroyed) return@launch
        systemProxyLabels().catch { error ->
            if (error is CancellationException || error !is RuntimeException) throw error
            RavenLog.w("SiteAuth", "WebView proxy setup failed (${error.javaClass.simpleName})")
            if (browser === web) {
                releaseBrowser(web)
                showBrowserUnavailable("无法应用系统代理，请检查代理设置后重试。")
            }
        }.collect { label ->
            if (browser !== web || activity.isFinishing || activity.isDestroyed) return@collect
            proxyLabel = label
            if (!browserPrepared) {
                browserPrepared = true
                restoreOrStart(web)
            }
        }
    }
}

private fun SiteAuthSession.showBrowserUnavailable(message: String) {
    browserAvailable = false
    resumeVerification = false
    val challenge = verificationMode == VerificationMode.CHALLENGE
    updatePhase(if (challenge) SiteAuthPhase.TARGET_FAILED else SiteAuthPhase.FORUM)
    val fallback = if (challenge) "" else "在浏览器登录后可返回并手动导入 Cookie。"
    updateStatus(message + fallback, isError = true)
}

internal fun SiteAuthSession.onBrowserRendererGone(web: WebView) {
    if (browser !== web) return
    releaseBrowser(web, rendererGone = true)
    browserData.reset()
    showBrowserUnavailable("系统 WebView 已停止运行，请重新尝试，或点击「用浏览器打开」。")
}

internal fun SiteAuthSession.releaseBrowser(web: WebView, rendererGone: Boolean = false) {
    if (browser !== web) return
    browserPrepared = false
    browser = null
    cookieManager = null
    ChallengeWebSessionGate.visibleActive = false
    pendingLoadJob?.cancel()
    pendingLoadJob = null
    verificationJob?.cancel()
    verificationJob = null
    pageProgress = 0
    if (phase == SiteAuthPhase.VERIFYING) {
        updatePhase(SiteAuthPhase.TARGET_READY)
        resumeVerification = true
    }
    try {
        if (!rendererGone) {
            web.stopLoading()
            web.clearCache(true)
            web.clearHistory()
            web.clearFormData()
        }
    } catch (error: RuntimeException) {
        RavenLog.w("SiteAuth", "Unable to clear WebView (${error.javaClass.simpleName})")
    } finally {
        webProxy.release()
        try {
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        } catch (error: RuntimeException) {
            RavenLog.w("SiteAuth", "Unable to dispose WebView (${error.javaClass.simpleName})")
        }
    }
}
