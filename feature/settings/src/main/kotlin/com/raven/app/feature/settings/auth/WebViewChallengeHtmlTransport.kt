package com.raven.app.feature.settings.auth

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ChallengeBrowserRequest
import com.raven.app.core.sitespi.ChallengeHtmlFetch
import com.raven.app.core.sitespi.ChallengeHtmlTransport
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteSessionStore
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONTokener

/**
 * Read-only HTML/API fallback for sites that reject OkHttp even after a visible challenge.
 *
 * Hard boundaries:
 * - Only runs when a valid, user-obtained [com.raven.app.core.sitespi.ChallengeSession] exists.
 * - Shares the visible verification profile; never saves, refreshes, solves or clicks a challenge.
 * - Prefers [WebViewFeature.MULTI_PROFILE]; without it the visible verification page already uses
 *   the default cookie store, so the fallback shares that warm store instead of failing outright.
 *   That shared store is never purged here, because purging it would clear every other WebView site.
 * - Serializes navigation/setup on the main thread while allowing concurrent same-origin `fetch()`
 *   calls once anchored; idle WebView is destroyed after 3 minutes when no fetch is pending.
 */
internal class WebViewChallengeHtmlTransport(
    private val context: Context,
    private val sessionStore: SiteSessionStore,
) : ChallengeHtmlTransport {

    private data class PendingFetch(
        val url: String,
        val deferred: CompletableDeferred<ChallengeHtmlFetch?>,
    )

    private sealed interface DispatchOutcome {
        data class Completed(val result: ChallengeHtmlFetch?) : DispatchOutcome
        data class Dispatched(
            val token: String,
            val deferred: CompletableDeferred<ChallengeHtmlFetch?>,
        ) : DispatchOutcome
    }

    @Keep
    private inner class FetchJsBridge {
        @JavascriptInterface
        fun complete(token: String, payload: String) {
            val pending = pendingFetches.remove(token) ?: return
            pending.deferred.complete(parseFetchBridgePayload(payload, pending.url))
        }
    }

    private val mutex = Mutex()
    private val handler = Handler(Looper.getMainLooper())
    private val idleDestroy = Runnable { destroyWebView() }
    private val pendingFetches = ConcurrentHashMap<String, PendingFetch>()
    private val webProxy = SiteAuthProxy()
    private var proxyOverrideApplied = false
    private var webView: WebView? = null
    private var currentOrigin: String? = null

    override suspend fun fetchPage(siteId: SiteId, url: String): ChallengeHtmlFetch? =
        fetch(ChallengeBrowserRequest(siteId = siteId, url = url, expandDom = true))

    override suspend fun fetch(request: ChallengeBrowserRequest): ChallengeHtmlFetch? {
        if (ChallengeWebSessionGate.visibleActive) return null
        if (sessionStore.getChallengeSession(request.siteId)?.isValid() != true) return null
        val target = request.url.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return null
        val targetOrigin = originOf(target)

        val outcome = mutex.withLock {
            val systemProxy = withContext(Dispatchers.IO) {
                querySystemWebProxy(context.getSystemService(ConnectivityManager::class.java), target.toString())
            }
            withContext(Dispatchers.Main.immediate) {
                if (ChallengeWebSessionGate.visibleActive) {
                    return@withContext DispatchOutcome.Completed(null)
                }
                if (ChallengeWebSessionGate.consumePurgeRequest()) purgeProfile()
                if (sessionStore.getChallengeSession(request.siteId)?.isValid() != true) {
                    return@withContext DispatchOutcome.Completed(null)
                }
                applySystemProxy(systemProxy)
                if (webView != null && currentOrigin == targetOrigin && !request.expandDom) {
                    return@withContext dispatchSameOriginFetch(request, target.toString())
                }
                failPendingFetches()
                if (request.method == SiteHttpMethod.GET) {
                    val result = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                        load(target.host, target.toString(), expandDom = request.expandDom)
                    }
                    updateOriginFromFetch(result, targetOrigin)
                    scheduleIdleDestroy()
                    DispatchOutcome.Completed(result)
                } else {
                    val anchor = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
                        load(target.host, "$targetOrigin/", expandDom = false)
                    }
                    if (anchor == null || anchor.code !in 200..399 || looksLikeChallengeHtml(anchor.html)) {
                        currentOrigin = null
                        scheduleIdleDestroy()
                        DispatchOutcome.Completed(anchor)
                    } else {
                        currentOrigin = targetOrigin
                        dispatchSameOriginFetch(request, target.toString())
                    }
                }
            }
        }

        return when (outcome) {
            is DispatchOutcome.Completed -> outcome.result
            is DispatchOutcome.Dispatched -> {
                val result = try {
                    withTimeoutOrNull(FETCH_TIMEOUT_MS) { outcome.deferred.await() }
                } finally {
                    pendingFetches.remove(outcome.token)
                    withContext(Dispatchers.Main.immediate) { scheduleIdleDestroy() }
                }
                if (result == null) {
                    withContext(Dispatchers.Main.immediate) {
                        if (currentOrigin == targetOrigin) currentOrigin = null
                    }
                }
                result
            }
        }
    }

    private fun dispatchSameOriginFetch(request: ChallengeBrowserRequest, url: String): DispatchOutcome.Dispatched {
        val token = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<ChallengeHtmlFetch?>()
        pendingFetches[token] = PendingFetch(url = url, deferred = deferred)
        handler.removeCallbacks(idleDestroy)
        obtainWebView().evaluateJavascript(buildSameOriginFetchScript(token, request), null)
        return DispatchOutcome.Dispatched(token = token, deferred = deferred)
    }

    private fun updateOriginFromFetch(result: ChallengeHtmlFetch?, expectedOrigin: String) {
        val finalOrigin = result?.finalUrl?.toHttpUrlOrNull()?.let(::originOf)
        currentOrigin = if (
            result != null &&
            result.code in 200..399 &&
            !looksLikeChallengeHtml(result.html) &&
            finalOrigin == expectedOrigin
        ) {
            expectedOrigin
        } else {
            null
        }
    }

    private fun failPendingFetches() {
        val keys = pendingFetches.keys.toList()
        for (key in keys) {
            pendingFetches.remove(key)?.deferred?.complete(null)
        }
    }

    /** Clears the warm challenge profile after the user explicitly removed the saved session. */
    private suspend fun purgeProfile() {
        failPendingFetches()
        currentOrigin = null
        destroyWebView()
        // Only the isolated profile is safe to purge. Without multi-profile support the challenge
        // cookies live in the shared default store, and clearing it would sign the user out of every
        // other WebView site; the stored session record is already removed by the caller.
        if (!profileSupported()) return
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

    private suspend fun load(allowedHost: String, url: String, expandDom: Boolean): ChallengeHtmlFetch? =
        suspendCancellableCoroutine { continuation ->
            val web = obtainWebView()
            val done = AtomicBoolean(false)
            var status = 200

            fun finish(result: ChallengeHtmlFetch?) {
                if (done.compareAndSet(false, true) && continuation.isActive) continuation.resume(result)
            }

            web.webViewClient = object : WebViewClient() {
                @RequiresApi(Build.VERSION_CODES.O)
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    if (webView === view) {
                        handler.removeCallbacks(idleDestroy)
                        currentOrigin = null
                        webView = null
                        view.destroy()
                        failPendingFetches()
                    }
                    finish(null)
                    return true
                }

                override fun onPageStarted(view: WebView, startedUrl: String, favicon: android.graphics.Bitmap?) {
                    status = 200
                }

                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? {
                    val url = request.url.toString()
                    val allowed = if (request.isForMainFrame) {
                        url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
                    } else {
                        url.startsWith("https://", ignoreCase = true) ||
                            url.startsWith("http://", ignoreCase = true) ||
                            url.startsWith("about:", ignoreCase = true) ||
                            url.startsWith("blob:", ignoreCase = true) ||
                            url.startsWith("data:", ignoreCase = true)
                    }
                    if (allowed) return null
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
                    if (done.get() || webView !== view) return
                    if (!expandDom) {
                        captureHtml(view, finishedUrl, status, ::finish)
                        return
                    }
                    // Lazy galleries hide the rest of a page behind a "continue reading" button that
                    // loads more images from the site's own API. Expanding that content is not a
                    // challenge interaction, so the captured HTML matches what a reader can see.
                    view.evaluateJavascript(EXPAND_CONTENT_JS) { clickedRaw ->
                        if (done.get() || webView !== view) return@evaluateJavascript
                        if (decodeJsString(clickedRaw) != "1") {
                            captureHtml(view, finishedUrl, status, ::finish)
                        } else {
                            pollExpandedDom(view, finishedUrl, status, done, ::finish)
                        }
                    }
                }
            }
            web.loadUrl(url)
            continuation.invokeOnCancellation {
                handler.post {
                    if (done.compareAndSet(false, true) && webView === web) web.stopLoading()
                }
            }
        }

    private fun captureHtml(
        view: WebView,
        finishedUrl: String,
        status: Int,
        finish: (ChallengeHtmlFetch?) -> Unit,
    ) {
        view.evaluateJavascript(OUTER_HTML_JS) { raw ->
            finish(ChallengeHtmlFetch(code = status, finalUrl = finishedUrl, html = decodeJsString(raw)))
        }
    }

    private fun pollExpandedDom(
        view: WebView,
        finishedUrl: String,
        status: Int,
        done: AtomicBoolean,
        finish: (ChallengeHtmlFetch?) -> Unit,
    ) {
        var elapsedMs = 0L
        var lastImgCount = -1
        var stablePolls = 0

        fun step() {
            if (done.get()) return
            view.evaluateJavascript(EXPAND_STATE_JS) { stateRaw ->
                if (done.get()) return@evaluateJavascript
                val state = decodeJsString(stateRaw)
                val parts = state.split(':')
                val buttonGone = parts.firstOrNull() == "ready"
                val imgCount = parts.getOrNull(1)?.toIntOrNull() ?: 0
                if (imgCount == lastImgCount) stablePolls++ else stablePolls = 0
                val settled = buttonGone || (lastImgCount >= 0 && imgCount > lastImgCount && stablePolls >= 1)
                lastImgCount = imgCount
                if (settled || elapsedMs >= EXPAND_MAX_WAIT_MS) {
                    captureHtml(view, finishedUrl, status, finish)
                } else {
                    elapsedMs += EXPAND_POLL_INTERVAL_MS
                    view.postDelayed(::step, EXPAND_POLL_INTERVAL_MS)
                }
            }
        }
        view.postDelayed(::step, EXPAND_POLL_INTERVAL_MS)
    }

    private fun profileSupported(): Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    @SuppressLint("SetJavaScriptEnabled")
    private fun obtainWebView(): WebView {
        webView?.let {
            handler.removeCallbacks(idleDestroy)
            return it
        }
        val web = WebView(context)
        val cookies = if (profileSupported()) {
            WebViewCompat.setProfile(web, CHALLENGE_WEB_PROFILE)
            WebViewCompat.getProfile(web).cookieManager
        } else {
            CookieManager.getInstance()
        }
        cookies.apply {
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
            blockNetworkImage = true
            loadsImagesAutomatically = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mediaPlaybackRequiresUserGesture = true
        }
        applyChallengeCompatibleWebSettings(web.settings)
        web.addJavascriptInterface(FetchJsBridge(), JS_BRIDGE_NAME)
        webView = web
        return web
    }

    private fun scheduleIdleDestroy() {
        handler.removeCallbacks(idleDestroy)
        handler.postDelayed(idleDestroy, IDLE_DESTROY_MS)
    }

    private suspend fun applySystemProxy(resolved: ResolvedWebProxy) {
        if (ChallengeWebSessionGate.visibleActive) return
        val hasStaticProxy = resolved.config != null
        if (!hasStaticProxy && !proxyOverrideApplied) return
        try {
            webProxy.apply(resolved)
            proxyOverrideApplied = hasStaticProxy
        } catch (error: RuntimeException) {
            RavenLog.w(TAG, "Unable to apply challenge WebView proxy (${error.javaClass.simpleName})")
        }
    }

    private fun destroyWebView() {
        if (pendingFetches.isNotEmpty()) {
            scheduleIdleDestroy()
            return
        }
        currentOrigin = null
        val web = webView
        webView = null
        if (web != null) {
            runCatching {
                web.stopLoading()
                web.destroy()
            }.onFailure { RavenLog.w(TAG, "Unable to dispose challenge WebView (${it.javaClass.simpleName})") }
        }
        if (proxyOverrideApplied) {
            proxyOverrideApplied = false
            if (!ChallengeWebSessionGate.visibleActive) webProxy.release()
        }
    }

    private fun decodeJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return runCatching { (JSONTokener(raw).nextValue() as? String).orEmpty() }.getOrDefault("")
    }

    private companion object {
        const val TAG = "ChallengeTransport"
        const val JS_BRIDGE_NAME = "__ravenFetch"
        const val CHALLENGE_HOST = "challenges.cloudflare.com"
        const val FETCH_TIMEOUT_MS = 12_000L
        const val IDLE_DESTROY_MS = 3L * 60L * 1_000L
        const val EXPAND_POLL_INTERVAL_MS = 150L
        const val EXPAND_MAX_WAIT_MS = 2_500L
        const val OUTER_HTML_JS =
            "(document.documentElement ? document.documentElement.outerHTML : '')"

        private const val EXPAND_BUTTON_PATTERN =
            "/(继续阅读|展开剩余|展开全文|加载更多|显示更多|continue reading|load more|show more|続きを読む)/i"

        /** Clicks content-expansion buttons only; never touches challenge or Turnstile widgets. */
        const val EXPAND_CONTENT_JS =
            "(function(){" +
                "var re=$EXPAND_BUTTON_PATTERN;" +
                "var nodes=document.querySelectorAll('button');" +
                "var clicked=false;" +
                "for(var i=0;i<nodes.length;i++){" +
                "var el=nodes[i];var t=(el.textContent||'').trim();" +
                "if(re.test(t)&&!el.disabled&&el.offsetParent!==null){el.click();clicked=true;}" +
                "}" +
                "return clicked?'1':'0';})()"

        const val EXPAND_STATE_JS =
            "(function(){" +
                "var re=$EXPAND_BUTTON_PATTERN;" +
                "var nodes=document.querySelectorAll('button');" +
                "var hasBtn=false;" +
                "for(var i=0;i<nodes.length;i++){" +
                "var el=nodes[i];var t=(el.textContent||'').trim();" +
                "if(re.test(t)&&!el.disabled&&el.offsetParent!==null){hasBtn=true;break;}" +
                "}" +
                "var imgs=document.querySelectorAll('img').length;" +
                "return (hasBtn?'pending':'ready')+':'+imgs;})()"
    }
}
