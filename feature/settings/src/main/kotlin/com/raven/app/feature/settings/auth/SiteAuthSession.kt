package com.raven.app.feature.settings.auth

import android.app.Activity
import android.content.Intent
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.DefaultAppDispatchers
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.feature.settings.AppLockSessionCoordinator
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Job
import org.koin.android.ext.android.inject
import org.koin.android.ext.android.getKoin

internal class SiteAuthSession(val activity: SiteAuthActivity) {
    val browserData = ViewModelProvider(activity)[SiteAuthBrowserData::class.java]
    val webProxy = SiteAuthProxy()
    var proxyLabel by mutableStateOf("检测网络")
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
    var browserAvailable by mutableStateOf(true)
    var manualImportOpen by mutableStateOf(false)

    @Volatile var browser: WebView? = null
    @Volatile var browserPrepared = false
    var cookieManager: CookieManager? = null
    var verificationJob: Job? = null
    var pendingLoadJob: Job? = null
    var resumeVerification = false
    var forumErrorShown = false
    var challengeLoadFailed = false
    var challengeHttpStatus = 200
    var challengeAutoSavePending = false
    var challengeClientHints: ChallengeClientHints? = null
    var targetVisitStarted = false

    fun updatePhase(next: SiteAuthPhase) {
        phaseRef.set(next)
        phase = next
    }

    fun updateStatus(message: String, isError: Boolean = false) {
        statusMessage = message
        statusIsError = isError
    }

    fun loadPage(web: WebView, url: String) {
        if (isCurrent(web) && allowsMainFrameRequest(phase, "GET", url)) web.loadUrl(url)
    }

    fun initialize(intent: Intent): Boolean {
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
            val resolvedPolicy = SiteChallengePolicy(
                descriptor = resolvedPlugin.descriptor,
                requestedTargetUrl = intent.getStringExtra(SiteAuthActivity.EXTRA_TARGET_URL),
            )
            if (!resolvedPolicy.isAllowedMainFrameUrl(resolvedPolicy.startUrl)) return false
            challengePolicy = resolvedPolicy
        } else {
            val resolvedMode = resolvedPlugin.authProvider.mode as? AuthMode.WebViewCookie
            if (resolvedMode == null) {
                return false
            }
            plugin = resolvedPlugin
            authMode = resolvedMode
            val resolvedPolicy = SiteAuthPolicy(descriptor = resolvedPlugin.descriptor, mode = resolvedMode)
            if (!resolvedPolicy.acceptsPage(SiteAuthPhase.FORUM, resolvedMode.loginUrl) ||
                !resolvedPolicy.isTargetUrl(resolvedMode.targetUrl)
            ) return false
            policy = resolvedPolicy
        }

        val checkpoint = browserData.checkpoint
        browserData.checkpoint = null
        updatePhase(checkpoint?.phase ?: SiteAuthPhase.RESETTING)
        updateStatus(checkpoint?.status ?: openingLoginMessage(), isError = checkpoint?.isError == true)
        resumeVerification = checkpoint?.resumeVerification == true
        forumErrorShown = checkpoint?.forumErrorShown == true
        browserAvailable = checkpoint?.browserAvailable ?: true
        return true
    }

    @Composable
    fun AuthContent() {
        SiteAuthContent(
            state = SiteAuthContentState(
                siteDisplayName = plugin.descriptor.displayName,
                verificationMode = verificationMode,
                phase = phase,
                phaseLabel = "${phaseLabel(phase)} · $proxyLabel",
                statusMessage = statusMessage,
                statusIsError = statusIsError,
                pageProgress = pageProgress,
                webSessionNonce = webSessionNonce,
                browserAvailable = browserAvailable,
                manualImportOpen = manualImportOpen,
            ),
            actions = SiteAuthContentActions(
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
                onReleaseWebView = { releaseBrowser(it) },
                onOpenManualImport = { manualImportOpen = true },
                onDismissManualImport = { manualImportOpen = false },
                onExtractManualImportFile = { text -> challengePolicy?.extractManualClearance(text, fromFile = true) },
                onSubmitManualImport = ::importManualChallenge,
            ),
        )
    }

    fun close() {
        browser?.let { releaseBrowser(it) }
        if (activity.isChangingConfigurations) {
            browserData.checkpoint = SiteAuthCheckpoint(
                phase = phase.afterRecreation(),
                status = statusMessage,
                isError = statusIsError,
                forumErrorShown = forumErrorShown,
                resumeVerification = resumeVerification,
                browserAvailable = browserAvailable,
            )
        }
    }
}
