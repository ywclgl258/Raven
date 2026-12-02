package com.raven.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTopBar
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.state.nullableEnumStateSaver
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.sitespi.AuthMode
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun AccountToolbar(
    colors: RavenExtendedColors,
    uiState: SiteAccountUiState,
    navigator: SettingsNavigator,
    site: SiteDescriptor?,
) {
    RavenTopBar(
        title = site?.let { "${it.displayName} 账号" } ?: "站点账号",
        subtitle = site?.defaultHost ?: uiState.siteId.value,
        navigationIcon = {
            RavenIconButton(
                onClick = navigator::navigateBack,
                modifier = Modifier.testTag("site_account_back_button"),
                contentDescription = "返回",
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
        viewModel.refreshAuthState()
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
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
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

    val site = uiState.site
    val authModeLabel = authModeLabels.getValue(uiState.authMode::class)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("site_account_screen"),
    ) {
        AccountToolbar(colors, uiState, navigator, site)

        if (site == null || uiState.authMode == AuthMode.None) {
            UnavailableAccount(uiState, site)
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                accountStatus(colors, uiState, site, authModeLabel)
                accountFeedback(uiState)

                accountSignInOptions(
                    colors,
                    uiState,
                    navigator,
                    onUsernameChange,
                    onPasswordChange,
                    onLogin,
                    site,
                    passwordVisible,
                    onTogglePassword,
                    onImport,
                )

                accountSessionControls(uiState, site, onAskLogout)
            }
        }
    }

    if (dialog == AccountDialog.COOKIES && uiState.supportsCookieImport && site != null) {
        AccountCookieImport(uiState, onCookieInputChange, onImportCookies, site, onDismiss)
    }

    if (dialog == AccountDialog.LOGOUT && site != null) {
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
