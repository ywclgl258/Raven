package com.raven.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.settings.auth.SiteAuthPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Per-site account ViewModel adapting purely to [SitePlugin.authProvider] (`AuthMode`).
 * Sites sharing an account are listed together before logout.
 */
class SiteAccountViewModel(
    val route: RavenRoute.SiteAccount,
    private val siteRegistry: SiteRegistry,
    private val dispatchers: AppDispatchers,
) : ViewModel() {

    val siteId: SiteId = SiteId.of(route.siteId)
    private val plugin: SitePlugin? = siteRegistry.get(siteId)

    private val _uiState = MutableStateFlow(
        SiteAccountUiState(
            siteId = siteId,
            site = plugin?.descriptor,
            logoutSiteNames = siteRegistry.allPlugins()
                .filter { it.id.accountId == siteId.accountId }
                .joinToString("、") { it.descriptor.displayName },
            authMode = plugin?.authProvider?.mode ?: AuthMode.None,
            requiresAuthGate = plugin?.authProvider?.requiresAuthGate == true,
            credentialFallbackSupported = plugin?.authProvider?.supportsCredentialFallback == true,
        ),
    )
    val uiState: StateFlow<SiteAccountUiState> = _uiState.asStateFlow()

    private var firstResume = true
    private var refreshJob: Job? = null

    init { refreshAuthState() }

    internal fun onScreenResumed() {
        if (firstResume) firstResume = false else refreshAuthState()
    }

    fun refreshAuthState() {
        val targetPlugin = plugin ?: return
        if (_uiState.value.isSubmitting) return
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val state = try {
                withContext(dispatchers.io) {
                    targetPlugin.authProvider.currentAuthState()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authState = AuthState(isAuthenticated = false),
                        accessCheckResult = null,
                        ageConfirmationFailed = it.authMode == AuthMode.AgeConfirmation,
                        errorMessage = it.authErrorMessage(error, "未能读取本站访问状态，请重试"),
                    )
                }
                return@launch
            }
            _uiState.update { current ->
                current.copy(
                    authState = state,
                    accessCheckResult = current.accessCheckResult?.takeIf {
                        state.isAuthenticated && it is SiteAccessCheck.Granted && it.epoch == state.epoch
                    },
                    usernameInput = if (current.usernameInput.isBlank() && !state.username.isNullOrBlank()) {
                        state.username.orEmpty()
                    } else {
                        current.usernameInput
                    },
                    isLoading = false,
                )
            }
        }
    }

    fun verifySiteAccess() {
        val target = plugin ?: return
        val source = target.feedSource ?: return
        val current = _uiState.value
        if (current.siteAccessStatus == null || !current.authState.isAuthenticated) return
        submitAuth(
            current = current,
            request = {
                val identity = target.authProvider.currentAuthState()
                if (identity.isAuthenticated && identity.epoch == current.authState.epoch) {
                    source.loadFeed(FeedRequest(siteId = siteId, section = "latest"))
                    target.authProvider.currentAuthState()
                } else identity
            },
            onFailure = { error ->
                val reason = when (error) {
                    is SiteException.Network -> "网络暂不可用，请稍后重试"
                    is SiteException.AuthRequired -> error.message
                    else -> "未能验证本站访问，请稍后重试"
                }
                copy(accessCheckResult = SiteAccessCheck.Failed(reason))
            },
        ) { identity ->
            val verified = identity.isAuthenticated && identity.epoch == current.authState.epoch
            copy(authState = identity, accessCheckResult = SiteAccessCheck.Granted(identity.epoch).takeIf { verified })
        }
    }

    fun updateUsername(value: String) {
        _uiState.update { it.copy(usernameInput = value, errorMessage = null, successMessage = null) }
    }

    fun updatePassword(value: String) {
        _uiState.update { it.copy(passwordInput = value, errorMessage = null, successMessage = null) }
    }

    fun updateCookieInput(value: String) {
        _uiState.update { it.copy(cookieInput = value, errorMessage = null, successMessage = null) }
    }

    fun loginWithCredentials() {
        val targetPlugin = plugin ?: return
        val current = _uiState.value
        if (!current.supportsCredentialForm || current.isSubmitting) return

        val username = current.usernameInput.trim()
        val password = current.passwordInput
        if (username.isBlank() || password.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "请输入账号与密码") }
            return
        }

        submitAuth(
            current = current,
            request = { targetPlugin.authProvider.loginWithCredentials(username, password) },
            onFailure = { error -> copy(errorMessage = authErrorMessage(error, "登录失败，请检查账号密码或网络代理")) },
        ) { state ->
            copy(
                authState = state,
                usernameInput = state.username ?: username,
                passwordInput = "",
                successMessage = "已成功登录 ${targetPlugin.descriptor.displayName}（会话已硬件级加密存储）",
            )
        }
    }

    fun confirmAge() {
        if (!_uiState.value.authState.isAuthenticated) submitAgeAction { it.confirmAge() }
    }

    fun setAutomaticAgeConfirmation(enabled: Boolean) {
        val state = _uiState.value.authState
        if (enabled == state.automaticAgeConfirmation || (enabled && !state.isAuthenticated)) return
        submitAgeAction { provider ->
            provider.setAutomaticAgeConfirmation(enabled)
            provider.currentAuthState()
        }
    }

    private fun submitAgeAction(action: suspend (AuthProvider) -> AuthState) {
        val provider = plugin?.authProvider ?: return
        val current = _uiState.value
        if (current.authMode != AuthMode.AgeConfirmation || current.isLoading) return
        submitAuth(
            current = current,
            request = { action(provider) },
            onFailure = { copy(ageConfirmationFailed = true) },
        ) { state ->
            copy(authState = state)
        }
    }

    /**
     * Parses, pre-validates required cookies, and delegates verification + persistence to
     * `plugin.authProvider.importCookies(...)` so remote permission checks (such as ExHentai access)
     * run BEFORE anything is written to `SessionVault`.
     */
    fun importManualCookies(rawOverride: String? = null) {
        val targetPlugin = plugin ?: return
        val current = _uiState.value
        if (!current.supportsCookieImport || current.isSubmitting) return

        val rawText = (rawOverride ?: current.cookieInput).trim()
        if (rawText.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "请粘贴有效的 Cookie 字符串") }
            return
        }

        submitAuth(
            current = current,
            request = {
                val parsed = current.parseBrowserCookies(rawText)
                val issues = SiteAuthPolicy.validateRequiredCookies(parsed, current.requiredCookieNames, current.optionalCookieNames)
                require(issues.isEmpty()) { issues.joinToString("；") }
                targetPlugin.authProvider.importCookies(parsed)
            },
            onFailure = { error ->
                val fallback = if (error is SiteException.AuthRequired) {
                    "Cookie 校验未通过或账号暂无 ${targetPlugin.descriptor.displayName} 访问权限，未保存任何会话"
                } else "Cookie 验证失败，请检查网络连接"
                copy(errorMessage = authErrorMessage(error, fallback))
            },
        ) { state ->
            copy(
                authState = state,
                cookieInput = "",
                successMessage = "已验证并安全导入 ${targetPlugin.descriptor.displayName} 会话",
                accessCheckResult = SiteAccessCheck.Granted(state.epoch).takeIf {
                    state.isAuthenticated && requiresAuthGate && siteId.accountId != siteId
                },
            )
        }
    }

    fun logout() {
        val provider = plugin?.authProvider ?: return
        submitAuth(
            current = _uiState.value,
            request = {
                provider.logout()
                provider.currentAuthState()
            },
            onFailure = { error -> copy(errorMessage = error.message ?: "退出登录失败，请重试") },
        ) { state ->
            copy(
                authState = state,
                passwordInput = "",
                cookieInput = "",
                successMessage = "已退出 $logoutSiteNames",
            )
        }
    }

    private fun submitAuth(
        current: SiteAccountUiState,
        request: suspend () -> AuthState,
        onFailure: SiteAccountUiState.(Exception) -> SiteAccountUiState,
        onSuccess: SiteAccountUiState.(AuthState) -> SiteAccountUiState,
    ) {
        if (current.isSubmitting) return
        val pending = current.copy(
            isLoading = false,
            isSubmitting = true,
            errorMessage = null,
            successMessage = null,
            ageConfirmationFailed = false,
            accessCheckResult = null,
        )
        if (!_uiState.compareAndSet(current, pending)) return
        refreshJob?.cancel()
        viewModelScope.launch {
            try {
                val state = withContext(dispatchers.io) { request() }
                _uiState.update { it.onSuccess(state).copy(isSubmitting = false) }
            } catch (cancelled: CancellationException) {
                _uiState.update { it.copy(isSubmitting = false) }
                throw cancelled
            } catch (error: Exception) {
                _uiState.update { it.onFailure(error).copy(isSubmitting = false) }
            }
        }
    }

    private fun SiteAccountUiState.authErrorMessage(error: Exception, fallback: String): String =
        if (error is SiteException.Forbidden && error.isChallenge && supportsWebViewLogin) {
            "站点触发浏览器验证挑战，请点击上方「打开官方登录页（隔离 WebView）」完成验证并登录。"
        } else error.message?.takeIf(String::isNotBlank) ?: fallback

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, successMessage = null, ageConfirmationFailed = false) }
    }
}
