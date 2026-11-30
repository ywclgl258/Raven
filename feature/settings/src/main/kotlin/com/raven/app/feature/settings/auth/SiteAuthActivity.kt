package com.raven.app.feature.settings.auth

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.ChallengeSession
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.feature.settings.AppLockSessionCoordinator
import com.raven.app.feature.settings.RavenPrivacyGate
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.getKoin
import org.koin.android.ext.android.inject

/**
 * Dedicated `FLAG_SECURE` isolated WebView authentication Activity for sites declaring
 * [AuthMode.WebViewCookie] (e.g. E-Hentai / ExHentai).
 *
 * Security invariants enforced strictly per `ARCHITECTURE.md` §5.1 / §8.10:
 * 1. `WindowManager.LayoutParams.FLAG_SECURE` applied BEFORE `setContent`.
 * 2. 7-state FSM ([SiteAuthPhase]) driven exclusively by [AuthMode.WebViewCookie] (zero site-ID switch).
 * 3. HTTPS-only `allowedHosts` whitelist, zero JS bridges, `allowFileAccess = false`,
 *    `allowContentAccess = false`, `acceptThirdPartyCookies = false`, `MIXED_CONTENT_NEVER_ALLOW`,
 *    `LOAD_NO_CACHE`.
 * 4. Every SSL error is cancelled unconditionally (`handler.cancel()`).
 * 5. Required cookies are verified via `plugin.authProvider.importCookies(...)` BEFORE persisting.
 * 6. All WebView cookies, storage, history, form data, and disk cache are wiped on exit.
 */
class SiteAuthActivity : ComponentActivity() {

    private val lockCoordinator: AppLockSessionCoordinator by inject()
    private lateinit var plugin: SitePlugin
    private var verificationMode: VerificationMode = VerificationMode.LOGIN
    private var authMode: AuthMode.WebViewCookie? = null
    private var policy: SiteAuthPolicy? = null
    private var challengePolicy: SiteChallengePolicy? = null
    private var sessionStore: SiteSessionStore? = null
    private lateinit var dispatchers: AppDispatchers

    private var statusMessage by mutableStateOf("")
    private var statusIsError by mutableStateOf(false)
    private var phase by mutableStateOf(SiteAuthPhase.RESETTING)
    private val phaseRef = AtomicReference(SiteAuthPhase.RESETTING)
    private var pageProgress by mutableIntStateOf(0)
    private var webSessionNonce by mutableIntStateOf(0)

    private var browser: WebView? = null
    private var cookieManager: CookieManager? = null
    private var savedBrowserState: Bundle? = null
    private var verificationJob: kotlinx.coroutines.Job? = null
    private var pendingLoadJob: kotlinx.coroutines.Job? = null
    private var resumeVerification = false
    private var forumErrorShown = false
    private var targetVisitStarted = false

    private fun updatePhase(next: SiteAuthPhase) {
        phaseRef.set(next)
        phase = next
    }

    private fun updateStatus(message: String, isError: Boolean = false) {
        statusMessage = message
        statusIsError = isError
    }

