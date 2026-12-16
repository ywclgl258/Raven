package com.raven.app.feature.settings

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthState
import com.raven.app.feature.settings.auth.sessionAlternatives

sealed interface SiteAccessCheck {
    data class Granted(val epoch: Long) : SiteAccessCheck
    data class Failed(val reason: String) : SiteAccessCheck
}

data class SiteAccountUiState(
    val siteId: SiteId,
    val site: SiteDescriptor? = null,
    val logoutSiteNames: String = site?.displayName.orEmpty(),
    val authMode: AuthMode = AuthMode.None,
    val requiresAuthGate: Boolean = false,
    /** Plugin implements credential POST even though its primary mode is WebView-based. */
    val credentialFallbackSupported: Boolean = false,
    val authState: AuthState = AuthState(isAuthenticated = false),
    val usernameInput: String = "",
    val passwordInput: String = "",
    val cookieInput: String = "",
    val isLoading: Boolean = false,
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null,
    val successMessage: String? = null,
    val ageConfirmationFailed: Boolean = false,
    val accessCheckResult: SiteAccessCheck? = null,
) {
    private val needsAccessCheck get() = requiresAuthGate && siteId.accountId != siteId
    private val accessGranted get() = (accessCheckResult as? SiteAccessCheck.Granted)?.epoch == authState.epoch

    val accountSections: List<SiteSectionSpec>
        get() {
            if (isLoading || isSubmitting || !authState.isAuthenticated || authState.sessionExpired) return emptyList()
            if (needsAccessCheck && !accessGranted) return emptyList()
            return site?.sections.orEmpty().filter { it.requiresAuth && it.accountList != null && !it.isDirectory }
        }

    val siteAccessStatus: String?
        get() {
            if (!needsAccessCheck || isLoading) return null
            if (!authState.isAuthenticated) return "未登录共享账号"
            if (accessGranted) return "本站已放行"
            return (accessCheckResult as? SiteAccessCheck.Failed)?.reason ?: "已登录共享账号，本站访问待验证"
        }

    val supportsCredentialForm: Boolean
        get() = authMode is AuthMode.FormCredentials ||
            authMode is AuthMode.JwtBearer ||
            // WebView-first sites may still expose a working credential fast path (e.g. Hanime1).
            (authMode != AuthMode.AgeConfirmation && credentialFallbackSupported)

    val supportsWebViewLogin: Boolean
        get() = authMode is AuthMode.WebViewCookie

    val supportsCookieImport: Boolean
        get() = authMode is AuthMode.WebViewCookie || authMode is AuthMode.CookieImport

    internal val sessionAliases: Set<String>
        get() = sessionAlternatives(requiredCookieNames, optionalCookieNames)

    val requiredCookieNames: Set<String>
        get() = when (val mode = authMode) {
            is AuthMode.WebViewCookie -> mode.requiredCookies
            is AuthMode.CookieImport -> mode.requiredCookies
            else -> emptySet()
        }

    val optionalCookieNames: Set<String>
        get() = when (val mode = authMode) {
            is AuthMode.WebViewCookie -> mode.optionalCookies
            is AuthMode.CookieImport -> mode.optionalCookies
            else -> emptySet()
        }
}
