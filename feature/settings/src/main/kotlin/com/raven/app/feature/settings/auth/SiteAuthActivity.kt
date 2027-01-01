package com.raven.app.feature.settings.auth

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import com.raven.app.core.database.isRuntimeReady
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.feature.settings.R
import com.raven.app.feature.settings.RavenPrivacyGate

/**
 * Dedicated `FLAG_SECURE` isolated WebView authentication Activity for sites declaring
 * [AuthMode.WebViewCookie] (e.g. E-Hentai / ExHentai).
 *
 * Security invariants enforced strictly per `ARCHITECTURE.md` §5.1 / §8.10:
 * 1. `WindowManager.LayoutParams.FLAG_SECURE` applied BEFORE `setContent`.
 * 2. 7-state FSM ([SiteAuthPhase]) driven exclusively by [AuthMode.WebViewCookie] (zero site-ID switch).
 * 3. Full browser compatibility for Cloudflare/Turnstile: allows third-party cookies, normal
 *    HTTP/HTTPS subresources, Service Workers, default caching, and mixed content while keeping
 *    `allowFileAccess = false`, `allowContentAccess = false`, and blocking local schemes
 *    (`file://`, `content://`, `intent://`, `javascript:`).
 * 4. Every SSL error is cancelled unconditionally (`handler.cancel()`).
 * 5. Required cookies are verified via `plugin.authProvider.importCookies(...)` BEFORE persisting.
 * 6. The auth profile is purged before a fresh flow and when the flow ends.
 */
class SiteAuthActivity : ComponentActivity() {
    private val sessionDelegate = lazy(LazyThreadSafetyMode.NONE) { SiteAuthSession(this) }
    private val session by sessionDelegate

    override fun onCreate(savedInstanceState: Bundle?) {
        // A challenge is a short, user-solved check: present it as a compact floating window so it
        // reads as an overlay over the app instead of a full-screen takeover. Login stays full size.
        val floatingChallenge = intent.getStringExtra(EXTRA_VERIFICATION_MODE) == VerificationMode.CHALLENGE.name
        if (floatingChallenge) setTheme(R.style.Theme_Raven_ChallengeWindow)
        // Hard security invariant: enforce FLAG_SECURE BEFORE any content view is attached.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(savedInstanceState)
        if (!isRuntimeReady || !session.initialize(intent)) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        if (floatingChallenge) {
            applyChallengeWindowSize()
        } else {
            WindowCompat.enableEdgeToEdge(window)
            // The auth content and privacy gate both draw RavenTheme's dark canvas under the bars.
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }

        setContent {
            RavenTheme {
                if (floatingChallenge) {
                    ChallengeWindowFrame {
                        RavenPrivacyGate(session.lockCoordinator) { session.AuthContent() }
                    }
                } else {
                    RavenPrivacyGate(session.lockCoordinator) { session.AuthContent() }
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!session.goBackInLogin()) {
                    setResult(RESULT_CANCELED)
                    finish()
                }
            }
        })
    }

    override fun onDestroy() {
        if (sessionDelegate.isInitialized()) session.close()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SITE_ID: String = "com.raven.app.extra.AUTH_SITE_ID"
        const val EXTRA_VERIFICATION_MODE: String = "com.raven.app.extra.VERIFICATION_MODE"
        const val EXTRA_TARGET_URL: String = "com.raven.app.extra.CHALLENGE_TARGET_URL"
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
