package com.raven.app.feature.settings.auth

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.raven.app.core.common.log.RavenLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The official login and challenge pages require JavaScript and full browser compatibility for
 * Cloudflare / Turnstile verification. Local file/content access stays disabled and TLS
 * certificate errors are rejected unconditionally.
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun SiteAuthSession.createSecureWebView(): WebView? {
    if (!browserAvailable) return null
    return try {
        if (!browserData.claim()) {
            showBrowserUnavailable("已有站点正在验证，请返回原验证页面，或点击「用浏览器打开」。")
            return null
        }
        val web = WebView(activity).also { browser = it }
        cookieManager = browserData.attach(web, verificationMode).apply {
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
            @Suppress("DEPRECATION")
            saveFormData = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
        }
        applyChallengeCompatibleWebSettings(web.settings)
        webViewVersionInfo = parseWebViewChromeVersion(
            runCatching { web.settings.userAgentString }.getOrNull().orEmpty(),
        )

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
    } catch (error: RuntimeException) {
        RavenLog.w("SiteAuth", "Unable to initialize WebView (${error.javaClass.simpleName})")
        browser?.let { releaseBrowser(it) }
        browserData.reset()
        showBrowserUnavailable("系统 WebView 不可用，请更新 Android System WebView，或点击「用浏览器打开」。")
        null
    }
}

internal data class WebViewVersionInfo(
    val version: String,
    val major: Int?,
) {
    val isOutdated: Boolean get() = major != null && major < MIN_RECOMMENDED_WEBVIEW_MAJOR
}

internal fun parseWebViewChromeVersion(userAgent: String): WebViewVersionInfo? {
    val match = WEBVIEW_CHROME_VERSION_REGEX.find(userAgent) ?: return null
    val version = match.groupValues[1]
    return WebViewVersionInfo(version = version, major = version.substringBefore('.').toIntOrNull())
}

internal fun sanitizeWebViewUserAgent(raw: String): String {
    if (raw.isBlank()) return raw.trim()
    return raw
        .replace(WEBVIEW_WV_MARKER_REGEX, "")
        .replace(WEBVIEW_VERSION_MARKER_REGEX, "")
        .replace(MULTI_SPACE_REGEX, " ")
        .trim()
}

@SuppressLint("RestrictedApi")
internal fun applyChallengeCompatibleWebSettings(settings: WebSettings) {
    @Suppress("DEPRECATION")
    if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
        runCatching {
            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
        }.onFailure { error ->
            RavenLog.w("SiteAuth", "Unable to strip X-Requested-With header (${error.javaClass.simpleName})")
        }
    }
    val currentUa = runCatching { settings.userAgentString }.getOrNull().orEmpty()
    val sanitized = sanitizeWebViewUserAgent(currentUa)
    if (sanitized.isNotEmpty() && sanitized != currentUa) {
        runCatching {
            settings.userAgentString = sanitized
        }.onFailure { error ->
            RavenLog.w("SiteAuth", "Unable to sanitize WebView User-Agent (${error.javaClass.simpleName})")
        }
    }
}

private const val MIN_RECOMMENDED_WEBVIEW_MAJOR = 120
private val WEBVIEW_CHROME_VERSION_REGEX = Regex("""\bChrome/(\d+(?:\.\d+)*)""", RegexOption.IGNORE_CASE)
private val WEBVIEW_WV_MARKER_REGEX = Regex(""";\s*wv(?=\))""", RegexOption.IGNORE_CASE)
private val WEBVIEW_VERSION_MARKER_REGEX = Regex("""\bVersion/\d+(?:\.\d+)*\s+(?=Chrome/)""", RegexOption.IGNORE_CASE)
private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")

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
