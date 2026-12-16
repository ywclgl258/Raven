package com.raven.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSnackbarHost
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.state.nullableEnumStateSaver
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.AuthMode
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
internal fun AccountToolbar(
    colors: RavenExtendedColors,
    uiState: SiteAccountUiState,
    navigator: SettingsNavigator,
    site: SiteDescriptor?,
) {
    RavenTopBar(
        title = if (site != null && uiState.authMode == AuthMode.AgeConfirmation) {
            stringResource(R.string.site_age_confirmation_title, site.displayName)
        } else {
            site?.let { "${it.displayName} 账号" } ?: "站点账号"
        },
        subtitle = site?.defaultHost ?: uiState.siteId.value,
        navigationIcon = {
            RavenIconButton(
                onClick = navigator::navigateBack,
                modifier = Modifier.testTag("site_account_back_button"),
                contentDescription = stringResource(R.string.site_account_back),
            ) {
                Icon(
                    imageVector = RavenIcons.AutoMirrored.ArrowBack,
                    contentDescription = null,
                    tint = colors.inkPrimary,
                )
            }
        },
    )
}

@Composable
fun SiteAccountScreen(
    route: RavenRoute.SiteAccount,
    navigator: SettingsNavigator,
    modifier: Modifier = Modifier,
    viewModel: SiteAccountViewModel = koinViewModel(
        key = "site_account_${route.siteId}",
        parameters = { parametersOf(route) },
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onScreenResumed()
    }

    SiteAccountScreenContent(
        uiState = uiState,
        navigator = navigator,
        onUsernameChange = viewModel::updateUsername,
        onPasswordChange = viewModel::updatePassword,
        onLogin = viewModel::loginWithCredentials,
        onCookieInputChange = viewModel::updateCookieInput,
        onImportCookies = { viewModel.importManualCookies() },
        onLogout = viewModel::logout,
        onConfirmAge = viewModel::confirmAge,
        onVerifyAccess = viewModel::verifySiteAccess,
        onFolders = viewModel::loadFolders,
        onAutomaticAgeConfirmationChange = viewModel::setAutomaticAgeConfirmation,
        modifier = modifier,
    )
}

@Composable
fun SiteAccountScreenContent(
    uiState: SiteAccountUiState,
    navigator: SettingsNavigator,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onLogin: () -> Unit,
    onCookieInputChange: (String) -> Unit,
    onImportCookies: () -> Unit,
    onLogout: () -> Unit,
    onConfirmAge: () -> Unit,
    modifier: Modifier = Modifier,
    onAutomaticAgeConfirmationChange: (Boolean) -> Unit = {},
    onVerifyAccess: () -> Unit = {},
    onFolders: (Int) -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val site = uiState.site

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("site_account_screen"),
    ) {
        AccountToolbar(colors, uiState, navigator, site)

        when {
            site == null || uiState.authMode == AuthMode.None -> UnavailableAccount(uiState, site)
            uiState.authMode == AuthMode.AgeConfirmation -> SiteAgeConfirmationContent(
                isConfirmed = uiState.authState.isAuthenticated,
                isLoading = uiState.isLoading || uiState.isSubmitting,
                hasError = uiState.ageConfirmationFailed,
                automaticConfirmation = uiState.authState.automaticAgeConfirmation,
                onAutomaticConfirmationChange = onAutomaticAgeConfirmationChange,
                onConfirm = onConfirmAge,
                onBack = navigator::navigateBack,
                modifier = Modifier.weight(1f),
            )
            else -> SiteAccountSignInContent(
                uiState = uiState,
                site = site,
                navigator = navigator,
                onUsernameChange = onUsernameChange,
                onPasswordChange = onPasswordChange,
                onLogin = onLogin,
                onCookieInputChange = onCookieInputChange,
                onImportCookies = onImportCookies,
                onLogout = onLogout,
                onVerifyAccess = onVerifyAccess,
                onFolders = onFolders,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SiteAccountSignInContent(
    uiState: SiteAccountUiState,
    site: SiteDescriptor,
    navigator: SettingsNavigator,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onLogin: () -> Unit,
    onCookieInputChange: (String) -> Unit,
    onImportCookies: () -> Unit,
    onLogout: () -> Unit,
    onVerifyAccess: () -> Unit,
    onFolders: (Int) -> Unit,
    modifier: Modifier,
) {
    val colors = LocalRavenColors.current
    var passwordVisible by remember { mutableStateOf(false) }
    var dialog by rememberSaveable(saver = nullableEnumStateSaver(AccountDialog.entries)) { mutableStateOf(null) }
    val onTogglePassword = { passwordVisible = !passwordVisible }
    val onImport = { dialog = AccountDialog.COOKIES }
    val onAskLogout = { dialog = AccountDialog.LOGOUT }
    val onDismiss = { dialog = null }

    LaunchedEffect(uiState.successMessage, uiState.isSubmitting) {
        if (!uiState.isSubmitting && !uiState.successMessage.isNullOrBlank()) {
            if (dialog == AccountDialog.COOKIES) onDismiss()
        }
    }

    // Apply FLAG_SECURE whenever sensitive credentials or cookie import inputs are on screen.
    SecureWindowEffect(enabled = uiState.supportsCredentialForm || dialog == AccountDialog.COOKIES)

    val snackbarHost = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val authModeLabel = authModeLabels.getValue(uiState.authMode::class)
    Box(modifier = modifier.fillMaxWidth().imePadding()) {
        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            accountStatus(colors, uiState, site, authModeLabel, onVerifyAccess)
            accountFeedback(uiState)
            accountLists(uiState, navigator::openSiteFeed, onFolders)
            accountSignInOptions(
                colors, uiState, navigator, onUsernameChange, onPasswordChange,
                onLogin, site, passwordVisible, onTogglePassword, onImport,
            )
            site.nativeTagSettingsUrl?.let { url ->
                item(key = "site_native_tag_settings") {
                    SiteTagSettingsRow(url) { msg -> scope.launch { snackbarHost.showSnackbar(msg) } }
                }
            }
            accountSessionControls(uiState, site, onAskLogout)
        }
        RavenSnackbarHost(snackbarHost, Modifier.align(Alignment.BottomCenter))
    }

    if (dialog == AccountDialog.COOKIES && uiState.supportsCookieImport) {
        AccountCookieImport(uiState, onCookieInputChange, onImportCookies, site) {
            onCookieInputChange("")
            onDismiss()
        }
    }

    if (dialog == AccountDialog.LOGOUT) {
        ConfirmAccountLogout(uiState, onLogout, site, onDismiss)
    }
}

private enum class AccountDialog { COOKIES, LOGOUT }

private val authModeLabels = mapOf(
    AuthMode.None::class to "无需登录",
    AuthMode.FormCredentials::class to "站点表单会话",
    AuthMode.JwtBearer::class to "Bearer JWT 令牌",
    AuthMode.WebViewCookie::class to "官方 WebView / Cookie",
    AuthMode.CookieImport::class to "Cookie 导入",
)

@Composable
private fun UnavailableAccount(uiState: SiteAccountUiState, site: SiteDescriptor?) {
    RavenEmptyState(
        title = if (site == null) "未找到站点" else "${site.displayName} 无需登录",
        message = if (site == null) {
            "未能识别站点标识 ${uiState.siteId.value}。"
        } else {
            "该站点无需账号登录即可完整浏览与阅读。"
        },
        icon = RavenIcons.Outlined.Public,
    )
}
