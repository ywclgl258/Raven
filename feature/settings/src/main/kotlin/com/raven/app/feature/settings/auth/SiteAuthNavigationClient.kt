package com.raven.app.feature.settings.auth

import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RequiresApi

internal fun SiteAuthSession.navigationClient(): WebViewClient = object : WebViewClient() {
    // The request callback also covers form POSTs, which skip the navigation callback.
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        if (canUseBrowser(view)) {
            val currentPhase = phaseRef.get()
            val url = request.url.toString()
            val allowed = if (request.isForMainFrame) {
                allowsMainFrameRequest(currentPhase, request.method, url)
            } else {
                allowsResource(currentPhase, request.method, url)
            }
            if (allowed) return null
        }
        return WebResourceResponse(
            "text/plain", "UTF-8", 403, "Blocked", emptyMap(), null,
        )
    }

    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest,
    ): Boolean {
        if (!isCurrent(view)) return true
        val url = request.url.toString()
        if (!request.isForMainFrame) {
            // Empty frames inherit their creator's policy. Other frame URLs use the HTTPS allowlist.
            return url != "about:blank" && !allowsResource(phase, request.method, url)
        }
        if (verificationMode == VerificationMode.CHALLENGE) {
            val allowed = allowsMainFrameRequest(phase, request.method, url)
            if (!allowed) failTarget("已拦截非官方安全验证地址。")
            return !allowed
        }
        val activePolicy = policy ?: return true
        return when (activePolicy.onMainFrameNavigation(phase, url)) {
            SiteAuthNavigation.ALLOW -> !allowsMainFrameRequest(phase, request.method, url)
            SiteAuthNavigation.BLOCK -> true
            SiteAuthNavigation.FAIL_TARGET -> {
                view.stopLoading()
                failTarget(targetNavigationError(activePolicy, url))
                true
            }
        }
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        if (!isCurrent(view)) return
        challengeHttpStatus = 200
        if (phase == SiteAuthPhase.FORUM) forumErrorShown = false
        if (verificationMode == VerificationMode.CHALLENGE) {
            challengeAutoSavePending = false
            if (!allowsMainFrameRequest(phase, "GET", url)) {
                view.stopLoading()
                failTarget("已拦截非官方安全验证地址。")
            }
            return
        }
        val activePolicy = policy ?: return
        val navigation = activePolicy.onMainFrameNavigation(phase, url)
        if (navigation != SiteAuthNavigation.ALLOW) {
            view.stopLoading()
            if (navigation == SiteAuthNavigation.FAIL_TARGET) failTarget(targetNavigationError(activePolicy, url))
            return
        }
        if (phase == SiteAuthPhase.LOADING_TARGET) targetVisitStarted = true
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (!isCurrent(view) || view.url?.let { it != url } == true) return
        if (verificationMode == VerificationMode.CHALLENGE) {
            if (challengeLoadFailed || challengePolicy?.isAllowedMainFrameUrl(url) != true) return
            captureChallengeClientHints(view)
            val clearance = collectChallengeClearance(url)
            if (clearance != null && challengeHttpStatus !in CHALLENGE_HTTP_CODES) {
                updatePhase(SiteAuthPhase.TARGET_READY)
                updateStatus("已检测到安全验证凭证，正在自动保存并返回…", isError = false)
                scheduleChallengeAutoSave(view, url)
            } else {
                updatePhase(SiteAuthPhase.FORUM)
                updateStatus("请在页面中完成人工安全验证，完成后会自动保存并返回。", isError = false)
                inspectChallengeBlockedPage(view, url)
            }
            return
        }
        val activePolicy = policy ?: return
        if (activePolicy.allowsChallenge) captureChallengeClientHints(view)
        when (phase) {
            SiteAuthPhase.LOADING_TARGET -> {
                if (!targetVisitStarted) {
                    if (!activePolicy.isAllowedUrl(url)) {
                        failTarget("未能打开 ${plugin.descriptor.displayName} 权限验证页，可重试或重新登录。")
                    }
                    return
                }
                if (activePolicy.acceptsPage(phase, url)) {
                    if (activePolicy.allowsChallenge && challengeHttpStatus in CHALLENGE_HTTP_CODES) {
                        updateStatus("请在下方页面完成安全验证…", isError = false)
                        inspectChallengeBlockedPage(view, url)
                        return
                    }
                    updatePhase(SiteAuthPhase.TARGET_READY)
                    verifyTarget(view)
                } else {
                    failTarget("未能打开 ${plugin.descriptor.displayName} 权限验证页，可重试或重新登录。")
                }
            }
            SiteAuthPhase.FORUM -> {
                if (forumErrorShown || !activePolicy.acceptsPage(phase, url)) return
                if (activePolicy.allowsChallenge && challengeHttpStatus in CHALLENGE_HTTP_CODES) {
                    updateStatus("请先在下方页面完成浏览器安全验证，再继续登录。", isError = false)
                    inspectChallengeBlockedPage(view, url)
                    return
                }
                val values = collectLoginCookies()
                if (activePolicy.shouldAutoAdvanceFromForum(url, values)) {
                    copyIdentityToTarget(view, values)
                } else {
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
            val allowsChallengeStatus = (verificationMode == VerificationMode.CHALLENGE || policy?.allowsChallenge == true) &&
                errorResponse.statusCode in CHALLENGE_HTTP_CODES &&
                allowsMainFrameRequest(phase, request.method, request.url.toString())
            if (allowsChallengeStatus) {
                // Official challenge pages render the verification widget while returning HTTP 403/503.
                challengeHttpStatus = errorResponse.statusCode
                return
            }
            val message = if (verificationMode == VerificationMode.CHALLENGE) {
                "官方验证页面返回 HTTP ${errorResponse.statusCode}。可重新加载或用浏览器打开。"
            } else {
                "官方页面返回 HTTP ${errorResponse.statusCode}。可重试、重新登录，或用浏览器登录后手动导入 Cookie。"
            }
            handleMainFrameError(view, request.url.toString(), message)
        }
    }

    override fun onReceivedError(
        view: WebView,
        request: WebResourceRequest,
        error: WebResourceError,
    ) {
        val url = request.url.toString()
        if (request.isForMainFrame) {
            handleMainFrameError(view, url, "官方页面暂时无法加载，请检查系统代理或网络后重试。")
            return
        }
        val host = authHttpsUrl(url)?.host ?: return
        if (isCurrent(view) && (host == CHALLENGE_HOST || host.isHCaptchaHost()) && allowsResource(phase, request.method, url)) {
            handleMainFrameError(view, view.url.orEmpty(), "人机验证组件加载失败，请检查系统代理能否访问 $host 后重试。")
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

    @RequiresApi(Build.VERSION_CODES.O)
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        onBrowserRendererGone(view)
        return true
    }
}

private val CHALLENGE_HTTP_CODES = setOf(403, 503)

private fun SiteAuthSession.allowsResource(phase: SiteAuthPhase, method: String, url: String): Boolean =
    if (verificationMode == VerificationMode.CHALLENGE) {
        (phase == SiteAuthPhase.FORUM || phase == SiteAuthPhase.TARGET_READY) &&
            challengePolicy?.allowsResource(method, url) == true
    } else {
        policy?.allowsResource(phase, method, url) == true
    }

private fun SiteAuthSession.targetNavigationError(policy: SiteAuthPolicy, url: String): String =
    if (policy.isAllowedUrl(url)) {
        "未能打开 ${plugin.descriptor.displayName} 权限验证页，可重试或重新登录。"
    } else {
        "目标页面跳转到非官方 HTTPS 地址，已停止加载。可重试或重新登录。"
    }
