package com.raven.app.feature.settings.auth

import android.webkit.CookieManager
import android.webkit.ServiceWorkerController
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.lifecycle.ViewModel
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.raven.app.core.common.log.RavenLog
import kotlinx.coroutines.CompletableDeferred

/** Dedicated WebView profile shared by the visible challenge page and the headless fallback. */
internal const val CHALLENGE_WEB_PROFILE = "raven_site_challenge"

/**
 * Serializes the visible challenge WebView and the headless fallback transport, which share the
 * `raven_site_challenge` profile.
 */
internal object ChallengeWebSessionGate {
    @Volatile var visibleActive: Boolean = false

    /** Timestamp after which the headless fallback may purge the warm challenge profile. */
    @Volatile private var purgeAfterMs: Long = 0L

    fun requestProfilePurge(nowMs: Long = System.currentTimeMillis()) {
        purgeAfterMs = nowMs
    }

    /** Consumes a pending purge request; returns true exactly once so the caller clears the profile. */
    fun consumePurgeRequest(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (purgeAfterMs == 0L || visibleActive || nowMs < purgeAfterMs) return false
        purgeAfterMs = 0L
        return true
    }
}

internal data class SiteAuthCheckpoint(
    val phase: SiteAuthPhase,
    val status: String,
    val isError: Boolean,
    val forumErrorShown: Boolean,
    val resumeVerification: Boolean,
    val browserAvailable: Boolean,
    val selectedChallengeHost: String? = null,
)

/** The profile and checkpoint survive configuration changes without retaining a WebView or Activity. */
internal class SiteAuthBrowserData : ViewModel() {
    var checkpoint: SiteAuthCheckpoint? = null
    private var stores: Stores? = null
    private var pendingPurge: CompletableDeferred<Unit>? = null
    private var profileName: String? = null
    private var persistentProfile: Boolean = false

    fun claim(): Boolean {
        if (owner != null && owner !== this) return false
        owner = this
        return true
    }

    fun attach(web: WebView, mode: VerificationMode): CookieManager {
        persistentProfile = mode == VerificationMode.CHALLENGE
        ChallengeWebSessionGate.visibleActive = true
        val wantedProfile = if (persistentProfile) CHALLENGE_WEB_PROFILE else AUTH_PROFILE
        val existing = stores.takeIf { profileName == wantedProfile }
        val data = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            WebViewCompat.setProfile(web, wantedProfile)
            existing ?: WebViewCompat.getProfile(web).let { profile ->
                createStores(profile.cookieManager, profile.webStorage, profile.serviceWorkerController)
            }
        } else {
            existing ?: createStores(
                CookieManager.getInstance(),
                WebStorage.getInstance(),
                ServiceWorkerController.getInstance(),
            )
        }
        stores = data
        profileName = wantedProfile
        return data.cookies
    }

    suspend fun prepare(mode: VerificationMode) {
        // Challenge mode keeps its dedicated profile warm so a 15–45 min passage can be reused.
        if (mode == VerificationMode.CHALLENGE) {
            pendingPurge?.let {
                it.await()
                pendingPurge = null
            }
            return
        }
        // Keep the completion across view recreation so rotation preserves the current login.
        val purge = pendingPurge ?: purge(checkNotNull(stores)).also { pendingPurge = it }
        purge.await()
    }

    fun reset() {
        pendingPurge = stores?.let(::purge)
    }

    override fun onCleared() {
        if (owner !== this) return
        if (!persistentProfile) reset()
        pendingPurge = null
        stores = null
        profileName = null
        ChallengeWebSessionGate.visibleActive = false
        owner = null
    }

    private data class Stores(val cookies: CookieManager, val storage: WebStorage)

    private companion object {
        const val AUTH_PROFILE = "raven_site_auth"
        const val TAG = "SiteAuth"

        // Accessed on the UI thread. Only one transaction may use the profile at a time.
        var owner: SiteAuthBrowserData? = null
        var activePurge: CompletableDeferred<Unit>? = null

        fun createStores(
            cookies: CookieManager,
            storage: WebStorage,
            workers: ServiceWorkerController,
        ): Stores {
            // Keep local file/content access blocked while allowing service workers for CF compatibility.
            workers.serviceWorkerWebSettings.apply {
                blockNetworkLoads = false
                allowFileAccess = false
                allowContentAccess = false
            }
            return Stores(cookies, storage)
        }

        fun purge(stores: Stores): CompletableDeferred<Unit> {
            // A replacement WebView waits for a prior teardown to finish clearing the same profile.
            activePurge?.takeUnless { it.isCompleted }?.let { return it }
            val result = CompletableDeferred<Unit>()
            activePurge = result
            try {
                if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
                    WebStorageCompat.deleteBrowsingData(stores.storage) { result.complete(Unit) }
                } else {
                    stores.storage.deleteAllData()
                    stores.cookies.removeAllCookies {
                        try {
                            stores.cookies.flush()
                            result.complete(Unit)
                        } catch (error: RuntimeException) {
                            reportPurgeFailure(result, error)
                        }
                    }
                }
            } catch (error: RuntimeException) {
                reportPurgeFailure(result, error)
            }
            return result
        }

        fun reportPurgeFailure(result: CompletableDeferred<Unit>, error: RuntimeException) {
            RavenLog.w(TAG, "Unable to clear WebView data (${error.javaClass.simpleName})")
            result.completeExceptionally(error)
        }
    }
}