    private fun loadUrlWhenLockReady(web: WebView, url: String) {
        pendingLoadJob?.cancel()
        val lock = lockCoordinator.state.value
        if (lock.lockInitialized && !lock.isLocked) {
            web.loadUrl(url)
            return
        }
        pendingLoadJob = lifecycleScope.launch {
            lockCoordinator.state.first { it.lockInitialized && !it.isLocked }
            if (isCurrent(web)) {
                web.loadUrl(url)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Hard security invariant: enforce FLAG_SECURE BEFORE any content view is attached.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(savedInstanceState)

        val rawSiteId = intent.getStringExtra(EXTRA_SITE_ID).orEmpty().trim()
        val koin = runCatching { getKoin() }.getOrNull()
        val registry = koin?.getOrNull<SiteRegistry>()
        dispatchers = koin?.getOrNull<AppDispatchers>() ?: DefaultAppDispatchers()

        val resolvedPlugin = rawSiteId.takeIf { it.isNotEmpty() }
            ?.let { runCatching { SiteId.of(it) }.getOrNull() }
            ?.let { registry?.get(it) }
        val requestedMode = intent.getStringExtra(EXTRA_VERIFICATION_MODE)
            ?.let { name -> VerificationMode.entries.firstOrNull { it.name == name } }
            ?: VerificationMode.LOGIN
        verificationMode = requestedMode
        sessionStore = koin?.getOrNull<SiteSessionStore>()

        if (resolvedPlugin == null) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        if (verificationMode == VerificationMode.CHALLENGE) {
            if (!SiteChallengePolicy.supportsChallenge(resolvedPlugin.descriptor)) {
                setResult(RESULT_CANCELED)
                finish()
                return
            }
            plugin = resolvedPlugin
            challengePolicy = SiteChallengePolicy(
                descriptor = resolvedPlugin.descriptor,
                requestedTargetUrl = intent.getStringExtra(EXTRA_TARGET_URL),
            )
        } else {
            val resolvedMode = resolvedPlugin.authProvider.mode as? AuthMode.WebViewCookie
            if (resolvedMode == null) {
                setResult(RESULT_CANCELED)
                finish()
                return
            }
            plugin = resolvedPlugin
            authMode = resolvedMode
            policy = SiteAuthPolicy(descriptor = resolvedPlugin.descriptor, mode = resolvedMode)
        }

        val savedPhase = savedInstanceState?.getString(STATE_PHASE)
            ?.let { name -> SiteAuthPhase.entries.firstOrNull { it.name == name } }
        updatePhase(savedPhase?.afterRecreation() ?: SiteAuthPhase.RESETTING)
        resumeVerification = savedPhase == SiteAuthPhase.VERIFYING
        savedBrowserState = savedInstanceState?.getBundle(STATE_BROWSER)
        updateStatus(savedInstanceState?.getString(STATE_STATUS) ?: openingLoginMessage(), isError = false)
        forumErrorShown = savedInstanceState?.getBoolean(STATE_FORUM_ERROR) ?: false

        WindowCompat.setDecorFitsSystemWindows(window, false)

        setContent {
            RavenTheme {
                RavenPrivacyGate(lockCoordinator) { AuthContent() }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val web = browser?.takeIf(::isCurrent)
                if (phase == SiteAuthPhase.FORUM && web?.canGoBack() == true) {
                    web.goBack()
                } else {
                    setResult(RESULT_CANCELED)
                    finish()
                }
            }
        })
    }

    @Composable
    private fun AuthContent() {
        SiteAuthContent(
            siteDisplayName = plugin.descriptor.displayName,
            verificationMode = verificationMode,
            phase = phase,
            phaseLabel = phaseLabel(phase),
            statusMessage = statusMessage,
            statusIsError = statusIsError,
            pageProgress = pageProgress,
            webSessionNonce = webSessionNonce,
            onClose = {
                setResult(RESULT_CANCELED)
                finish()
            },
            onPrimaryAction = {
                if (verificationMode == VerificationMode.CHALLENGE) {
                    completeChallenge()
                } else {
                    completeLogin()
                }
            },
            onRestart = ::restartFlow,
            onOpenExternalBrowser = ::openInExternalBrowser,
            createWebView = ::createSecureWebView,
            onReleaseWebView = ::releaseBrowser,
        )
    }

    /**
     * Official forum login requires JavaScript; ZERO native JS interfaces are exposed,
     * file/content access and third-party cookies are disabled, mixed content is blocked,
     * and every TLS error is rejected unconditionally.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private fun createSecureWebView(): WebView? = try {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            updatePhase(SiteAuthPhase.FORUM)
            updateStatus(
                "当前设备的 Android System WebView 版本过低（不支持安全脚本隔离）。请前往应用商店更新 Android System WebView，或点击「用浏览器打开」登录后返回使用「手动导入 Cookie」。",
                isError = true,
            )
            return null
        }
        val web = WebView(this).apply {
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

            webViewClient = object : WebViewClient() {
                // WebView skips shouldOverrideUrlLoading for form POSTs. Reject an unsafe
                // destination before the network stack receives the body.
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    if (!request.isForMainFrame && request.url.scheme == "https") return null
                    val lock = lockCoordinator.state.value
                    val currentPhase = phaseRef.get()
                    val urlString = request.url.toString()
                    val allowed = if (verificationMode == VerificationMode.CHALLENGE) {
                        challengePolicy?.allowsMainFrameRequest(request.method, urlString) == true
                    } else {
                        policy?.allowsMainFrameRequest(currentPhase, request.method, urlString) == true
                    }
                    if (request.isForMainFrame && lock.lockInitialized && !lock.isLocked && allowed) return null
                    return WebResourceResponse(
                        "text/plain", "UTF-8", 403, "Blocked", emptyMap(),
                        ByteArrayInputStream("请求已拦截".toByteArray()),
                    )
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    if (!request.isForMainFrame) return false
                    if (!isCurrent(view)) return true
                    val url = request.url.toString()
                    if (verificationMode == VerificationMode.CHALLENGE) {
                        return challengePolicy?.isAllowedMainFrameUrl(url) != true
                    }
                    val activePolicy = policy ?: return true
                    return when (activePolicy.onMainFrameNavigation(phase, url)) {
                        SiteAuthNavigation.ALLOW -> false
                        SiteAuthNavigation.BLOCK -> true
                        SiteAuthNavigation.FAIL_TARGET -> {
                            view.stopLoading()
                            val reason = if (activePolicy.isAllowedUrl(url)) {
                                "未能打开 ${plugin.descriptor.displayName} 权限验证页，可重试或重新登录。"
                            } else {
                                "目标页面跳转到非官方 HTTPS 地址，已停止加载。可重试或重新登录。"
                            }
                            failTarget(reason)
                            true
                        }
                    }
                }

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    if (!isCurrent(view)) return
                    if (verificationMode == VerificationMode.CHALLENGE) {
                        if (challengePolicy?.isAllowedMainFrameUrl(url) != true) {
                            view.stopLoading()
                            updateStatus("已拦截非官方安全验证地址。", isError = true)
                        }
                        return
                    }
                    val activePolicy = policy ?: return
                    if (!activePolicy.isAllowedUrl(url)) {
                        view.stopLoading()
                        failTarget("已拦截非官方登录地址。")
                        return
                    }
                    if (phase != SiteAuthPhase.LOADING_TARGET) return
                    if (activePolicy.failsOnPageStarted(phase, url)) {
                        view.stopLoading()
                        val reason = if (activePolicy.isAllowedUrl(url)) {
                            "未能打开 ${plugin.descriptor.displayName} 权限验证页，可重试或重新登录。"
                        } else {
                            "目标页面跳转到非官方 HTTPS 地址，已停止加载。可重试或重新登录。"
                        }
                        failTarget(reason)
                    } else {
                        targetVisitStarted = true
                    }
                }

                override fun onPageFinished(view: WebView, url: String) {
                    if (!isCurrent(view) || view.url?.let { it != url } == true) return
                    if (verificationMode == VerificationMode.CHALLENGE) {
                        val clearance = collectChallengeClearance(url)
                        if (clearance != null) {
                            updatePhase(SiteAuthPhase.TARGET_READY)
                            updateStatus("已检测到安全验证凭证，请点击「保存验证状态」返回并重试。", isError = false)
                        } else {
                            updatePhase(SiteAuthPhase.FORUM)
                            updateStatus("请在页面中完成人工安全验证，完成后点击「保存验证状态」。", isError = false)
                        }
                        return
                    }
                    val activePolicy = policy ?: return
                    when (phase) {
                        SiteAuthPhase.LOADING_TARGET -> {
                            if (!targetVisitStarted) {
                                if (!activePolicy.isAllowedUrl(url)) {
                                    failTarget("未能打开 ${plugin.descriptor.displayName} 权限验证页，可重试或重新登录。")
                                }
                                return
                            }
                            if (activePolicy.acceptsPage(phase, url)) {
                                updatePhase(SiteAuthPhase.TARGET_READY)
                                verifyTarget(view)
                            } else {
                                failTarget("未能打开 ${plugin.descriptor.displayName} 权限验证页，可重试或重新登录。")
                            }
                        }
                        SiteAuthPhase.FORUM -> {
                            if (!activePolicy.acceptsPage(phase, url)) return
                            val values = collectLoginCookies()
                            if (activePolicy.hasRequiredIdentity(values)) {
                                copyIdentityToTarget(view, values)
                            } else if (!forumErrorShown) {
                                updateStatus("请在官方页面完成登录，然后点击“验证登录”。", isError = false)
                            }
                        }
                        else -> Unit
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView,
                    request: WebResourceRequest,
                    errorResponse: WebResourceResponse,
                ) {
                    if (request.isForMainFrame) {
                        if (verificationMode == VerificationMode.CHALLENGE &&
                            (errorResponse.statusCode == 403 || errorResponse.statusCode == 503)
                        ) {
                            // Cloudflare challenge pages intentionally respond with HTTP 403/503 while rendering the widget.
                            return
                        }
                        handleMainFrameError(
                            view = view,
                            url = request.url.toString(),
                            message = "官方页面返回 HTTP ${errorResponse.statusCode}。可重试、重新登录，或用浏览器登录后手动导入 Cookie。",
                        )
                    }
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    if (request.isForMainFrame) {
                        handleMainFrameError(
                            view = view,
                            url = request.url.toString(),
                            message = "官方页面暂时无法加载，请检查系统代理或网络后重试。",
                        )
                    }
                }

                override fun onReceivedSslError(
                    view: WebView,
                    handler: SslErrorHandler,
                    error: SslError,
                ) {
                    // Hard security invariant: unconditionally reject every TLS certificate error.
                    handler.cancel()
                    if (!isCurrent(view)) return
                    val errUrl = error.url.orEmpty()
                    val shouldReport = if (verificationMode == VerificationMode.CHALLENGE) {
                        challengePolicy?.isAllowedMainFrameUrl(errUrl) == true
                    } else {
                        policy?.handlesSslError(phase, errUrl, view.url, targetVisitStarted) == true
                    }
                    if (shouldReport) {
                        handleMainFrameError(
                            view = view,
                            url = errUrl,
                            message = "官方页面 TLS 证书校验失败，已立即中止连接。",
                        )
                    }
                }
            }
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
        updatePhase(SiteAuthPhase.FORUM)
        updateStatus("系统 WebView 不可用，请更新 Android System WebView，或改用外部浏览器登录后手动导入 Cookie。", isError = true)
        null
    }

    private fun restoreOrStart(web: WebView) {
        val restoredHistory = savedBrowserState?.takeUnless { phase == SiteAuthPhase.RESETTING }
            ?.let { runCatching { web.restoreState(it) }.getOrNull() }
        savedBrowserState = null

        if (verificationMode == VerificationMode.CHALLENGE) {
            val start = challengePolicy?.startUrl ?: return
            cookieManager?.removeAllCookies {
                if (isCurrent(web)) {
                    updatePhase(SiteAuthPhase.FORUM)
                    loadUrlWhenLockReady(web, start)
                }
            } ?: run {
                updatePhase(SiteAuthPhase.FORUM)
                loadUrlWhenLockReady(web, start)
            }
            return
        }
        val activeAuth = authMode ?: return
        val activePolicy = policy ?: return
        when (phase) {
            SiteAuthPhase.RESETTING -> {
                cookieManager?.removeAllCookies {
                    if (isCurrent(web) && phase == SiteAuthPhase.RESETTING) {
                        updatePhase(SiteAuthPhase.FORUM)
                        loadUrlWhenLockReady(web, activeAuth.loginUrl)
                    }
                } ?: run {
                    updatePhase(SiteAuthPhase.FORUM)
                    loadUrlWhenLockReady(web, activeAuth.loginUrl)
                }
            }
            SiteAuthPhase.FORUM -> {
                val restoredUrl = restoredHistory?.currentItem?.url
                if (restoredUrl == null || !activePolicy.isAllowedUrl(restoredUrl)) {
                    loadUrlWhenLockReady(web, activeAuth.loginUrl)
                }
            }
            SiteAuthPhase.COPYING_IDENTITY -> copyIdentityToTarget(web, collectLoginCookies())
            SiteAuthPhase.LOADING_TARGET -> openTargetSite(web)
            SiteAuthPhase.TARGET_FAILED -> Unit
            SiteAuthPhase.TARGET_READY -> {
                if (restoredHistory?.currentItem == null) {
                    loadUrlWhenLockReady(web, activeAuth.targetUrl)
                }
                if (resumeVerification) {
                    resumeVerification = false
                    verifyTarget(web)
                }
            }
            SiteAuthPhase.VERIFYING -> Unit
        }
    }

    private fun isCurrent(web: WebView): Boolean =
        browser === web && !isFinishing && !isDestroyed && !lockCoordinator.state.value.isLocked

    private fun handleMainFrameError(view: WebView, url: String, message: String) {
        if (!isCurrent(view)) return
        if (verificationMode == VerificationMode.CHALLENGE) {
            pageProgress = 0
            updateStatus(message, isError = true)
            return
        }
        if (policy?.handlesMainFrameError(phase, url, targetVisitStarted) != true) return
        pageProgress = 0
        if (phase == SiteAuthPhase.LOADING_TARGET) {
            failTarget(message)
        } else {
            forumErrorShown = true
            updateStatus(message, isError = true)
        }
    }

    private fun failTarget(message: String) {
        targetVisitStarted = false
        pageProgress = 0
        updatePhase(SiteAuthPhase.TARGET_FAILED)
        updateStatus(message, isError = true)
    }

    private fun restartFlow() {
        targetVisitStarted = false
        pageProgress = 0
        updatePhase(SiteAuthPhase.RESETTING)
        updateStatus(openingLoginMessage(), isError = false)
        forumErrorShown = false
        webSessionNonce += 1
    }

    private fun openInExternalBrowser() {
        val target = if (verificationMode == VerificationMode.CHALLENGE) {
            challengePolicy?.startUrl
        } else {
            authMode?.loginUrl
        } ?: return
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, target.toUri()))
        }.onFailure {
            updateStatus("未找到可用的外部浏览器，请更新系统 WebView 或手动导入 Cookie。", isError = true)
        }
    }

    private fun collectChallengeClearance(currentUrl: String? = null): String? {
        val activeChallenge = challengePolicy ?: return null
        val manager = cookieManager ?: return null
        val urls = buildList {
            if (!currentUrl.isNullOrBlank()) add(currentUrl)
            add(activeChallenge.startUrl)
            add("https://${plugin.descriptor.defaultHost}/")
        }.distinct()
        return activeChallenge.extractClearanceCookie(urls.map { manager.getCookie(it) })
    }

    private fun completeChallenge() {
        val web = browser?.takeIf(::isCurrent) ?: return
        val store = sessionStore
        val clearance = collectChallengeClearance(web.url)
        val userAgent = runCatching { web.settings.userAgentString }.getOrNull().orEmpty().trim()
        if (clearance.isNullOrBlank() || userAgent.isBlank()) {
            updateStatus("尚未检测到 cf_clearance 验证凭证，请先在下方页面完成人工安全验证。", isError = true)
            return
        }
        if (store == null) {
            updateStatus("加密会话存储不可用，请重启应用后重试。", isError = true)
            return
        }
        store.saveChallengeSession(
            siteId = plugin.id,
            session = ChallengeSession(
                clearanceCookie = clearance,
                userAgent = userAgent,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        setResult(RESULT_OK)
        finish()
    }

    private fun collectLoginCookies(): Map<String, String> {
        val activeAuth = authMode ?: return emptyMap()
        val activePolicy = policy ?: return emptyMap()
        return activePolicy.extractAllowedCookies(
            listOf(
                cookieManager?.getCookie(activeAuth.targetUrl),
                cookieManager?.getCookie(activeAuth.loginUrl),
            ),
        )
    }

    private fun completeLogin() {
        val web = browser?.takeIf(::isCurrent) ?: return
        when (phase) {
            SiteAuthPhase.FORUM -> copyIdentityToTarget(web, collectLoginCookies())
            SiteAuthPhase.TARGET_FAILED -> retryTarget(web)
            SiteAuthPhase.TARGET_READY -> verifyTarget(web)
            else -> Unit
        }
    }

    private fun retryTarget(web: WebView) {
        val activeAuth = authMode ?: return
        val activePolicy = policy ?: return
        val targetValues = activePolicy.extractAllowedCookies(listOf(cookieManager?.getCookie(activeAuth.targetUrl)))
        if (activePolicy.hasRequiredIdentity(targetValues)) {
            openTargetSite(web)
            return
        }
        val loginValues = collectLoginCookies()
        if (activePolicy.hasRequiredIdentity(loginValues)) {
            copyIdentityToTarget(web, loginValues)
            return
        }
        targetVisitStarted = false
        updatePhase(SiteAuthPhase.FORUM)
        forumErrorShown = true
        updateStatus("尚未取得登录会话，请先在官方页面完成登录。", isError = true)
        web.stopLoading()
        loadUrlWhenLockReady(web, activeAuth.loginUrl)
    }

    private fun copyIdentityToTarget(web: WebView, values: Map<String, String>) {
        val manager = cookieManager ?: return
        val activeAuth = authMode ?: return
        val activePolicy = policy ?: return
        if (!activePolicy.hasRequiredIdentity(values)) {
            updatePhase(SiteAuthPhase.FORUM)
            forumErrorShown = true
            updateStatus("尚未取得完整登录会话，请先在官方页面完成登录。", isError = true)
            return
        }
        updatePhase(SiteAuthPhase.COPYING_IDENTITY)
        updateStatus("正在同步会话并检查 ${plugin.descriptor.displayName} 访问权限…", isError = false)
        val requiredIdentity = values.filterKeys { it in activeAuth.requiredCookies }
        if (requiredIdentity.isEmpty()) {
            openTargetSite(web)
            return
        }
        var pending = requiredIdentity.size
        var writeFailed = false
        requiredIdentity.forEach { (name, value) ->
            manager.setCookie(activeAuth.targetUrl, "$name=$value; Path=/; Secure; HttpOnly") { written ->
                if (!isCurrent(web) || phase != SiteAuthPhase.COPYING_IDENTITY) return@setCookie
                writeFailed = writeFailed || !written
                if (--pending == 0) {
                    if (writeFailed) {
                        updatePhase(SiteAuthPhase.FORUM)
                        forumErrorShown = true
                        updateStatus("无法写入临时登录会话，请重试或改用手动导入 Cookie。", isError = true)
                    } else {
                        openTargetSite(web)
                    }
                }
            }
        }
    }

    private fun openTargetSite(web: WebView) {
        val activeAuth = authMode ?: return
        targetVisitStarted = false
        updatePhase(SiteAuthPhase.LOADING_TARGET)
        updateStatus("正在加载 ${plugin.descriptor.displayName} 权限校验页…", isError = false)
        web.stopLoading()
        loadUrlWhenLockReady(web, activeAuth.targetUrl)
    }

    private fun verifyTarget(web: WebView) {
        val activeAuth = authMode ?: return
        val activePolicy = policy ?: return
        val currentTargetUrl = web.url?.takeIf { activePolicy.isTargetUrl(it) }
        val values = activePolicy.extractAllowedCookies(
            listOf(
                cookieManager?.getCookie(activeAuth.targetUrl),
                currentTargetUrl?.let { cookieManager?.getCookie(it) },
            ),
        )
        if (!activePolicy.hasRequiredIdentity(values)) {
            updateStatus("尚未取得 ${plugin.descriptor.displayName} 必需会话 Cookie，请重新登录。", isError = true)
            return
        }

        updatePhase(SiteAuthPhase.VERIFYING)
        updateStatus("正在通过加密网络通道验证 ${plugin.descriptor.displayName} 权限…", isError = false)
        verificationJob = lifecycleScope.launch {
            try {
                withContext(dispatchers.io) {
                    plugin.authProvider.importCookies(values)
                }
                if (isCurrent(web)) {
                    setResult(RESULT_OK)
                    finish()
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                if (!isCurrent(web)) return@launch
                updatePhase(SiteAuthPhase.TARGET_READY)
                updateStatus(
                    when (error) {
                        is SiteException.AuthRequired -> {
                            "官方登录已完成，但会话无效或此账号暂无 ${plugin.descriptor.displayName} 访问权限。可重新登录或手动导入有效 Cookie。"
                        }
                        else -> error.message ?: "会话验证失败，请重试。"
                    },
                    isError = true,
                )
            }
        }
    }

    private fun releaseBrowser(web: WebView) {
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

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_PHASE, phase.name)
        outState.putString(STATE_STATUS, statusMessage)
        outState.putBoolean(STATE_FORUM_ERROR, forumErrorShown)
        val webBundle = Bundle()
        if (browser?.saveState(webBundle) != null) {
            outState.putBundle(STATE_BROWSER, webBundle)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        browser?.let(::releaseBrowser)
        if (isFinishing) {
            runCatching { WebStorage.getInstance().deleteAllData() }
            (cookieManager ?: runCatching { CookieManager.getInstance() }.getOrNull())?.let { manager ->
                runCatching {
                    manager.removeAllCookies { manager.flush() }
                }
            }
        }
        cookieManager = null
        super.onDestroy()
    }

    private fun openingLoginMessage(): String = if (verificationMode == VerificationMode.CHALLENGE) {
        "正在打开安全验证页…"
    } else {
        "正在打开官方登录页…"
    }

    private fun phaseLabel(current: SiteAuthPhase): String = if (verificationMode == VerificationMode.CHALLENGE) {
        when (current) {
            SiteAuthPhase.RESETTING -> "准备环境"
            SiteAuthPhase.TARGET_READY -> "凭证就绪"
            else -> "等待验证"
        }
    } else {
        when (current) {
            SiteAuthPhase.RESETTING -> "准备环境"
            SiteAuthPhase.FORUM -> "等待登录"
            SiteAuthPhase.COPYING_IDENTITY -> "同步凭据"
            SiteAuthPhase.LOADING_TARGET -> "检查权限"
            SiteAuthPhase.TARGET_FAILED -> "权限页异常"
            SiteAuthPhase.TARGET_READY -> "待最终验证"
            SiteAuthPhase.VERIFYING -> "校验中"
        }
    }

    companion object {
        const val EXTRA_SITE_ID: String = "com.raven.app.extra.AUTH_SITE_ID"
        const val EXTRA_VERIFICATION_MODE: String = "com.raven.app.extra.VERIFICATION_MODE"
        const val EXTRA_TARGET_URL: String = "com.raven.app.extra.CHALLENGE_TARGET_URL"
        private const val STATE_PHASE: String = "phase"
        private const val STATE_STATUS: String = "status"
        private const val STATE_FORUM_ERROR: String = "forum_error"
        private const val STATE_BROWSER: String = "browser"

        fun createIntent(context: Context, siteId: SiteId): Intent =
            Intent(context, SiteAuthActivity::class.java)
                .putExtra(EXTRA_SITE_ID, siteId.value)
                .putExtra(EXTRA_VERIFICATION_MODE, VerificationMode.LOGIN.name)

        fun createChallengeIntent(
            context: Context,
            siteId: SiteId,
            targetUrl: String? = null,
        ): Intent = Intent(context, SiteAuthActivity::class.java)
            .putExtra(EXTRA_SITE_ID, siteId.value)
            .putExtra(EXTRA_VERIFICATION_MODE, VerificationMode.CHALLENGE.name)
            .apply {
                if (!targetUrl.isNullOrBlank()) putExtra(EXTRA_TARGET_URL, targetUrl)
            }
    }
}
