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

internal data class SiteAuthCheckpoint(
    val phase: SiteAuthPhase,
    val status: String,
    val isError: Boolean,
    val forumErrorShown: Boolean,
    val resumeVerification: Boolean,
    val browserAvailable: Boolean,
)

/** The profile and checkpoint survive configuration changes without retaining a WebView or Activity. */
internal class SiteAuthBrowserData : ViewModel() {
    var checkpoint: SiteAuthCheckpoint? = null
    private var stores: Stores? = null
    private var pendingPurge: CompletableDeferred<Unit>? = null

    fun claim(): Boolean {
        if (owner != null && owner !== this) return false
        owner = this
        return true
    }

    fun attach(web: WebView): CookieManager {
        val existing = stores
        val data = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            WebViewCompat.setProfile(web, AUTH_PROFILE)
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
        return data.cookies
    }

    suspend fun prepare() {
        // Keep the completion across view recreation so rotation preserves the current login.
        val purge = pendingPurge ?: purge(checkNotNull(stores)).also { pendingPurge = it }
        purge.await()
    }

    fun reset() {
        pendingPurge = stores?.let(::purge)
    }

    override fun onCleared() {
        if (owner !== this) return
        reset()
        pendingPurge = null
        stores = null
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
            // Service worker requests are outside the WebViewClient request policy.
            workers.serviceWorkerWebSettings.apply {
                blockNetworkLoads = true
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
