package com.raven.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.icon.RavenIcons

@Composable
internal fun AccountCredentialForm(
    uiState: SiteAccountUiState,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onLogin: () -> Unit,
    passwordVisible: Boolean,
    onTogglePassword: () -> Unit,
    fallback: Boolean,
) {
    RavenGroupedSection(
        title = if (fallback) "账号密码登录（备用）" else "账号登录",
        footer = if (fallback) "网页登录是首选方式；若站点当前允许，也可直接使用账号密码。密码仅用于当次换取会话，绝不明文保存。" else "本页面已启用 FLAG_SECURE 防截屏保护。密码仅用于当次向站点官方接口换取加密会话，绝不明文保存。",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsTextField(
                value = uiState.usernameInput,
                onValueChange = onUsernameChange,
                modifier = Modifier.testTag("site_account_username_field"),
                options = SettingsTextFieldOptions(
                    label = "用户名或邮箱",
                    placeholder = "输入站点账号",
                    enabled = !uiState.isSubmitting,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Next,
                    ),
                ),
            )

            SettingsTextField(
                value = uiState.passwordInput,
                onValueChange = onPasswordChange,
                modifier = Modifier.testTag("site_account_password_field"),
                options = SettingsTextFieldOptions(
                    label = "密码",
                    placeholder = "输入账号密码",
                    enabled = !uiState.isSubmitting,
                    isPassword = true,
                    passwordVisible = passwordVisible,
                    onTogglePasswordVisibility = onTogglePassword,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { onLogin() }),
                ),
            )

            SettingsPrimaryButton(
                text = if (uiState.authState.isAuthenticated) "重新登录并刷新会话" else "登录",
                icon = RavenIcons.AutoMirrored.Login,
                loading = uiState.isSubmitting,
                enabled = uiState.usernameInput.isNotBlank() && uiState.passwordInput.isNotEmpty(),
                onClick = onLogin,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("site_account_login_button"),
            )
        }
    }
}
