package com.raven.app.feature.settings

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthState
import com.raven.app.feature.settings.auth.sessionAlternatives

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
    val accessCheckResult: String? = null,
) {
    val siteAccessStatus: String?
        get() = when {
            !requiresAuthGate || siteId.accountId == siteId || isLoading -> null
            !authState.isAuthenticated -> "未登录共享账号"
            else -> accessCheckResult ?: "已登录共享账号，本站访问待验证"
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
