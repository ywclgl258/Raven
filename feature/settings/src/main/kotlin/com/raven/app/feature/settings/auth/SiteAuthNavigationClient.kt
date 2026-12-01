package com.raven.app.feature.settings.auth

import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream

internal fun SiteAuthSession.navigationClient(): WebViewClient = object : WebViewClient() {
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
            challengeLoadFailed = challengePolicy?.isAllowedMainFrameUrl(url) != true
            if (challengeLoadFailed) {
                view.stopLoading()
                handleMainFrameError(view, url, "已拦截非官方安全验证地址。")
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
            if (challengeLoadFailed || challengePolicy?.isAllowedMainFrameUrl(url) != true) return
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
