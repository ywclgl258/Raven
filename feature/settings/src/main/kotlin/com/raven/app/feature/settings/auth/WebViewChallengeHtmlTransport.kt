package com.raven.app.feature.settings.auth

import android.annotation.SuppressLint
import android.content.Context
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ChallengeHtmlFetch
import com.raven.app.core.sitespi.ChallengeHtmlTransport
import com.raven.app.core.sitespi.SiteSessionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONTokener
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Read-only HTML fallback for sites that reject OkHttp even after a visible challenge.
 *
 * Hard boundaries:
 * - Only runs when a valid, user-obtained [com.raven.app.core.sitespi.ChallengeSession] exists.
 * - Shares the visible verification profile; never saves, refreshes, solves or clicks a challenge.
 * - Requires [WebViewFeature.MULTI_PROFILE]; otherwise disabled (never touches the default profile).
 * - Serialized and confined to the main thread; idle WebView is destroyed after 3 minutes.
 */
internal class WebViewChallengeHtmlTransport(
    private val context: Context,
    private val sessionStore: SiteSessionStore,
) : ChallengeHtmlTransport {

    private val mutex = Mutex()
    private val handler = Handler(Looper.getMainLooper())
    private val idleDestroy = Runnable { destroyWebView() }
    private var webView: WebView? = null

    override suspend fun fetchPage(siteId: SiteId, url: String): ChallengeHtmlFetch? {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return null
        if (ChallengeWebSessionGate.visibleActive) return null
        val hasSession = sessionStore.getChallengeSession(siteId)?.isValid() == true
        val target = url.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return null
        return mutex.withLock {
            withContext(Dispatchers.Main.immediate) {
                if (ChallengeWebSessionGate.consumePurgeRequest()) purgeProfile()
                if (!hasSession) return@withContext null
                withTimeoutOrNull(FETCH_TIMEOUT_MS) { load(target.host, target.toString()) }
                    .also { scheduleIdleDestroy() }
            }
        }
    }

    /** Clears the warm challenge profile after the user explicitly removed the saved session. */
    private suspend fun purgeProfile() {
        destroyWebView()
        val web = obtainWebView()
        WebViewCompat.getProfile(web).let { profile ->
            profile.cookieManager.removeAllCookies(null)
            profile.cookieManager.flush()
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
                androidx.webkit.WebStorageCompat.deleteBrowsingData(profile.webStorage) {}
            } else {
                profile.webStorage.deleteAllData()
            }
        }
    }

    private suspend fun load(allowedHost: String, url: String): ChallengeHtmlFetch? =
        suspendCancellableCoroutine { continuation ->
            val web = obtainWebView()
            val done = AtomicBoolean(false)
            var status = 200

            fun finish(result: ChallengeHtmlFetch?) {
                if (done.compareAndSet(false, true) && continuation.isActive) continuation.resume(result)
            }

            web.webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, startedUrl: String, favicon: android.graphics.Bitmap?) {
                    status = 200
                }

                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? {
                    if (request.isForMainFrame || isAllowedResource(allowedHost, request.url.host.orEmpty())) return null
                    return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), null)
                }

                override fun onReceivedHttpError(
                    view: WebView,
                    request: WebResourceRequest,
                    errorResponse: WebResourceResponse,
                ) {
                    if (request.isForMainFrame) status = errorResponse.statusCode
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    if (request.isForMainFrame) finish(null)
                }

                override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: SslError) {
                    handler.cancel()
                    finish(null)
                }

                override fun onPageFinished(view: WebView, finishedUrl: String) {
                    view.evaluateJavascript(OUTER_HTML_JS) { raw ->
                        finish(ChallengeHtmlFetch(code = status, finalUrl = finishedUrl, html = decodeJsString(raw)))
                    }
                }
            }
            web.loadUrl(url)
            continuation.invokeOnCancellation { web.stopLoading() }
        }

    private fun isAllowedResource(allowedHost: String, host: String): Boolean =
        host.equals(allowedHost, ignoreCase = true) || host.equals(CHALLENGE_HOST, ignoreCase = true)

    @SuppressLint("SetJavaScriptEnabled")
    private fun obtainWebView(): WebView {
        webView?.let {
            handler.removeCallbacks(idleDestroy)
            return it
        }
        val web = WebView(context)
        WebViewCompat.setProfile(web, CHALLENGE_WEB_PROFILE)
        WebViewCompat.getProfile(web).cookieManager.apply {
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
            cacheMode = WebSettings.LOAD_DEFAULT
            blockNetworkImage = true
            loadsImagesAutomatically = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mediaPlaybackRequiresUserGesture = true
        }
        webView = web
        return web
    }

    private fun scheduleIdleDestroy() {
        handler.removeCallbacks(idleDestroy)
        handler.postDelayed(idleDestroy, IDLE_DESTROY_MS)
    }

    private fun destroyWebView() {
        val web = webView ?: return
        webView = null
        runCatching {
            web.stopLoading()
            web.destroy()
        }.onFailure { RavenLog.w(TAG, "Unable to dispose challenge WebView (${it.javaClass.simpleName})") }
    }

    private fun decodeJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return runCatching { (JSONTokener(raw).nextValue() as? String).orEmpty() }.getOrDefault("")
    }

    private companion object {
        const val TAG = "ChallengeTransport"
        const val CHALLENGE_HOST = "challenges.cloudflare.com"
        const val FETCH_TIMEOUT_MS = 12_000L
        const val IDLE_DESTROY_MS = 3L * 60L * 1_000L
        const val OUTER_HTML_JS =
            "(document.documentElement ? document.documentElement.outerHTML : '')"
    }
}
