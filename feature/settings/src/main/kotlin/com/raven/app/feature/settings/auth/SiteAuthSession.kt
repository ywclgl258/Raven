package com.raven.app.feature.settings.auth

import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.feature.settings.AppLockSessionCoordinator
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.android.ext.android.getKoin
import android.app.Activity

internal class SiteAuthSession(val activity: SiteAuthActivity) {
    val lockCoordinator: AppLockSessionCoordinator by activity.inject()
    lateinit var plugin: SitePlugin
    var verificationMode: VerificationMode = VerificationMode.LOGIN
    var authMode: AuthMode.WebViewCookie? = null
    var policy: SiteAuthPolicy? = null
    var challengePolicy: SiteChallengePolicy? = null
    var sessionStore: SiteSessionStore? = null
    lateinit var dispatchers: AppDispatchers

    private var statusMessage by mutableStateOf("")
    private var statusIsError by mutableStateOf(false)
    var phase by mutableStateOf(SiteAuthPhase.RESETTING)
    val phaseRef = AtomicReference(SiteAuthPhase.RESETTING)
    var pageProgress by mutableIntStateOf(0)
    var webSessionNonce by mutableIntStateOf(0)

    var browser: WebView? = null
    var cookieManager: CookieManager? = null
    var savedBrowserState: Bundle? = null
    var verificationJob: kotlinx.coroutines.Job? = null
    var pendingLoadJob: kotlinx.coroutines.Job? = null
    var resumeVerification = false
    var forumErrorShown = false
    var challengeLoadFailed = false
    var targetVisitStarted = false

    fun updatePhase(next: SiteAuthPhase) {
        phaseRef.set(next)
        phase = next
    }

    fun updateStatus(message: String, isError: Boolean = false) {
        statusMessage = message
        statusIsError = isError
    }

    fun loadUrlWhenLockReady(web: WebView, url: String) {
        pendingLoadJob?.cancel()
        val lock = lockCoordinator.state.value
        if (lock.lockInitialized && !lock.isLocked) {
            web.loadUrl(url)
            return
        }
        pendingLoadJob = activity.lifecycleScope.launch {
            lockCoordinator.state.first { it.lockInitialized && !it.isLocked }
            if (isCurrent(web)) {
                web.loadUrl(url)
            }
        }
    }

    fun initialize(intent: Intent, savedInstanceState: Bundle?): Boolean {
        val rawSiteId = intent.getStringExtra(SiteAuthActivity.EXTRA_SITE_ID).orEmpty().trim()
        val koin = runCatching { activity.getKoin() }.getOrNull()
        val registry = koin?.getOrNull<SiteRegistry>()
        dispatchers = koin?.getOrNull<AppDispatchers>() ?: DefaultAppDispatchers()

        val resolvedPlugin = rawSiteId.takeIf { it.isNotEmpty() }
            ?.let { runCatching { SiteId.of(it) }.getOrNull() }
            ?.let { registry?.get(it) }
        val requestedMode = intent.getStringExtra(SiteAuthActivity.EXTRA_VERIFICATION_MODE)
            ?.let { name -> VerificationMode.entries.firstOrNull { it.name == name } }
            ?: VerificationMode.LOGIN
        verificationMode = requestedMode
        sessionStore = koin?.getOrNull<SiteSessionStore>()

        if (resolvedPlugin == null) {
            return false
        }

        if (verificationMode == VerificationMode.CHALLENGE) {
            if (!SiteChallengePolicy.supportsChallenge(resolvedPlugin.descriptor)) {
                return false
            }
            plugin = resolvedPlugin
            challengePolicy = SiteChallengePolicy(
                descriptor = resolvedPlugin.descriptor,
                requestedTargetUrl = intent.getStringExtra(SiteAuthActivity.EXTRA_TARGET_URL),
            )
        } else {
            val resolvedMode = resolvedPlugin.authProvider.mode as? AuthMode.WebViewCookie
            if (resolvedMode == null) {
                return false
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
        return true
    }

    @Composable
    fun AuthContent() {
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
                activity.setResult(Activity.RESULT_CANCELED)
                activity.finish()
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
    fun saveBrowserState(outState: Bundle) {
        outState.putString(STATE_PHASE, phase.name)
        outState.putString(STATE_STATUS, statusMessage)
        outState.putBoolean(STATE_FORUM_ERROR, forumErrorShown)
        val webBundle = Bundle()
        if (browser?.saveState(webBundle) != null) {
            outState.putBundle(STATE_BROWSER, webBundle)
        }
    }

    fun close() {
        browser?.let(::releaseBrowser)
        if (activity.isFinishing) {
            runCatching { WebStorage.getInstance().deleteAllData() }
            (cookieManager ?: runCatching { CookieManager.getInstance() }.getOrNull())?.let { manager ->
                runCatching {
                    manager.removeAllCookies { manager.flush() }
                }
            }
        }
        cookieManager = null
    }

    companion object {
        private const val STATE_PHASE: String = "phase"
        private const val STATE_STATUS: String = "status"
        private const val STATE_FORUM_ERROR: String = "forum_error"
        private const val STATE_BROWSER: String = "browser"
    }
}
