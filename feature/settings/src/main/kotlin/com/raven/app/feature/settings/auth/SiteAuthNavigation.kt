package com.raven.app.feature.settings.auth

import android.content.Intent
import android.webkit.WebView
import androidx.core.net.toUri

internal fun SiteAuthSession.restoreOrStart(web: WebView) {
    if (verificationMode == VerificationMode.CHALLENGE) {
        if (phase == SiteAuthPhase.TARGET_FAILED) return
        val start = challengePolicy?.startUrl ?: return
        challengeLoadFailed = false
        updatePhase(SiteAuthPhase.FORUM)
        loadPage(web, start)
        return
    }
    val activeAuth = authMode ?: return
    val activePolicy = policy ?: return
    when (phase) {
        SiteAuthPhase.RESETTING, SiteAuthPhase.FORUM -> {
            updatePhase(SiteAuthPhase.FORUM)
            loadPage(web, activeAuth.loginUrl)
        }
        SiteAuthPhase.COPYING_IDENTITY -> {
            val values = collectLoginCookies()
            if (activePolicy.hasRequiredIdentity(values)) {
                copyIdentityToTarget(web, values)
            } else {
                updatePhase(SiteAuthPhase.FORUM)
                loadPage(web, activeAuth.loginUrl)
            }
        }
        SiteAuthPhase.LOADING_TARGET -> openTargetSite(web)
        SiteAuthPhase.TARGET_FAILED -> Unit
        SiteAuthPhase.TARGET_READY -> {
            if (resumeVerification) {
                resumeVerification = false
                openTargetSite(web)
            } else {
                loadPage(web, activeAuth.targetUrl)
            }
        }
        SiteAuthPhase.VERIFYING -> Unit
    }
}

internal fun SiteAuthSession.canUseBrowser(web: WebView): Boolean =
    browser === web && browserPrepared && lockCoordinator.state.value.let { it.lockInitialized && !it.isLocked }

internal fun SiteAuthSession.isCurrent(web: WebView): Boolean =
    canUseBrowser(web) && !activity.isFinishing && !activity.isDestroyed

internal fun SiteAuthSession.allowsMainFrameRequest(currentPhase: SiteAuthPhase, method: String, url: String): Boolean =
    if (verificationMode == VerificationMode.CHALLENGE) {
        (currentPhase == SiteAuthPhase.FORUM || currentPhase == SiteAuthPhase.TARGET_READY) &&
            challengePolicy?.allowsMainFrameRequest(method, url) == true
    } else {
        policy?.allowsMainFrameRequest(currentPhase, method, url) == true
    }

internal fun SiteAuthSession.goBackInLogin(): Boolean {
    val web = browser?.takeIf(::isCurrent) ?: return false
    if (phase != SiteAuthPhase.FORUM) return false
    val history = web.copyBackForwardList()
    if (history.currentIndex < 1) return false
    val previous = history.getItemAtIndex(history.currentIndex - 1)?.url ?: return false
    if (!allowsMainFrameRequest(phase, "GET", previous)) return false
    web.goBack()
    return true
}

internal fun SiteAuthSession.handleMainFrameError(view: WebView, url: String, message: String) {
    if (!isCurrent(view)) return
    if (verificationMode == VerificationMode.CHALLENGE) {
        failTarget(message)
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

internal fun SiteAuthSession.failTarget(message: String) {
    if (verificationMode == VerificationMode.CHALLENGE) challengeLoadFailed = true
    targetVisitStarted = false
    pageProgress = 0
    updatePhase(SiteAuthPhase.TARGET_FAILED)
    updateStatus(message, isError = true)
}

internal fun SiteAuthSession.restartFlow() {
    browser?.let { releaseBrowser(it) }
    browserData.reset()
    browserAvailable = true
    resumeVerification = false
    targetVisitStarted = false
    pageProgress = 0
    updatePhase(SiteAuthPhase.RESETTING)
    updateStatus(openingLoginMessage(), isError = false)
    forumErrorShown = false
    webSessionNonce += 1
}

internal fun SiteAuthSession.openInExternalBrowser() {
    val target = if (verificationMode == VerificationMode.CHALLENGE) {
        challengePolicy?.startUrl
    } else {
        authMode?.loginUrl?.takeIf { policy?.acceptsPage(SiteAuthPhase.FORUM, it) == true }
    } ?: return
    runCatching {
        activity.startActivity(Intent(Intent.ACTION_VIEW, target.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
    }.onFailure {
        val message = if (verificationMode == VerificationMode.CHALLENGE) {
            "未找到可用的外部浏览器，可在此页重新加载验证。"
        } else {
            "未找到可用的外部浏览器，请更新系统 WebView 或手动导入 Cookie。"
        }
        updateStatus(message, isError = true)
    }
}

internal fun SiteAuthSession.retryTarget(web: WebView) {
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
    loadPage(web, activeAuth.loginUrl)
}

internal fun SiteAuthSession.openTargetSite(web: WebView) {
    val activeAuth = authMode ?: return
    targetVisitStarted = false
    updatePhase(SiteAuthPhase.LOADING_TARGET)
    updateStatus("正在加载 ${plugin.descriptor.displayName} 权限校验页…", isError = false)
    web.stopLoading()
    loadPage(web, activeAuth.targetUrl)
}

internal fun SiteAuthSession.openingLoginMessage(): String = if (verificationMode == VerificationMode.CHALLENGE) {
    "正在打开安全验证页…"
} else {
    "正在打开官方登录页…"
}

internal fun SiteAuthSession.phaseLabel(current: SiteAuthPhase): String = if (verificationMode == VerificationMode.CHALLENGE) {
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
