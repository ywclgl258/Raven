package com.raven.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AccountFolderPage
import com.raven.app.core.sitespi.AccountFolders
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.settings.auth.SiteAuthPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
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
            folderSection = plugin?.accountFolders?.section,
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
    private var folderJob: Job? = null
    private var pendingFolderPage = 1.takeIf { route.openFolders }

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
                cancelFolderLoad()
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        authState = AuthState(isAuthenticated = false),
                        accessCheckResult = null,
                        folderPage = null,
                        folderLoadingPage = null,
                        folderErrorPage = null,
                        folderErrorMessage = null,
                        ageConfirmationFailed = it.authMode == AuthMode.AgeConfirmation,
                        errorMessage = it.authErrorMessage(error, "未能读取本站访问状态，请重试"),
                    )
                }
                return@launch
            }
            val sameActiveIdentity = state.isAuthenticated && !state.sessionExpired && _uiState.value.authState.epoch == state.epoch
            if (!sameActiveIdentity) cancelFolderLoad()
            _uiState.update { current ->
                val keepFolder = state.isAuthenticated && !state.sessionExpired && current.authState.epoch == state.epoch
                current.copy(
                    authState = state,
                    folderPage = current.folderPage.takeIf { keepFolder },
                    folderLoadingPage = current.folderLoadingPage.takeIf { keepFolder },
                    folderErrorPage = current.folderErrorPage.takeIf { keepFolder },
                    folderErrorMessage = current.folderErrorMessage.takeIf { keepFolder },
                    accessCheckResult = current.accessCheckResult?.takeIf {
                        state.isAuthenticated && it is SiteAccessCheck.Granted && it.epoch == state.epoch
                    },
                    usernameInput = if (current.usernameInput.isBlank() || current.authState.epoch != state.epoch) {
                        state.username.orEmpty()
                    } else current.usernameInput,
                    passwordInput = current.passwordInput.takeIf { current.authState.epoch == state.epoch }.orEmpty(),
                    cookieInput = current.cookieInput.takeIf { current.authState.epoch == state.epoch }.orEmpty(),
                    isLoading = false,
                )
            }
            pendingFolderPage?.let(::loadFolders)
        }
    }

    fun verifySiteAccess() = readAccountPage()

    private fun cancelFolderLoad() {
        folderJob?.cancel()
        folderJob = null
    }

    private sealed interface FolderLoadOutcome {
        data class IdentityChanged(val auth: AuthState) : FolderLoadOutcome
        data class Loaded(val auth: AuthState, val page: AccountFolderPage) : FolderLoadOutcome
        data class Failed(val auth: AuthState, val error: Exception) : FolderLoadOutcome
    }

    fun loadFolders(page: Int) {
        if (page == 0) {
            pendingFolderPage = null
            cancelFolderLoad()
            _uiState.update {
                it.copy(folderPage = null, folderLoadingPage = null, folderErrorPage = null, folderErrorMessage = null)
            }
            return
        }
        val target = plugin ?: return
        val folders = target.accountFolders ?: return
        val current = _uiState.value
        if (page < 0 || !current.canStartFolderLoad()) return
        pendingFolderPage = null
        val expectedEpoch = current.authState.epoch
        _uiState.update { it.copy(folderLoadingPage = page, folderErrorPage = null, folderErrorMessage = null) }
        // Install the owner before dispatch, even when Main.immediate can complete the whole load inline.
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val outcome = fetchFolderOutcome(target, folders, page, expectedEpoch, current.authState)
                if (folderJob === coroutineContext[Job]) {
                    _uiState.update { state -> applyFolderOutcome(state, page, expectedEpoch, outcome) }
                }
            } finally {
                if (folderJob === coroutineContext[Job]) {
                    folderJob = null
                    _uiState.update { it.copy(folderLoadingPage = null) }
                }
            }
        }
        folderJob = job
        job.start()
    }

    private fun SiteAccountUiState.canStartFolderLoad(): Boolean =
        !isLoading && !isSubmitting && folderLoadingPage == null &&
            authState.isAuthenticated && !authState.sessionExpired && accountSections.isNotEmpty()

    private suspend fun fetchFolderOutcome(
        target: SitePlugin,
        folders: AccountFolders,
        page: Int,
        expectedEpoch: Long,
        fallbackAuth: AuthState,
    ): FolderLoadOutcome = withContext(dispatchers.io) {
        val before = try {
            target.authProvider.currentAuthState()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return@withContext FolderLoadOutcome.Failed(fallbackAuth, error)
        }
        if (!before.matchesEpoch(expectedEpoch)) return@withContext FolderLoadOutcome.IdentityChanged(before)
        try {
            val loaded = folders.list(page)
            val after = target.authProvider.currentAuthState()
            if (!after.matchesEpoch(expectedEpoch)) {
                FolderLoadOutcome.IdentityChanged(after)
            } else {
                FolderLoadOutcome.Loaded(after, loaded)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val after = try {
                target.authProvider.currentAuthState()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                fallbackAuth
            }
            FolderLoadOutcome.Failed(after, error)
        }
    }

    private fun AuthState.matchesEpoch(expectedEpoch: Long): Boolean =
        isAuthenticated && !sessionExpired && epoch == expectedEpoch

    private fun applyFolderOutcome(
        state: SiteAccountUiState,
        page: Int,
        expectedEpoch: Long,
        outcome: FolderLoadOutcome,
    ): SiteAccountUiState {
        if (state.isSubmitting || state.folderLoadingPage != page || state.authState.epoch != expectedEpoch) return state
        return when (outcome) {
            is FolderLoadOutcome.IdentityChanged -> state.clearFoldersForIdentityChange(outcome.auth)
            is FolderLoadOutcome.Loaded -> state.copy(
                authState = outcome.auth,
                folderPage = outcome.page,
                folderLoadingPage = null,
                folderErrorPage = null,
                folderErrorMessage = null,
            )
            is FolderLoadOutcome.Failed -> applyFolderFailure(state, page, expectedEpoch, outcome)
        }
    }

    private fun applyFolderFailure(
        state: SiteAccountUiState,
        page: Int,
        expectedEpoch: Long,
        outcome: FolderLoadOutcome.Failed,
    ): SiteAccountUiState {
        if (!outcome.auth.matchesEpoch(expectedEpoch)) {
            return state.clearFoldersForIdentityChange(outcome.auth)
        }
        val error = outcome.error
        if (error is SiteException.AuthRequired || error is SiteException.Forbidden) {
            return state.copy(
                authState = outcome.auth,
                accessCheckResult = state.accessFailure(error),
                folderPage = null,
                folderLoadingPage = null,
                folderErrorPage = null,
                folderErrorMessage = null,
            )
        }
        val keepPrevious = error is SiteException.Network || error is SiteException.RateLimited
        val reason = (error as? SiteException)?.let { state.accessFailure(it).reason } ?: "未能读取原站分组，请稍后重试"
        return state.copy(
            authState = outcome.auth,
            folderPage = state.folderPage.takeIf { keepPrevious },
            folderLoadingPage = null,
            folderErrorPage = page,
            folderErrorMessage = reason,
        )
    }

    private fun SiteAccountUiState.clearFoldersForIdentityChange(identity: AuthState): SiteAccountUiState = copy(
        authState = identity,
        accessCheckResult = null,
        folderPage = null,
        folderLoadingPage = null,
        folderErrorPage = null,
        folderErrorMessage = null,
        usernameInput = identity.username.orEmpty(),
        passwordInput = "",
        cookieInput = "",
    )

    private data class AccountResult(
        val auth: AuthState,
        val folders: AccountFolderPage? = null,
        val failure: SiteAccessCheck.Failed? = null,
    )

    private fun readAccountPage() {
        val target = plugin ?: return
        val source = target.feedSource ?: return
        val current = _uiState.value
        val section = current.privateFeeds.firstOrNull() ?: return
        if (current.isLoading || !current.authState.isAuthenticated || current.authState.sessionExpired) return
        val expected = current.authState.epoch
        submitAuth(
            current = current,
            request = {
                val identity = target.authProvider.currentAuthState()
                if (!identity.isAuthenticated || identity.epoch != expected) return@submitAuth AccountResult(identity)
                try {
                    source.loadFeed(FeedRequest(siteId, section = section.id, mediaKind = section.mediaKind))
                    AccountResult(target.authProvider.currentAuthState(), folders = null)
                } catch (error: SiteException) {
                    AccountResult(target.authProvider.currentAuthState(), failure = current.accessFailure(error))
                }
            },
            onFailure = { copy(accessCheckResult = SiteAccessCheck.Failed("未能读取原站账号，请稍后重试")) },
        ) { result ->
            val identity = result.auth
            val sameAccount = identity.epoch == expected && identity.isAuthenticated && !identity.sessionExpired
            copy(
                authState = identity,
                folderPage = result.folders.takeIf { sameAccount },
                accessCheckResult = (result.failure ?: SiteAccessCheck.Granted(expected)).takeIf { sameAccount },
                usernameInput = if (sameAccount) usernameInput else identity.username.orEmpty(),
                passwordInput = "",
                cookieInput = "",
            )
        }
    }

    private fun SiteAccountUiState.accessFailure(error: SiteException): SiteAccessCheck.Failed {
        val reason = when {
            error is SiteException.Network -> "网络暂不可用，请稍后重试"
            error is SiteException.RateLimited -> "原站请求过多，请稍后重试"
            error is SiteException.Forbidden && error.isChallenge -> "请先在原站完成浏览器验证"
            error is SiteException.AuthRequired && requiresAuthGate -> error.message
            error is SiteException.AuthRequired -> "会话未通过验证，请重新登录"
            error is SiteException.ParseError -> "原站列表格式异常，请稍后重试"
            else -> "未能验证本站访问，请稍后重试"
        }
        return SiteAccessCheck.Failed(reason, error is SiteException.AuthRequired)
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
        pendingFolderPage = null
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
                usernameInput = "",
                passwordInput = "",
                cookieInput = "",
                successMessage = "已退出 $logoutSiteNames",
            )
        }
    }

    private fun <T> submitAuth(
        current: SiteAccountUiState,
        request: suspend () -> T,
        onFailure: SiteAccountUiState.(Exception) -> SiteAccountUiState,
        onSuccess: SiteAccountUiState.(T) -> SiteAccountUiState,
    ) {
        if (current.isSubmitting) return
        val pending = current.copy(
            isLoading = false,
            isSubmitting = true,
            errorMessage = null,
            successMessage = null,
            ageConfirmationFailed = false,
            accessCheckResult = null,
            folderPage = null,
            folderLoadingPage = null,
            folderErrorPage = null,
            folderErrorMessage = null,
        )
        if (!_uiState.compareAndSet(current, pending)) return
        refreshJob?.cancel()
        cancelFolderLoad()
        viewModelScope.launch {
            try {
                val state = withContext(dispatchers.io) { request() }
                _uiState.update { it.onSuccess(state).copy(isSubmitting = false) }
                pendingFolderPage?.let(::loadFolders)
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
