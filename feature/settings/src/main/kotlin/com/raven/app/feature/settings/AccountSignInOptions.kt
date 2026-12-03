package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.raven.app.core.designsystem.component.RavenConfirmDialog
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.sitespi.AuthMode
import androidx.compose.foundation.lazy.LazyListScope
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.model.SiteDescriptor

internal fun LazyListScope.accountSignInOptions(
    colors: RavenExtendedColors,
    uiState: SiteAccountUiState,
    navigator: SettingsNavigator,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onLogin: () -> Unit,
    site: SiteDescriptor,
    passwordVisible: Boolean,
    onTogglePassword: () -> Unit,
    onImport: () -> Unit,
) {
    when (uiState.authMode) {
        AuthMode.FormCredentials, AuthMode.JwtBearer -> {
            item(key = "account_credential_form") {
                AccountCredentialForm(
                    uiState, onUsernameChange, onPasswordChange, onLogin,
                    passwordVisible, onTogglePassword, fallback = false,
                )
            }
        }

        is AuthMode.WebViewCookie, is AuthMode.CookieImport -> {
            item(key = "account_webview_cookie_actions") {
                RavenGroupedSection(
                    title = "安全登录方式",
                    footer = "导入或官方登录后会先实时验证 ${site.displayName} 的访问权限（如 ExHentai 访问资格），验证通过后才写入加密会话库。",
                ) {
                    if (uiState.supportsWebViewLogin) {
                        RavenGroupedRow(
                            title = "打开官方登录页（隔离 WebView）",
                            subtitle = "启用防截屏保护与 HTTPS 白名单，退出时自动清除全部临时 WebView Cookie",
                            icon = RavenIcons.Outlined.Lock,
                            iconTint = colors.crimson,
                            showChevron = true,
                            enabled = !uiState.isSubmitting,
                            onClick = { navigator.launchWebViewAuth(site.id) },
                            modifier = Modifier.testTag("site_account_launch_webview_button"),
                        )
                        RavenGroupedDivider(insetWithIcon = true)
                    }
                    RavenGroupedRow(
                        title = "手动导入 Cookie",
                        subtitle = "必需字段：${uiState.requiredCookieNames.joinToString(", ")}",
                        icon = RavenIcons.Outlined.Cookie,
                        showChevron = true,
                        enabled = !uiState.isSubmitting,
                        onClick = onImport,
                        modifier = Modifier.testTag("site_account_open_cookie_sheet_button"),
                    )
                }
            }

            // WebView-first sites (e.g. Hanime1) may also accept a direct credential POST.
            // Offer it as a fallback entry without removing the browser flow.
            if (uiState.supportsCredentialForm) {
                item(key = "account_credential_fallback_form") {
                    AccountCredentialForm(
                        uiState, onUsernameChange, onPasswordChange, onLogin,
                        passwordVisible, onTogglePassword, fallback = true,
                    )
                }
            }
        }

        AuthMode.None, AuthMode.AgeConfirmation -> Unit
    }
}

internal fun LazyListScope.accountSessionControls(
    uiState: SiteAccountUiState,
    site: SiteDescriptor,
    onAskLogout: () -> Unit,
) {
    item(key = "account_security_notes") {
        SettingsNoticeBanner(
            title = "站点级凭据隔离",
            message = "当前站点凭据与其它站点完全隔离，经 AndroidKeyStore AES-256-GCM 硬件密钥加密存储，绝不附加到图片/视频 CDN 或 GitHub 更新请求。",
            icon = RavenIcons.Outlined.Shield,
            tone = RavenStatusTone.NEUTRAL,
        )
    }

    // Isolated Logout Section
    if (uiState.authState.isAuthenticated) {
        item(key = "account_logout_section") {
            RavenGroupedSection(
                title = "会话管理",
                footer = "退出后需要重新登录的站点：${uiState.logoutSiteNames}。",
            ) {
                RavenGroupedRow(
                    title = "退出 ${site.displayName} 账号",
                    subtitle = "立即销毁本站加密 Cookie、令牌与用户名缓存",
                    icon = RavenIcons.AutoMirrored.Logout,
                    destructive = true,
                    enabled = !uiState.isSubmitting,
                    onClick = onAskLogout,
                    modifier = Modifier.testTag("site_account_logout_button"),
                )
            }
        }
    }
}

@Composable
internal fun ConfirmAccountLogout(
    uiState: SiteAccountUiState,
    onLogout: () -> Unit,
    site: SiteDescriptor,
    onDismiss: () -> Unit,
) {
    RavenConfirmDialog(
        onDismissRequest = { onDismiss() },
        title = "退出 ${site.displayName} 账号？",
        message = "将立即销毁本机加密保存的 Cookie、令牌与用户名缓存（受影响站点：${uiState.logoutSiteNames}），下次访问需重新登录。",
        confirmLabel = "确认退出",
        destructive = true,
        onConfirm = {
            onDismiss()
            onLogout()
        },
        modifier = Modifier.testTag("site_account_logout_confirm_dialog"),
    )
}
