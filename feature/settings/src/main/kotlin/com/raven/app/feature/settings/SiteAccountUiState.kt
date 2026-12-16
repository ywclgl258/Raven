package com.raven.app.feature.settings

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.AccountFolderPage
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthState
import com.raven.app.feature.settings.auth.sessionAlternatives

sealed interface SiteAccessCheck {
    data class Granted(val epoch: Long) : SiteAccessCheck
    data class Failed(val reason: String, val requiresLogin: Boolean = false) : SiteAccessCheck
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
    val folderSection: SiteSectionSpec? = null,
    val folderPage: AccountFolderPage? = null,
    val folderLoadingPage: Int? = null,
    val folderErrorPage: Int? = null,
    val folderErrorMessage: String? = null,
) {
    private val needsAccessCheck get() = requiresAuthGate && siteId.accountId != siteId
    private val accessGranted get() = (accessCheckResult as? SiteAccessCheck.Granted)?.epoch == authState.epoch

    internal val privateFeeds: List<SiteSectionSpec>
        get() = site?.sections.orEmpty().filter { it.requiresAuth && it.accountList != null && !it.isDirectory }

    val accountSections: List<SiteSectionSpec>
        get() {
            if (isLoading || isSubmitting || !authState.isAuthenticated || authState.sessionExpired) return emptyList()
            if (needsAccessCheck && !accessGranted) return emptyList()
            if ((accessCheckResult as? SiteAccessCheck.Failed)?.requiresLogin == true) return emptyList()
            return privateFeeds
        }

    val siteAccessStatus: String?
        get() {
            if (isLoading) return null
            if (authState.sessionExpired) return "登录已过期，请在下方重新登录"
            if (!authState.isAuthenticated) return "未登录共享账号".takeIf { needsAccessCheck }
            if (privateFeeds.isEmpty()) return null
            if (accessGranted) return if (needsAccessCheck) "本站已放行" else "已验证原站账号"
            val pending = if (needsAccessCheck) "已登录共享账号，本站访问待验证" else "已保存会话。验证时将读取原站账号列表首页。"
            return (accessCheckResult as? SiteAccessCheck.Failed)?.reason ?: pending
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
